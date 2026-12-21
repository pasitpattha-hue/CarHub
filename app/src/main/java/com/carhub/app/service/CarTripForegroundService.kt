package com.carhub.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import androidx.core.content.IntentCompat
import androidx.core.location.LocationListenerCompat
import com.carhub.app.MainActivity
import com.carhub.app.ui.components.computeBearingDegrees
import com.carhub.app.ui.components.isValidCoordinate
import com.carhub.app.ui.components.nativeLocationProviderOrder
import com.carhub.app.ui.components.resolveCurrentGpsLocation
import com.carhub.app.ui.components.smoothHeadingDegrees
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
import com.carhub.app.domain.GpxTrackPoint
import com.carhub.app.domain.ObdConnectionProfile
import com.carhub.app.domain.ObdProtocolEngine
import com.carhub.app.domain.OdoReconciliationEngine
import com.carhub.app.domain.OsmRoadContributorEngine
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

        fun hasLocationPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun canStartForegroundTripService(context: Context): Boolean {
            if (!hasLocationPermission(context)) return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                computePermittedForegroundServiceType(context) != 0
            } else {
                true
            }
        }

        fun computePermittedForegroundServiceType(context: Context): Int {
            var type = 0
            val hasLocation = hasLocationPermission(context)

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
    private var fusedLocationClient: FusedLocationProviderClient? = null
    private var locationManager: LocationManager? = null

    private var isTripActive = false
    private val activeTriggers = mutableSetOf<TriggerSource>()
    private var activeVehicleId: String = ""
    private var activeVehicleName: String = ""
    private var activeVehicleRatio: Double = 1.0
    private var activeVehicleEntity: VehicleEntity? = null
    private var primaryTriggerSource: TriggerSource = TriggerSource.BT_STEREO
    private var tripStartIso: String = Instant.now().toString()
    private var tripStartEpochMs: Long = System.currentTimeMillis()
    private var lastLat: Double? = null
    private var lastLng: Double? = null
    private var hasFix = false
    private var rawGpsKm = 0.0
    private var currentSpeedKmh = 0.0
    private var currentHeadingDeg: Float? = null
    private var lastGpsProviderFixMs = 0L
    private var lastFixEpochMs = 0L
    private var lastCheckpointKm = 0.0
    private var lastCheckpointTimeMs = 0L
    private var sessionBaselineOdoKm = 0.0
    private var lastSessionResetId = 0L
    private val obdSpeedSamples = mutableListOf<Pair<Long, Double>>()
    private var obdPollJob: Job? = null
    private var btWatchdogJob: Job? = null

    private var cachedHomeGeofences: List<GeofenceEntity> = emptyList()
    private val activeGpxPoints = mutableListOf<GpxTrackPoint>()
    private var hasDrivenOutsideHome = false
    private var hasPromptedHomeThisTrip = false
    private var arrivedHomeFenceName: String? = null

    private val accPowerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!isTripActive) return
            when (intent.action) {
                Intent.ACTION_SHUTDOWN -> {
                    persistActiveCheckpoint(force = true)
                    finishTripAndSaveParking(saveParking = true)
                }
                Intent.ACTION_SCREEN_OFF -> {
                    persistActiveCheckpoint(force = true)
                    if (activeTriggers == setOf(TriggerSource.HEAD_UNIT)) {
                        val btConnected = activeVehicleEntity?.let {
                            CarHubAutomationPrefs.isAutoTripOnBluetooth(this@CarTripForegroundService) &&
                                CarBluetoothStateMonitor.isVehicleBluetoothConnected(this@CarTripForegroundService, it)
                        } ?: false
                        if (btConnected) {
                            activeTriggers.clear()
                            activeTriggers.add(TriggerSource.BT_STEREO)
                            primaryTriggerSource = TriggerSource.BT_STEREO
                            publishLiveSnapshot()
                            updateTripNotification()
                        } else {
                            finishTripAndSaveParking(saveParking = true)
                        }
                    }
                }
            }
        }
    }

    private val bluetoothTripReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            if (!isTripActive) return
            val vehicle = activeVehicleEntity ?: return
            if (!CarHubAutomationPrefs.isAutoTripOnBluetooth(context)) return

            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                    if (btState == BluetoothAdapter.STATE_OFF || btState == BluetoothAdapter.STATE_TURNING_OFF) {
                        val (remaining, shouldFinish) = LiveDriveBus.resolveNextActiveTriggers(
                            current = activeTriggers,
                            event = TriggerEvent.End(TriggerSource.BT_STEREO, forceEnd = false),
                        )
                        activeTriggers.clear()
                        activeTriggers.addAll(remaining)
                        if (shouldFinish) {
                            finishTripAndSaveParking(saveParking = true)
                        } else {
                            publishLiveSnapshot()
                            updateTripNotification()
                        }
                    }
                }

                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    val isConnecting: Boolean? = when (intent.action) {
                        BluetoothDevice.ACTION_ACL_CONNECTED -> true
                        BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
                        BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                        BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                            when (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)) {
                                BluetoothProfile.STATE_CONNECTED -> true
                                BluetoothProfile.STATE_DISCONNECTED -> false
                                else -> null
                            }
                        }
                        else -> null
                    } ?: return

                    val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        ?: return
                    val address = runCatching { device.address }.getOrNull().orEmpty()
                    val name = runCatching { device.name }.getOrNull().orEmpty()
                    val matched = BluetoothCarReceiver.matchVehicleForBluetoothDevice(
                        vehicles = listOf(vehicle),
                        deviceAddress = address,
                        deviceName = name,
                        isCarAudioClass = true,
                    ) ?: return

                    if (isConnecting == true) {
                        activeTriggers.add(matched.second)
                        publishLiveSnapshot()
                        updateTripNotification()
                    } else if (intent.action == BluetoothDevice.ACTION_ACL_DISCONNECTED ||
                        !CarBluetoothStateMonitor.isVehicleBluetoothConnected(context, vehicle)
                    ) {
                        val (remaining, shouldFinish) = LiveDriveBus.resolveNextActiveTriggers(
                            current = activeTriggers,
                            event = TriggerEvent.End(matched.second, forceEnd = false),
                        )
                        activeTriggers.clear()
                        activeTriggers.addAll(remaining)
                        if (shouldFinish) {
                            finishTripAndSaveParking(saveParking = true)
                        } else {
                            publishLiveSnapshot()
                            updateTripNotification()
                        }
                    }
                }
            }
        }
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            handleIncomingLocation(loc)
        }
    }

    private val nativeLocationListener = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) {
            handleIncomingLocation(location)
        }
    }

    private fun handleIncomingLocation(loc: Location) {
        if (!isValidCoordinate(loc.latitude, loc.longitude)) return
        val nowMs = System.currentTimeMillis()
        if (loc.provider == LocationManager.GPS_PROVIDER) {
            lastGpsProviderFixMs = nowMs
        } else if ((nowMs - lastGpsProviderFixMs) in 0L..6_000L && loc.hasAccuracy() && loc.accuracy > 35f) {
            return
        }
        if (loc.hasAccuracy() && loc.accuracy > 55f && hasFix) return

        val prevLat = lastLat
        val prevLng = lastLng
        var distMeters = 0.0
        if (hasFix && prevLat != null && prevLng != null) {
            distMeters = ParkingAndGeofenceEngine.distanceMeters(prevLat, prevLng, loc.latitude, loc.longitude)
            if (distMeters in 3.0..5000.0) {
                rawGpsKm += distMeters / 1000.0
            }
        }
        lastLat = loc.latitude
        lastLng = loc.longitude
        hasFix = true
        if (loc.hasSpeed()) {
            currentSpeedKmh = roundMoney((loc.speed * 3.6).coerceAtLeast(0.0))
        } else if (distMeters >= 3.0 && lastFixEpochMs > 0L) {
            val dtSec = (nowMs - lastFixEpochMs) / 1000.0
            if (dtSec in 0.5..10.0) {
                currentSpeedKmh = roundMoney(((distMeters / dtSec) * 3.6).coerceAtLeast(0.0))
            }
        }
        val candidateBearing: Float? = when {
            loc.hasBearing() && (!loc.hasSpeed() || loc.speed >= 1.0f) -> {
                ((loc.bearing % 360f) + 360f) % 360f
            }
            hasFix && prevLat != null && prevLng != null && distMeters >= 5.0 -> {
                computeBearingDegrees(prevLat, prevLng, loc.latitude, loc.longitude)
            }
            else -> null
        }
        if (candidateBearing != null && (currentSpeedKmh >= 3.5 || distMeters >= 5.0)) {
            currentHeadingDeg = smoothHeadingDegrees(currentHeadingDeg, candidateBearing)
        }
        lastFixEpochMs = nowMs
        if (activeGpxPoints.size < 7200 && (activeGpxPoints.isEmpty() || distMeters >= 5.0)) {
            activeGpxPoints.add(
                GpxTrackPoint(
                    lat = loc.latitude,
                    lng = loc.longitude,
                    speedKmh = currentSpeedKmh,
                    headingDeg = currentHeadingDeg,
                    timeIso = Instant.ofEpochMilli(nowMs).toString(),
                )
            )
        }
        evaluateHomeGeofenceArrival(loc.latitude, loc.longitude)
        persistActiveCheckpoint(force = false)
        publishLiveSnapshot()
        updateTripNotification()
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
        fusedLocationClient = runCatching { LocationServices.getFusedLocationProviderClient(this) }.getOrNull()
        locationManager = runCatching { getSystemService(Context.LOCATION_SERVICE) as? LocationManager }.getOrNull()
        ensureChannel()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SHUTDOWN)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(
            this,
            accPowerReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val btFilter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            bluetoothTripReceiver,
            btFilter,
            ContextCompat.RECEIVER_EXPORTED,
        )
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
                val allowBtFallback = CarHubAutomationPrefs.isAutoTripOnBluetooth(this)
                val isBtStillConnected = !forceEnd && allowBtFallback && (
                    activeVehicleEntity?.let {
                        CarBluetoothStateMonitor.isVehicleBluetoothConnected(this, it)
                    } ?: false
                )
                val (remaining, shouldFinish) = LiveDriveBus.resolveEndWithBluetoothFallback(
                    current = activeTriggers,
                    event = TriggerEvent.End(incomingTrigger, forceEnd = forceEnd),
                    isBluetoothStillConnected = isBtStillConnected,
                    allowBluetoothFallback = allowBtFallback,
                )
                activeTriggers.clear()
                activeTriggers.addAll(remaining)
                if (shouldFinish) {
                    finishTripAndSaveParking(saveParking = saveParking)
                } else {
                    if (primaryTriggerSource == incomingTrigger && remaining.isNotEmpty()) {
                        primaryTriggerSource = remaining.first()
                    }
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
        val locationOnlyType = if (hasLocationPermission(this) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            0
        }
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
        }.isSuccess || (
            locationOnlyType != 0 &&
                locationOnlyType != fgsType &&
                runCatching {
                    ServiceCompat.startForeground(this, FOREGROUND_ID, buildNotification(initialNoteText), locationOnlyType)
                }.isSuccess
            )
        if (!started) {
            postPermissionMissingNotification()
            LiveDriveBus.activeDrive.value = ActiveDriveSnapshot()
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
                if (CarHubAutomationPrefs.isAutoTripOnBluetooth(this@CarTripForegroundService) &&
                    CarBluetoothStateMonitor.isVehicleBluetoothConnected(this@CarTripForegroundService, targetVehicle)
                ) {
                    activeTriggers.add(TriggerSource.BT_STEREO)
                }
                activeVehicleEntity = targetVehicle
                activeVehicleId = targetVehicle.id
                activeVehicleName = targetVehicle.name
                activeVehicleRatio = targetVehicle.odoScaleRatio
                publishLiveSnapshot()
                updateTripNotification()
                return@launch
            }

            // Recover any unfinished trip checkpoint left behind by an abrupt ACC power cut
            if (!isTripActive) {
                recoverAbandonedCheckpointIfAny(dao)
            }

            // Fresh trip start
            isTripActive = true
            activeVehicleEntity = targetVehicle
            activeVehicleId = targetVehicle.id
            activeVehicleName = targetVehicle.name
            activeVehicleRatio = targetVehicle.odoScaleRatio
            primaryTriggerSource = incomingTrigger
            activeTriggers.clear()
            activeTriggers.add(incomingTrigger)
            if (CarHubAutomationPrefs.isAutoTripOnBluetooth(this@CarTripForegroundService) &&
                CarBluetoothStateMonitor.isVehicleBluetoothConnected(this@CarTripForegroundService, targetVehicle)
            ) {
                activeTriggers.add(TriggerSource.BT_STEREO)
            }
            tripStartIso = Instant.now().toString()
            tripStartEpochMs = System.currentTimeMillis()
            rawGpsKm = 0.0
            currentSpeedKmh = 0.0
            currentHeadingDeg = null
            lastCheckpointKm = 0.0
            lastCheckpointTimeMs = tripStartEpochMs
            sessionBaselineOdoKm = 0.0
            lastSessionResetId = 0L
            hasFix = false
            lastLat = null
            lastLng = null
            lastGpsProviderFixMs = 0L
            lastFixEpochMs = 0L
            hasDrivenOutsideHome = false
            hasPromptedHomeThisTrip = false
            arrivedHomeFenceName = null
            obdSpeedSamples.clear()
            activeGpxPoints.clear()

            publishLiveSnapshot()
            updateTripNotification()
            startLocationUpdates()
            startBluetoothWatchdogLoop()

            val shouldPollObd = targetVehicle.obdConnectionType != ObdConnectionType.MOCK &&
                targetVehicle.obdAddress.isNotBlank()
            if (shouldPollObd) {
                startObdTelemetryLoop(targetVehicle)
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
        if (!hasLocationPermission(this)) return

        // Seed initial coordinate immediately from GMS and native LocationManager
        runCatching {
            fusedLocationClient?.lastLocation?.addOnSuccessListener { loc ->
                if (loc != null && !hasFix && isValidCoordinate(loc.latitude, loc.longitude)) {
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
        runCatching {
            val lm = locationManager
            val seedProviders = nativeLocationProviderOrder() + LocationManager.PASSIVE_PROVIDER
            val seedLoc = seedProviders.mapNotNull { provider ->
                runCatching { lm?.getLastKnownLocation(provider) }.getOrNull()
            }.firstOrNull { isValidCoordinate(it.latitude, it.longitude) }
            if (seedLoc != null && !hasFix) {
                lastLat = seedLoc.latitude
                lastLng = seedLoc.longitude
                hasFix = true
                if (ParkingAndGeofenceEngine.findMatchingHomeGeofence(seedLoc.latitude, seedLoc.longitude, cachedHomeGeofences) == null) {
                    hasDrivenOutsideHome = true
                }
                publishLiveSnapshot()
            }
        }

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L)
            .setMinUpdateDistanceMeters(5f)
            .build()
        runCatching {
            fusedLocationClient?.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
        }

        val lm = locationManager
        if (lm != null) {
            runCatching {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    2000L,
                    3f,
                    nativeLocationListener,
                    Looper.getMainLooper(),
                )
            }
            val secondaryProvider = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                LocationManager.FUSED_PROVIDER
            } else {
                LocationManager.NETWORK_PROVIDER
            }
            runCatching {
                lm.requestLocationUpdates(
                    secondaryProvider,
                    4000L,
                    8f,
                    nativeLocationListener,
                    Looper.getMainLooper(),
                )
            }
        }
    }

    private fun startObdTelemetryLoop(vehicle: VehicleEntity) {
        obdPollJob?.cancel()
        obdPollJob = scope.launch {
            val transport = ObdProtocolEngine.createTransport(
                context = this@CarTripForegroundService,
                profile = ObdConnectionProfile(
                    type = vehicle.obdConnectionType,
                    address = vehicle.obdAddress,
                ),
            )
            val dao = CarHubDatabase.getInstance(this@CarTripForegroundService).carHubDao()
            var isConnected = false
            try {
                while (isActive) {
                    if (!isConnected) {
                        isConnected = runCatching { transport.connect() }.getOrDefault(false)
                        if (!isConnected) {
                            delay(15_000L)
                            continue
                        }
                    }

                    val snap = runCatching {
                        ObdProtocolEngine.pollSnapshot(
                            transport = transport,
                            gaugeTotalTicks = vehicle.gaugeTotalTicks,
                            gaugeAllowHalfTicks = vehicle.gaugeAllowHalfTicks,
                        )
                    }.getOrNull()

                    if (snap == null || (snap.supportedPids.isEmpty() && snap.batteryVoltage <= 0.0 && snap.rpm <= 0.0)) {
                        isConnected = false
                        runCatching { transport.disconnect() }
                        delay(15_000L)
                        continue
                    }

                    val nowMs = System.currentTimeMillis()
                    obdSpeedSamples.add(nowMs to snap.speedKmh)
                    if (snap.speedKmh > 0.0) {
                        currentSpeedKmh = roundMoney(snap.speedKmh)
                        publishLiveSnapshot()
                    }
                    val worstAlert = snap.alerts.maxByOrNull { it.severity.ordinal }
                    dao.insertObdTelemetry(
                        ObdTelemetryEntity(
                            id = "obd_${UUID.randomUUID().toString().take(8)}",
                            vehicleId = vehicle.id,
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
            } finally {
                runCatching { transport.disconnect() }
            }
        }
    }

    private fun startBluetoothWatchdogLoop() {
        btWatchdogJob?.cancel()
        btWatchdogJob = scope.launch {
            var consecutiveBtDisconnects = 0
            while (isActive && isTripActive) {
                delay(15_000L)
                if (!isTripActive) break
                val vehicle = activeVehicleEntity ?: continue
                val ctx = this@CarTripForegroundService
                if (!CarHubAutomationPrefs.isAutoTripOnBluetooth(ctx)) continue
                if (!CarBluetoothStateMonitor.hasBluetoothConnectPermission(ctx)) continue

                val isBtConnected = CarBluetoothStateMonitor.isVehicleBluetoothConnected(ctx, vehicle)
                if (isBtConnected) {
                    consecutiveBtDisconnects = 0
                    if (TriggerSource.BT_STEREO !in activeTriggers) {
                        activeTriggers.add(TriggerSource.BT_STEREO)
                        publishLiveSnapshot()
                        updateTripNotification()
                    }
                } else if (activeTriggers == setOf(TriggerSource.BT_STEREO)) {
                    consecutiveBtDisconnects += 1
                    if (consecutiveBtDisconnects >= 2) {
                        finishTripAndSaveParking(saveParking = true)
                        break
                    }
                } else {
                    consecutiveBtDisconnects = 0
                }
            }
        }
    }

    private fun finishTripAndSaveParking(saveParking: Boolean) {
        obdPollJob?.cancel()
        btWatchdogJob?.cancel()
        runCatching { fusedLocationClient?.removeLocationUpdates(locationCallback) }
        runCatching { locationManager?.removeUpdates(nativeLocationListener) }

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
            val startOdo = if (sessionBaselineOdoKm > 0.0) {
                maxOf(sessionBaselineOdoKm, vehicle?.lastConfirmedOdoKm ?: 0.0)
            } else {
                vehicle?.currentOdoKm ?: 0.0
            }
            val endOdo = roundMoney(startOdo + effectiveKm)

            if (effectiveKm > 0.05 && vehicle != null) {
                val tripId = "trip_${UUID.randomUUID().toString().take(8)}"
                dao.upsertTrip(
                    TripLogEntity(
                        id = tripId,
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
                OsmRoadContributorEngine.saveClippedTripGpx(
                    context = this@CarTripForegroundService,
                    tripId = tripId,
                    points = activeGpxPoints.toList(),
                    geofences = dao.getActiveGeofences(),
                )
                val nextCurrentOdo = roundMoney(maxOf(vehicle.currentOdoKm, endOdo))
                // Do not bump vehicle.updatedAt on automatic trip end so Phone BT disconnects
                // never masquerade as a newer manual edit over Head Unit ODO edits.
                dao.upsertVehicle(vehicle.copy(currentOdoKm = nextCurrentOdo))
            }
            activeGpxPoints.clear()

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
                val vSchedules = dao.getSchedulesByYear(vehicle.year).filter { it.vehicleId == vehicle.id && it.isActive }
                if (vSchedules.isNotEmpty()) {
                    val vTrips = dao.getTripsByYear(vehicle.year).filter { it.vehicleId == vehicle.id }
                    val pendingKm = vTrips.filter { !it.isReconciled }.sumOf { it.adjustedOdoKm }
                    val liveOdo = com.carhub.app.domain.MaintenanceForecastEngine.computeLiveEstimatedOdo(vehicle.lastConfirmedOdoKm, pendingKm)
                    val vLogs = dao.getMaintenanceLogsByYear(vehicle.year).filter { it.vehicleId == vehicle.id }
                    val forecasts = com.carhub.app.domain.MaintenanceForecastEngine.evaluateSchedules(
                        schedules = vSchedules,
                        historyLogs = vLogs,
                        liveEstimatedOdoKm = liveOdo,
                        todayIso = LocalDate.now().toString(),
                    )
                    MaintenanceAlertNotifier.checkAndNotify(this@CarTripForegroundService, forecasts, vehicle.name)
                }
                CarHubCloudSyncClient.autoPushIfConfigured(this@CarTripForegroundService, dao, vehicle.year)
            }

            CarHubAutomationPrefs.setActiveTripCheckpoint(this@CarTripForegroundService, null)
            isTripActive = false
            activeTriggers.clear()
            currentSpeedKmh = 0.0
            currentHeadingDeg = null
            sessionBaselineOdoKm = 0.0
            lastSessionResetId = 0L
            LiveDriveBus.activeDrive.value = ActiveDriveSnapshot()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchSingleLocation(): Location? {
        return resolveCurrentGpsLocation(this)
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
        lastCheckpointKm = 0.0
        obdSpeedSamples.clear()
        tripStartIso = live.startedAtIso.ifBlank { Instant.now().toString() }
        tripStartEpochMs = live.startedAtEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        sessionBaselineOdoKm = live.baselineOdoKm
        lastSessionResetId = live.sessionResetId
        hasPromptedHomeThisTrip = false
        arrivedHomeFenceName = null
        persistActiveCheckpoint(force = true)
    }

    private fun persistActiveCheckpoint(force: Boolean) {
        if (!isTripActive || activeVehicleId.isBlank()) return
        val nowMs = System.currentTimeMillis()
        if (!force && (rawGpsKm - lastCheckpointKm) < 0.05 && (nowMs - lastCheckpointTimeMs) < 20_000L) {
            return
        }
        lastCheckpointKm = rawGpsKm
        lastCheckpointTimeMs = nowMs
        CarHubAutomationPrefs.setActiveTripCheckpoint(
            this,
            ActiveTripCheckpoint(
                vehicleId = activeVehicleId,
                vehicleName = activeVehicleName,
                tripStartIso = tripStartIso,
                startedAtEpochMs = tripStartEpochMs,
                rawGpsKm = roundMoney(rawGpsKm),
                odoScaleRatio = activeVehicleRatio,
                baselineOdoKm = sessionBaselineOdoKm,
                lastLat = lastLat,
                lastLng = lastLng,
                triggerSource = primaryTriggerSource,
                updatedAtMs = nowMs,
            ),
        )
    }

    private suspend fun recoverAbandonedCheckpointIfAny(dao: CarHubDao) {
        val cp = CarHubAutomationPrefs.getActiveTripCheckpoint(this) ?: return
        CarHubAutomationPrefs.setActiveTripCheckpoint(this, null)
        if (cp.rawGpsKm <= 0.05) return

        val pendingManual = CarHubAutomationPrefs.getPendingManualOdos(this)[cp.vehicleId]
        if (pendingManual != null && pendingManual.editedAtEpochMs >= cp.updatedAtMs) {
            return
        }

        val vehicle = dao.getVehicleById(cp.vehicleId) ?: return
        val ratio = vehicle.odoScaleRatio.takeIf { it > 0.0 } ?: cp.odoScaleRatio
        val effectiveKm = OdoReconciliationEngine.estimateAdjustedDistanceKm(
            rawGpsKm = cp.rawGpsKm,
            obdDistanceKm = 0.0,
            odoScaleRatio = ratio,
        )
        if (effectiveKm <= 0.05) return

        val nowIso = Instant.now().toString()
        val endIso = if (cp.updatedAtMs > 0L) Instant.ofEpochMilli(cp.updatedAtMs).toString() else nowIso
        val startOdo = if (cp.baselineOdoKm > 0.0) maxOf(cp.baselineOdoKm, vehicle.lastConfirmedOdoKm) else vehicle.currentOdoKm
        val endOdo = roundMoney(startOdo + effectiveKm)
        dao.upsertTrip(
            TripLogEntity(
                id = "trip_rec_${UUID.randomUUID().toString().take(8)}",
                vehicleId = vehicle.id,
                year = vehicle.year,
                startTime = cp.tripStartIso.ifBlank { nowIso },
                endTime = endIso,
                rawGpsKm = roundMoney(cp.rawGpsKm),
                obdDistanceKm = 0.0,
                adjustedOdoKm = effectiveKm,
                scaleFactor = ratio,
                checkpointStart = startOdo,
                checkpointEnd = endOdo,
                triggerSource = cp.triggerSource,
                isReconciled = false,
                note = "Recovered after power cut (ACC OFF) • Ratio ×${"%.4f".format(ratio)}",
                updatedAt = nowIso,
            )
        )
        val nextCurrentOdo = roundMoney(maxOf(vehicle.currentOdoKm, endOdo))
        dao.upsertVehicle(vehicle.copy(currentOdoKm = nextCurrentOdo))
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
            liveSpeedKmh = currentSpeedKmh,
            startedAtIso = tripStartIso,
            startedAtEpochMs = tripStartEpochMs,
            lastLat = lastLat,
            lastLng = lastLng,
            liveHeadingDeg = currentHeadingDeg,
            arrivedHomeGeofenceName = arrivedHomeFenceName,
            baselineOdoKm = sessionBaselineOdoKm,
            sessionResetId = lastSessionResetId,
        )
    }

    private fun triggerLabel(trigger: TriggerSource): String = when (trigger) {
        TriggerSource.ANDROID_AUTO -> "Android Auto"
        TriggerSource.BT_STEREO -> "Bluetooth"
        TriggerSource.OBD_AUTO -> "OBD"
        TriggerSource.HEAD_UNIT -> "จอแอนดรอยด์รถ"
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
        runCatching { unregisterReceiver(accPowerReceiver) }
        runCatching { unregisterReceiver(bluetoothTripReceiver) }
        obdPollJob?.cancel()
        btWatchdogJob?.cancel()
        runCatching { fusedLocationClient?.removeLocationUpdates(locationCallback) }
        runCatching { locationManager?.removeUpdates(nativeLocationListener) }
        isTripActive = false
        activeVehicleEntity = null
        activeTriggers.clear()
        currentSpeedKmh = 0.0
        currentHeadingDeg = null
        sessionBaselineOdoKm = 0.0
        lastSessionResetId = 0L
        LiveDriveBus.activeDrive.value = ActiveDriveSnapshot()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
