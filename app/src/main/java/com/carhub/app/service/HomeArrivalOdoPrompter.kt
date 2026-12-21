package com.carhub.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.carhub.app.MainActivity
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.model.roundMoney
import com.carhub.app.data.remote.CarHubCloudSyncClient
import com.carhub.app.domain.OdoReconciliationEngine
import java.time.Instant
import java.util.UUID

data class HomeOdoCalibrationOutcome(
    val ok: Boolean,
    val message: String,
    val newConfirmedOdoKm: Double = 0.0,
    val previousRatio: Double = 1.0,
    val calibratedRatio: Double = 1.0,
    val reconciledTripCount: Int = 0,
)

/**
 * Triggers an easy 1-step Odometer prompt when the car arrives inside a HOME geofence,
 * reconciles all pending GPS trips 100% proportionally, and updates the vehicle's
 * persistent GPS-to-ODO calibration ratio (`odoScaleRatio`).
 */
object HomeArrivalOdoPrompter {

    const val CHANNEL_ID = "carhub_home_odo_channel"
    const val NOTIFICATION_ID = 4105
    const val ACTION_SUBMIT_HOME_ODO = "com.carhub.app.ACTION_SUBMIT_HOME_ODO"
    const val KEY_HOME_ODO_INPUT = "key_home_odo_input"
    const val EXTRA_VEHICLE_ID = "extra_home_odo_vehicle_id"
    const val EXTRA_OPEN_HOME_ODO_DIALOG = "extra_open_home_odo_dialog"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Home Arrival ODO & Ratio Calibration",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Prompts for dashboard ODO when arriving at Home geofence to calibrate GPS ratio"
                }
            )
        }
    }

    /**
     * Converts the live in-progress GPS trip segment into a pending [TripLogEntity] so ODO
     * calibration folds it cleanly into the reconciliation instead of ignoring or double-counting it.
     */
    fun buildActiveTripSegmentIfNeeded(
        vehicle: VehicleEntity,
        activeDrive: ActiveDriveSnapshot,
        pendingTrips: List<TripLogEntity>,
        nowIso: String,
        note: String = "Active trip segment finalized on ODO calibration",
    ): TripLogEntity? {
        if (!activeDrive.isRecording) return null
        if (activeDrive.vehicleId != vehicle.id) return null
        if (activeDrive.rawGpsKm <= 0.05) return null
        if (pendingTrips.any { it.startTime == activeDrive.startedAtIso }) return null
        return TripLogEntity(
            id = "trip_active_${activeDrive.sessionResetId}_${UUID.randomUUID().toString().take(8)}",
            vehicleId = vehicle.id,
            year = vehicle.year,
            startTime = activeDrive.startedAtIso.ifBlank { nowIso },
            endTime = nowIso,
            rawGpsKm = roundMoney(activeDrive.rawGpsKm),
            obdDistanceKm = 0.0,
            adjustedOdoKm = roundMoney(activeDrive.estimatedOdoKmDelta),
            scaleFactor = activeDrive.odoScaleRatio.takeIf { it > 0.0 } ?: vehicle.odoScaleRatio,
            checkpointStart = roundMoney(vehicle.currentOdoKm),
            checkpointEnd = roundMoney(vehicle.currentOdoKm + activeDrive.estimatedOdoKmDelta),
            triggerSource = activeDrive.activeTriggers.firstOrNull() ?: TriggerSource.BT_STEREO,
            isReconciled = false,
            note = note,
            updatedAt = nowIso,
        )
    }

    suspend fun promptForHomeOdo(
        context: Context,
        vehicleId: String,
        homeGeofenceName: String,
        additionalActiveRawGpsKm: Double = 0.0,
        postNotification: Boolean = true,
        respectHomePromptPref: Boolean = true,
    ) {
        if (respectHomePromptPref && !CarHubAutomationPrefs.isHomeOdoPromptEnabled(context)) return
        val dao = CarHubDatabase.getInstance(context).carHubDao()
        val vehicle = dao.getVehicleById(vehicleId) ?: return
        val pendingTrips = dao.getPendingTrips(vehicle.year, vehicle.id)
        val pendingRawGps = roundMoney(
            pendingTrips.sumOf { if (it.obdDistanceKm > 0.0) it.obdDistanceKm else it.rawGpsKm } +
                additionalActiveRawGpsKm.coerceAtLeast(0.0)
        )
        val estimatedDelta = OdoReconciliationEngine.estimateAdjustedDistanceKm(
            rawGpsKm = pendingRawGps,
            odoScaleRatio = vehicle.odoScaleRatio,
        )
        val estimatedOdo = roundMoney(maxOf(vehicle.currentOdoKm, vehicle.lastConfirmedOdoKm + estimatedDelta))

        val prompt = PendingHomeOdoPrompt(
            vehicleId = vehicle.id,
            vehicleName = vehicle.name,
            homeGeofenceName = homeGeofenceName,
            lastConfirmedOdoKm = vehicle.lastConfirmedOdoKm,
            estimatedOdoKm = estimatedOdo,
            pendingRawGpsKm = pendingRawGps,
            currentRatio = vehicle.odoScaleRatio,
            detectedAtIso = Instant.now().toString(),
        )
        CarHubAutomationPrefs.setPendingHomeOdoPrompt(context, prompt)
        if (postNotification) {
            postHomeOdoNotification(context, prompt)
        }
    }

    fun postHomeOdoNotification(context: Context, prompt: PendingHomeOdoPrompt) {
        ensureChannel(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_HOME_ODO_DIALOG, true)
        }
        val contentPi = PendingIntent.getActivity(
            context,
            301,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val remoteInput = RemoteInput.Builder(KEY_HOME_ODO_INPUT)
            .setLabel("เลขไมล์หน้าปัดตอนนี้ (คาดการณ์ ${formatMoney2Dec(prompt.estimatedOdoKm)} km)")
            .build()
        val submitIntent = Intent(context, CarHubNotificationActionReceiver::class.java).apply {
            action = ACTION_SUBMIT_HOME_ODO
            putExtra(EXTRA_VEHICLE_ID, prompt.vehicleId)
        }
        val submitPi = PendingIntent.getBroadcast(
            context,
            302,
            submitIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val inlineOdoAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_edit,
            "กรอกเลขไมล์ ODO",
            submitPi,
        ).addRemoteInput(remoteInput).build()

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("ถึง ${prompt.homeGeofenceName} แล้ว — บันทึกเลขไมล์ ODO")
            .setContentText("${prompt.vehicleName} • คาดการณ์ ${formatMoney2Dec(prompt.estimatedOdoKm)} km (Ratio ×${"%.4f".format(prompt.currentRatio)})")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "รถเข้าเขต ${prompt.homeGeofenceName} แล้ว\n" +
                        "• ไมล์ยืนยันล่าสุด: ${formatMoney2Dec(prompt.lastConfirmedOdoKm)} km\n" +
                        "• ระยะ GPS รอบนี้: ${formatMoney2Dec(prompt.pendingRawGpsKm)} km (คาดการณ์ ${formatMoney2Dec(prompt.estimatedOdoKm)} km)\n" +
                        "กรอกเลขไมล์หน้าปัดจริงเพื่อบันทึกข้อมูลและปรับ Ratio อัตโนมัติ"
                )
            )
            .setContentIntent(contentPi)
            .setAutoCancel(true)
            .addAction(inlineOdoAction)
            .build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
    }

    suspend fun applyConfirmedHomeOdo(
        context: Context,
        vehicleId: String,
        newConfirmedOdoKm: Double,
        stopActiveTripOnConfirm: Boolean = true,
    ): HomeOdoCalibrationOutcome {
        val db = CarHubDatabase.getInstance(context)
        val dao = db.carHubDao()
        val vehicle = dao.getVehicleById(vehicleId)
            ?: return HomeOdoCalibrationOutcome(false, "ไม่พบข้อมูลรถยนต์")

        val cleanNewOdo = roundMoney(newConfirmedOdoKm)
        if (cleanNewOdo < vehicle.lastConfirmedOdoKm) {
            return HomeOdoCalibrationOutcome(
                ok = false,
                message = "เลขไมล์ใหม่ (${formatMoney2Dec(cleanNewOdo)}) น้อยกว่าเลขไมล์ยืนยันล่าสุด (${formatMoney2Dec(vehicle.lastConfirmedOdoKm)})",
            )
        }

        val nowIso = Instant.now().toString()
        val pendingTrips = dao.getPendingTrips(vehicle.year, vehicle.id)

        // If a trip is still actively recording for this vehicle (e.g. awaiting ODO calibration
        // after pressing Parking or arriving Home), fold that live segment into this reconciliation
        // so the ratio is calibrated against the full trip just driven.
        val activeDrive = LiveDriveBus.activeDrive.value
        val activeSegment = buildActiveTripSegmentIfNeeded(
            vehicle = vehicle,
            activeDrive = activeDrive,
            pendingTrips = pendingTrips,
            nowIso = nowIso,
            note = "Active trip segment finalized on ODO calibration",
        )

        val tripsForReconcile = if (activeSegment != null) pendingTrips + activeSegment else pendingTrips

        val rec = OdoReconciliationEngine.reconcile(
            vehicleId = vehicle.id,
            year = vehicle.year,
            lastConfirmedOdoKm = vehicle.lastConfirmedOdoKm,
            newConfirmedOdoKm = cleanNewOdo,
            pendingTrips = tripsForReconcile,
            fuelMode = vehicle.fuelMode,
            timestampIso = nowIso,
        )

        if (rec.reconciledTrips.isNotEmpty()) {
            dao.upsertTrips(rec.reconciledTrips)
        }

        val calibratedRatio = OdoReconciliationEngine.computeCalibratedOdoRatio(
            previousRatio = vehicle.odoScaleRatio,
            segmentScaleFactor = rec.scaleFactor,
            sumRawGpsKm = rec.sumRawTripKm,
        )

        val resolvedInitialOdo = rec.inferredInitialOdoKm
            ?: vehicle.initialOdoKm.takeIf { it > 0.0 }
            ?: cleanNewOdo
        val updatedVehicle = vehicle.copy(
            initialOdoKm = resolvedInitialOdo,
            currentOdoKm = cleanNewOdo,
            lastConfirmedOdoKm = cleanNewOdo,
            odoScaleRatio = calibratedRatio,
            updatedAt = nowIso,
        )
        dao.upsertVehicle(updatedVehicle)
        db.flushWalCheckpoint()
        CarHubAutomationPrefs.savePendingManualOdo(
            context,
            PendingManualVehicleOdo(
                vehicleId = updatedVehicle.id,
                year = updatedVehicle.year,
                previousConfirmedOdoKm = vehicle.lastConfirmedOdoKm,
                initialOdoKm = updatedVehicle.initialOdoKm,
                currentOdoKm = updatedVehicle.currentOdoKm,
                lastConfirmedOdoKm = updatedVehicle.lastConfirmedOdoKm,
                editedAtIso = nowIso,
                editedAtEpochMs = Instant.now().toEpochMilli(),
            ),
        )
        CarHubAutomationPrefs.setActiveTripCheckpoint(context, null)

        // The active segment just finalized was reconciled into Room above; reset the live session
        // baseline to the actual ODO so nothing double-counts or overwrites with stale ODO.
        val wasRecordingThisVehicle = activeDrive.isRecording && activeDrive.vehicleId == vehicle.id
        if (wasRecordingThisVehicle) {
            LiveDriveBus.resetActiveSessionBaseline(cleanNewOdo, nowIso)
        }

        CarHubAutomationPrefs.setPendingHomeOdoPrompt(context, null)
        runCatching {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(NOTIFICATION_ID)
        }

        if (stopActiveTripOnConfirm && wasRecordingThisVehicle) {
            DriveTriggerLauncher.endTripForTrigger(
                context = context,
                vehicleId = vehicle.id,
                triggerSource = TriggerSource.MANUAL,
                saveParking = false,
                forceEnd = true,
            )
        }

        CarHubCloudSyncClient.autoPushIfConfigured(context, dao, vehicle.year)

        val stoppedSuffix = if (stopActiveTripOnConfirm && wasRecordingThisVehicle) " • หยุดจับ ODO แล้ว" else ""
        return HomeOdoCalibrationOutcome(
            ok = true,
            message = "บันทึก ODO ${formatMoney2Dec(cleanNewOdo)} km • ปรับ GPS Ratio เป็น ×${"%.4f".format(calibratedRatio)} (${rec.reconciledTrips.size} ทริป)$stoppedSuffix",
            newConfirmedOdoKm = cleanNewOdo,
            previousRatio = vehicle.odoScaleRatio,
            calibratedRatio = calibratedRatio,
            reconciledTripCount = rec.reconciledTrips.size,
        )
    }
}
