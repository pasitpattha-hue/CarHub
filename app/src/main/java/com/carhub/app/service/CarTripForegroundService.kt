package com.carhub.app.service

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.ObdTelemetryEntity
import com.carhub.app.data.local.SeedFixtures
import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.roundMoney
import com.carhub.app.domain.MockObdAdapter
import com.carhub.app.domain.ObdProtocolEngine
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class CarTripForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "carhub_trip_channel"
        const val FOREGROUND_ID = 4101
        const val ACTION_START_TRIP = "com.carhub.app.ACTION_START_TRIP"
        const val ACTION_END_TRIP_SAVE_PARKING = "com.carhub.app.ACTION_END_TRIP_SAVE_PARKING"
        const val EXTRA_VEHICLE_ID = "extra_vehicle_id"
        const val EXTRA_TRIGGER_SOURCE = "extra_trigger_source"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private var activeVehicleId: String = SeedFixtures.DEMO_VEHICLE_ID
    private var triggerSource: TriggerSource = TriggerSource.BT_STEREO
    private var tripStartIso: String = Instant.now().toString()
    private var lastLat: Double = 13.7465
    private var lastLng: Double = 100.5347
    private var hasFix = false
    private var rawGpsKm = 0.0
    private val obdSpeedSamples = mutableListOf<Pair<Long, Double>>()
    private var obdPollJob: Job? = null

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            if (hasFix) {
                val distMeters = ParkingAndGeofenceEngine.distanceMeters(lastLat, lastLng, loc.latitude, loc.longitude)
                if (distMeters in 3.0..5000.0) {
                    rawGpsKm += distMeters / 1000.0
                }
            }
            lastLat = loc.latitude
            lastLng = loc.longitude
            hasFix = true
            updateTripNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra(EXTRA_VEHICLE_ID)?.let { activeVehicleId = it }
        intent?.getStringExtra(EXTRA_TRIGGER_SOURCE)?.let { src ->
            runCatching { TriggerSource.valueOf(src) }.getOrNull()?.let { triggerSource = it }
        }

        when (intent?.action) {
            ACTION_END_TRIP_SAVE_PARKING -> {
                finishTripAndSaveParking()
            }
            else -> {
                tripStartIso = Instant.now().toString()
                rawGpsKm = 0.0
                obdSpeedSamples.clear()
                startForeground(FOREGROUND_ID, buildNotification("Recording GPS & OBD trip..."))
                startLocationUpdates()
                startObdTelemetryLoop()
            }
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000L)
            .setMinUpdateDistanceMeters(15f)
            .build()
        runCatching {
            fusedLocationClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
        }
    }

    private fun startObdTelemetryLoop() {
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
                        vehicleId = activeVehicleId,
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

    private fun finishTripAndSaveParking() {
        obdPollJob?.cancel()
        runCatching { fusedLocationClient.removeLocationUpdates(locationCallback) }

        scope.launch {
            val db = CarHubDatabase.getInstance(this@CarTripForegroundService)
            val dao = db.carHubDao()
            val year = LocalDate.now().year
            val nowIso = Instant.now().toString()
            val obdDistKm = ObdProtocolEngine.integrateSpeedDistanceKm(obdSpeedSamples)
            val effectiveKm = roundMoney(if (obdDistKm > 0.0) obdDistKm else rawGpsKm)

            val vehicle = dao.getVehicleById(activeVehicleId)
            val startOdo = vehicle?.currentOdoKm ?: 0.0
            val endOdo = roundMoney(startOdo + effectiveKm)

            if (effectiveKm > 0.05) {
                dao.upsertTrip(
                    TripLogEntity(
                        id = "trip_${UUID.randomUUID().toString().take(8)}",
                        vehicleId = activeVehicleId,
                        year = year,
                        startTime = tripStartIso,
                        endTime = nowIso,
                        rawGpsKm = roundMoney(rawGpsKm),
                        obdDistanceKm = obdDistKm,
                        adjustedOdoKm = effectiveKm,
                        scaleFactor = 1.0,
                        checkpointStart = startOdo,
                        checkpointEnd = endOdo,
                        triggerSource = triggerSource,
                        isReconciled = false,
                        note = "Auto-recorded Dual-BT/GPS trip",
                        updatedAt = nowIso,
                    )
                )
                if (vehicle != null) {
                    dao.upsertVehicle(vehicle.copy(currentOdoKm = endOdo, updatedAt = nowIso))
                }
            }

            ParkingAutoSaver.saveSpotAndNotify(
                context = this@CarTripForegroundService,
                vehicleId = activeVehicleId,
                lat = lastLat,
                lng = lastLng,
                triggerSource = triggerSource,
            )

            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun updateTripNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(
            FOREGROUND_ID,
            buildNotification("Trip in progress • ${roundMoney(rawGpsKm)} km GPS"),
        )
    }

    private fun buildNotification(text: String) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_menu_compass)
        .setContentTitle("CarHub Active Drive")
        .setContentText(text)
        .setOngoing(true)
        .build()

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
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
