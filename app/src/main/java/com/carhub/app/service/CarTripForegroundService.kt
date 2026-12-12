package com.carhub.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.carhub.app.MainActivity
import com.carhub.app.data.local.CarHubDao
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.ObdTelemetryEntity
import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.model.roundMoney
import com.carhub.app.data.remote.CarHubCloudSyncClient
import com.carhub.app.domain.MockObdAdapter
import com.carhub.app.domain.ObdProtocolEngine
import com.carhub.app.domain.OdoReconciliationEngine
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.coroutines.resume

class CarTripForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "carhub_trip_channel"
        const val FOREGROUND_ID = 4101
        const val PERMISSION_NOTICE_ID = 4103
        const val ACTION_START_TRIP = "com.carhub.app.ACTION_START_TRIP"
        const val ACTION_END_TRIP_SAVE_PARKING = "com.carhub.app.ACTION_END_TRIP_SAVE_PARKING"
        const val EXTRA_VEHICLE_ID = "extra_vehicle_id"
        const val EXTRA_TRIGGER_SOURCE = "extra_trigger_source"
        const val EXTRA_FORCE_END = "extra_force_end"
        const val EXTRA_SAVE_PARKING = "extra_save_parking"

        fun computePermittedForegroundServiceType(context: Context): Int {
            var type = 0
            val hasLocation = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED

            if (hasLocation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }

            val hasBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }

            if (hasBt && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }

            return type
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private var isTripActive = false
    private val activeTriggers = mutableSetOf<TriggerSource>()
    private var activeVehicleId: String = ""
    private var activeVehicleName: String = ""
    private var activeVehicleRatio: Double = 1.0
    private var primaryTriggerSource: TriggerSource = TriggerSource.BT_STEREO
    private var tripStartIso: String = Instant.now().toString()
    private var lastLat: Double? = null
    private var lastLng: Double? = null
    private var hasFix = false
    private var rawGpsKm = 0.0
    private var sessionBaselineOdoKm = 0.0
    private var lastSessionResetId = 0L
    private val obdSpeedSamples = mutableListOf<Pair<Long, Double>>()
    private var obdPollJob: Job? = null

    private var cachedHomeGeofences: List<GeofenceEntity> = emptyList()
    private var hasDrivenOutsideHome = false
    private var hasPromptedHomeThisTrip = false
    private var arrivedHomeFenceName: String? = null

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            if (loc.hasAccuracy() && loc.accuracy > 55f && hasFix) return
            val prevLat = lastLat
            val prevLng = lastLng
            if (hasFix && prevLat != null && prevLng != null) {
                val distMeters = ParkingAndGeofenceEngine.distanceMeters(prevLat, prevLng, loc.latitude, loc.longitude)
                if (distMeters in 3.0..5000.0) {
                    rawGpsKm += distMeters / 1000.0
                }
            }
            lastLat = loc.latitude
            lastLng = loc.longitude
            hasFix = true
            evaluateHomeGeofenceArrival(loc.latitude, loc.longitude)
            publishLiveSnapshot()
            updateTripNotification()
        }
    }

    private fun evaluateHomeGeofenceArrival(lat: Double, lng: Double) {
        if (cachedHomeGeofences.isEmpty() || activeVehicleId.isBlank()) return
        val matchedHome = ParkingAndGeofenceEngine.findMatchingHomeGeofence(lat, lng, cachedHomeGeofences)
        if (matchedHome == null) {
            hasDrivenOutsideHome = true
            arrivedHomeFenceName = null
        } else {
            arrivedHomeFenceName = matchedHome.name
            if (!hasPromptedHomeThisTrip && (hasDrivenOutsideHome || rawGpsKm >= 0.25)) {
                hasPromptedHomeThisTrip = true
                val vid = activeVehicleId
                val homeName = matchedHome.name
                val snapshotRawKm = rawGpsKm
                scope.launch {
                    HomeArrivalOdoPrompter.promptForHomeOdo(
                        context = this@CarTripForegroundService,
                        vehicleId = vid,
                        homeGeofenceName = homeName,
                        additionalActiveRawGpsKm = snapshotRawKm,
                    )
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requestedVehicleId = intent?.getStringExtra(EXTRA_VEHICLE_ID)?.trim().orEmpty()
        val incomingTrigger = intent?.getStringExtra(EXTRA_TRIGGER_SOURCE)?.let { src ->
            runCatching { TriggerSource.valueOf(src) }.getOrNull()
        } ?: TriggerSource.BT_STEREO
        val forceEnd = intent?.getBooleanExtra(EXTRA_FORCE_END, false) ?: false
        val saveParking = intent?.getBooleanExtra(EXTRA_SAVE_PARKING, true) ?: true

        when (intent?.action) {
            ACTION_END_TRIP_SAVE_PARKING -> {
                if (!isTripActive) {
                    LiveDriveBus.activeDrive.value = ActiveDriveSnapshot()
                    stopSelf()
                    return START_NOT_STICKY
                }
                val (remaining, shouldFinish) = LiveDriveBus.resolveNextActiveTriggers(
                    current = activeTriggers,
                    event = TriggerEvent.End(incomingTrigger, forceEnd = forceEnd),
                )
                activeTriggers.clear()
                activeTriggers.addAll(remaining)
                if (shouldFinish) {
                    finishTripAndSaveParking(saveParking = saveParking)
                } else {
                    publishLiveSnapshot()
                    updateTripNotification()
                }
            }

            else -> {
                handleStartOrAttachTrip(requestedVehicleId, incomingTrigger)
            }
        }
        return START_STICKY
    }

    private fun handleStartOrAttachTrip(requestedVehicleId: String, incomingTrigger: TriggerSource) {
        val fgsType = computePermittedForegroundServiceType(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && fgsType == 0) {
            postPermissionMissingNotification()
            LiveDriveBus.activeDrive.value = ActiveDriveSnapshot()
            stopSelf()
            return
        }

        val initialNoteText = if (isTripActive) {
            buildStatusText()
        } else {
            "กำลังเตรียมบันทึกทริป GPS (${triggerLabel(incomingTrigger)})..."
        }
        val started = runCatching {
            ServiceCompat.startForeground(this, FOREGROUND_ID, buildNotification(initialNoteText), fgsType)
        }.isSuccess
        if (!started) {
            postPermissionMissingNotification()
            stopSelf()
            return
        }

        scope.launch {
            val dao = CarHubDatabase.getInstance(this@CarTripForegroundService).carHubDao()
            val targetVehicle = resolveTargetVehicle(dao, requestedVehicleId)
            if (targetVehicle == null) {
                LiveDriveBus.activeDrive.value = ActiveDriveSnapshot()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return@launch
            }

            cachedHomeGeofences = dao.getActiveGeofences().filter { it.labelType == GeofenceLabelType.HOME }

            if (isTripActive && (activeVehicleId.isBlank() || activeVehicleId == targetVehicle.id)) {
                val (nextTriggers, _) = LiveDriveBus.resolveNextActiveTriggers(
                    current = activeTriggers,
                    event = TriggerEvent.Start(incomingTrigger),
                )
                activeTriggers.clear()
                activeTriggers.addAll(nextTriggers)
                activeVehicleId = targetVehicle.id
                activeVehicleName = targetVehicle.name
                activeVehicleRatio = targetVehicle.odoScaleRatio
                publishLiveSnapshot()
                updateTripNotification()
                return@launch
            }

            // Fresh trip start
            isTripActive = true
            activeVehicleId = targetVehicle.id
            activeVehicleName = targetVehicle.name
            activeVehicleRatio = targetVehicle.odoScaleRatio
            primaryTriggerSource = incomingTrigger
            activeTriggers.clear()
            activeTriggers.add(incomingTrigger)
            tripStartIso = Instant.now().toString()
            rawGpsKm = 0.0
            sessionBaselineOdoKm = 0.0
            lastSessionResetId = 0L
            hasFix = false
            lastLat = null
            lastLng = null
            hasDrivenOutsideHome = false
            hasPromptedHomeThisTrip = false
            arrivedHomeFenceName = null
            obdSpeedSamples.clear()

            publishLiveSnapshot()
            updateTripNotification()
            startLocationUpdates()

            val shouldPollObd = targetVehicle.obdConnectionType != ObdConnectionType.MOCK &&
                targetVehicle.obdAddress.isNotBlank()
            if (shouldPollObd) {
                startObdTelemetryLoop(targetVehicle.id)
            } else {
                obdPollJob?.cancel()
            }
        }
    }

    private suspend fun resolveTargetVehicle(dao: CarHubDao, requestedVehicleId: String): VehicleEntity? {
        if (requestedVehicleId.isNotBlank()) {
            dao.getVehicleById(requestedVehicleId)?.let { return it }
        }
        val currentYear = LocalDate.now().year
        val yearVehicles = dao.getVehiclesByYear(currentYear).ifEmpty {
            dao.getAvailableYears().firstOrNull()?.let { dao.getVehiclesByYear(it) }.orEmpty()
        }
        return yearVehicles.firstOrNull { it.isPrimary } ?: yearVehicles.firstOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val hasLocation = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasLocation) return

        // Seed initial coordinate immediately so short trips still capture GPS
        runCatching {
            fusedLocationClient.lastLocation.addOnSuccessListener { loc ->
                if (loc != null && !hasFix) {
                    lastLat = loc.latitude
                    lastLng = loc.longitude
                    hasFix = true
                    if (ParkingAndGeofenceEngine.findMatchingHomeGeofence(loc.latitude, loc.longitude, cachedHomeGeofences) == null) {
                        hasDrivenOutsideHome = true
                    }
                    publishLiveSnapshot()
                }
            }
        }

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L)
            .setMinUpdateDistanceMeters(5f)
            .build()
        runCatching {
            fusedLocationClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
        }
    }

    private fun startObdTelemetryLoop(vehicleId: String) {
        obdPollJob?.cancel()
        obdPollJob = scope.launch {
            val adapter = MockObdAdapter()
            adapter.connect()
            val dao = CarHubDatabase.getInstance(this@CarTripForegroundService).carHubDao()
            while (isActive) {
                val snap = ObdProtocolEngine.pollSnapshot(adapter)
                val nowMs = System.currentTimeMillis()
                obdSpeedSamples.add(nowMs to snap.speedKmh)
                val worstAlert = snap.alerts.maxByOrNull { it.severity.ordinal }
                dao.insertObdTelemetry(
                    ObdTelemetryEntity(
                        id = "obd_${UUID.randomUUID().toString().take(8)}",
                        vehicleId = vehicleId,
                        year = LocalDate.now().year,
                        timestamp = Instant.now().toString(),
                        pidMask = snap.supportedPids.take(8).joinToString(","),
                        rpm = snap.rpm,
                        speedKmh = snap.speedKmh,
                        coolantTempC = snap.coolantTempC,
                        batteryVoltage = snap.batteryVoltage,
                        fuelLevelPercent = snap.fuelLevelPercent,
                        fuelTicks = snap.fuelTicks,
                        engineLoadPercent = snap.engineLoadPercent,
                        shortTermFuelTrim = snap.shortTermFuelTrim,
                        longTermFuelTrim = snap.longTermFuelTrim,
                        mafGramsPerSec = snap.mafGramsPerSec,
                        obdOdometerKm = snap.obdOdometerKm,
                        alertMessage = worstAlert?.message,
                        alertSeverity = worstAlert?.severity ?: ObdAlertSeverity.INFO,
                    )
                )
                delay(15_000L)
            }
        }
    }

    private fun finishTripAndSaveParking(saveParking: Boolean) {
        obdPollJob?.cancel()
        runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }

        scope.launch {
            val dao = CarHubDatabase.getInstance(this@CarTripForegroundService).carHubDao()
            val year = LocalDate.now().year
            val nowIso = Instant.now().toString()

            applyExternalSessionResetIfNeeded()

            val obdDistKm = if (obdSpeedSamples.size >= 2) {
                ObdProtocolEngine.integrateSpeedDistanceKm(obdSpeedSamples)
            } else {
                0.0
            }

            val vehicle = if (activeVehicleId.isNotBlank()) dao.getVehicleById(activeVehicleId) else null
            val ratio = vehicle?.odoScaleRatio ?: activeVehicleRatio
            val effectiveKm = OdoReconciliationEngine.estimateAdjustedDistanceKm(
                rawGpsKm = rawGpsKm,
                obdDistanceKm = obdDistKm,
                odoScaleRatio = ratio,
            )
            val startOdo = if (sessionBaselineOdoKm > 0.0) sessionBaselineOdoKm else (vehicle?.currentOdoKm ?: 0.0)
            val endOdo = roundMoney(startOdo + effectiveKm)

            if (effectiveKm > 0.05 && vehicle != null) {
                dao.upsertTrip(
                    TripLogEntity(
                        id = "trip_${UUID.randomUUID().toString().take(8)}",
                        vehicleId = vehicle.id,
                        year = year,
                        startTime = tripStartIso,
                        endTime = nowIso,
                        rawGpsKm = roundMoney(rawGpsKm),
                        obdDistanceKm = obdDistKm,
                        adjustedOdoKm = effectiveKm,
                        scaleFactor = ratio,
                        checkpointStart = startOdo,
                        checkpointEnd = endOdo,
                        triggerSource = primaryTriggerSource,
                        isReconciled = false,
                        note = "Auto-recorded (${triggerLabel(primaryTriggerSource)}) • Ratio ×${"%.4f".format(ratio)}",
                        updatedAt = nowIso,
                    )
                )
                dao.upsertVehicle(vehicle.copy(currentOdoKm = endOdo, updatedAt = nowIso))
            }

            var finalLat = lastLat
            var finalLng = lastLng
            if (vehicle != null && (finalLat == null || finalLng == null)) {
                val freshLoc = withTimeoutOrNull(4000L) { fetchSingleLocation() }
                if (freshLoc != null) {
                    finalLat = freshLoc.latitude
                    finalLng = freshLoc.longitude
                }
            }

            if (vehicle != null && finalLat != null && finalLng != null) {
                if (saveParking) {
                    ParkingAutoSaver.saveSpotAndNotify(
                        context = this@CarTripForegroundService,
                        vehicleId = vehicle.id,
                        lat = finalLat,
                        lng = finalLng,
                        triggerSource = primaryTriggerSource,
                    )
                }

                val allFences = dao.getActiveGeofences()
                val homeFence = ParkingAndGeofenceEngine.findMatchingHomeGeofence(finalLat, finalLng, allFences)
                if (homeFence != null && (effectiveKm > 0.05 || hasPromptedHomeThisTrip)) {
                    HomeArrivalOdoPrompter.promptForHomeOdo(
                        context = this@CarTripForegroundService,
                        vehicleId = vehicle.id,
                        homeGeofenceName = homeFence.name,
                        additionalActiveRawGpsKm = 0.0,
                    )
                }
            }

            if (vehicle != null) {
                CarHubCloudSyncClient.autoPushIfConfigured(this@CarTripForegroundService, dao, vehicle.year)
            }

            isTripActive = false
            activeTriggers.clear()
            sessionBaselineOdoKm = 0.0
            lastSessionResetId = 0L
            LiveDriveBus.activeDrive.value = ActiveDriveSnapshot()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchSingleLocation(): Location? {
        val hasLocation = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasLocation) return null

        val fused = suspendCancellableCoroutine<Location?> { cont ->
            val cts = CancellationTokenSource()
            cont.invokeOnCancellation { cts.cancel() }
            fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        if (cont.isActive) cont.resume(loc)
                    } else {
                        fusedLocationClient.lastLocation
                            .addOnSuccessListener { last -> if (cont.isActive) cont.resume(last) }
                            .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                    }
                }
                .addOnFailureListener {
                    fusedLocationClient.lastLocation
                        .addOnSuccessListener { last -> if (cont.isActive) cont.resume(last) }
                        .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                }
        }
        if (fused != null) return fused

        return runCatching {
            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@runCatching null
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()
    }

    /**
     * Applies an externally requested session-baseline reset (e.g. from HomeArrivalOdoPrompter
     * when the driver confirms dashboard ODO while this trip is still recording). The accumulated
     * raw distance is cleared and the segment is restarted from the confirmed [baselineOdoKm]
     * so the already-reconciled distance is not saved a second time when the trip ends.
     */
    private fun applyExternalSessionResetIfNeeded() {
        val live = LiveDriveBus.activeDrive.value
        if (!isTripActive || !live.isRecording) return
        if (live.sessionResetId <= lastSessionResetId) return
        rawGpsKm = 0.0
        obdSpeedSamples.clear()
        tripStartIso = live.startedAtIso.ifBlank { Instant.now().toString() }
        sessionBaselineOdoKm = live.baselineOdoKm
        lastSessionResetId = live.sessionResetId
    }

    private fun publishLiveSnapshot() {
        applyExternalSessionResetIfNeeded()
        val estDelta = OdoReconciliationEngine.estimateAdjustedDistanceKm(
            rawGpsKm = rawGpsKm,
            odoScaleRatio = activeVehicleRatio,
        )
        LiveDriveBus.activeDrive.value = ActiveDriveSnapshot(
            isRecording = isTripActive,
            vehicleId = activeVehicleId,
            vehicleName = activeVehicleName,
            activeTriggers = activeTriggers.toSet(),
            rawGpsKm = roundMoney(rawGpsKm),
            estimatedOdoKmDelta = estDelta,
            odoScaleRatio = activeVehicleRatio,
            startedAtIso = tripStartIso,
            lastLat = lastLat,
            lastLng = lastLng,
            arrivedHomeGeofenceName = arrivedHomeFenceName,
            baselineOdoKm = sessionBaselineOdoKm,
            sessionResetId = lastSessionResetId,
        )
    }

    private fun triggerLabel(trigger: TriggerSource): String = when (trigger) {
        TriggerSource.ANDROID_AUTO -> "Android Auto"
        TriggerSource.BT_STEREO -> "Bluetooth"
        TriggerSource.OBD_AUTO -> "OBD"
        TriggerSource.MANUAL -> "Manual"
        TriggerSource.UNLOGGED_BUCKET -> "Unlogged"
    }

    private fun buildStatusText(): String {
        val triggersText = activeTriggers.joinToString(" + ") { triggerLabel(it) }
            .ifBlank { triggerLabel(primaryTriggerSource) }
        val carPrefix = if (activeVehicleName.isNotBlank()) "$activeVehicleName • " else ""
        val estDelta = OdoReconciliationEngine.estimateAdjustedDistanceKm(rawGpsKm, 0.0, activeVehicleRatio)
        return "${carPrefix}${triggersText} • ${formatMoney2Dec(estDelta)} km (GPS ${formatMoney2Dec(rawGpsKm)} ×${"%.2f".format(activeVehicleRatio)})"
    }

    private fun updateTripNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(FOREGROUND_ID, buildNotification(buildStatusText()))
    }

    private fun buildNotification(text: String): android.app.Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(ParkingAutoSaver.EXTRA_NAV_TAB, "TRIPS_PARKING")
        }
        val pi = PendingIntent.getActivity(
            this,
            201,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("CarHub Active Drive")
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun postPermissionMissingNotification() {
        ensureChannel()
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(ParkingAutoSaver.EXTRA_NAV_TAB, "SETTINGS")
        }
        val pi = PendingIntent.getActivity(
            this,
            202,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("CarHub ต้องการสิทธิ์ Location / Bluetooth")
            .setContentText("แตะเพื่อเปิด CarHub และอนุญาตสิทธิ์สำหรับการบันทึกทริปอัตโนมัติ")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(PERMISSION_NOTICE_ID, notification)
    }

    private fun ensureChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Active Trip & OBD Recording", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        obdPollJob?.cancel()
        runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }
        isTripActive = false
        activeTriggers.clear()
        sessionBaselineOdoKm = 0.0
        lastSessionResetId = 0L
        LiveDriveBus.activeDrive.value = ActiveDriveSnapshot()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
