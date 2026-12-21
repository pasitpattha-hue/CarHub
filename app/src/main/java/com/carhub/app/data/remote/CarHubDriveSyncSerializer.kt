package com.carhub.app.data.remote

import com.carhub.app.data.local.CarHubDao
import com.carhub.app.data.local.DtcLogEntity
import com.carhub.app.data.local.EmergencyDocEntity
import com.carhub.app.data.local.FuelLogEntity
import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.HubOutboxEntity
import com.carhub.app.data.local.MaintenanceLogEntity
import com.carhub.app.data.local.MaintenanceScheduleEntity
import com.carhub.app.data.local.ObdTelemetryEntity
import com.carhub.app.data.local.ParkingLogEntity
import com.carhub.app.data.local.TollsOtherEntity
import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.CarHubDriveWorkbook
import com.carhub.app.data.model.HubOutboxEvent
import com.carhub.app.data.model.UpcomingObligation
import com.carhub.app.data.model.roundMoney
import com.carhub.app.domain.MaintenanceForecastEngine
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Serializes all 12 Room tables into the YYYY_CarHub Google Sheets / Drive contract,
 * including ANALYTICS_HUB_OUTBOX (HUB_OUTBOX + UPCOMING_OBLIGATIONS).
 */
object CarHubDriveSyncSerializer {

    suspend fun buildWorkbook(
        dao: CarHubDao,
        year: Int,
        todayIso: String,
        updatedAt: String = Instant.now().toString(),
    ): CarHubDriveWorkbook {
        val vehicles = dao.getVehiclesByYear(year)
        val fuelLogs = dao.getFuelLogsByYear(year)
        val tripLogs = dao.getTripsByYear(year)
        val obd = dao.getObdTelemetryByYear(year)
        val dtcs = dao.getDtcLogsByYear(year)
        val schedules = dao.getSchedulesByYear(year)
        val maintLogs = dao.getMaintenanceLogsByYear(year)
        val parking = dao.getParkingLogsByYear(year)
        val tolls = dao.getTollsOtherByYear(year)
        val docs = dao.getEmergencyDocs()
        val geofences = dao.getAllGeofences()
        val outbox = dao.getHubOutboxByYear(year)

        val primaryVehicle = vehicles.firstOrNull { it.isPrimary } ?: vehicles.firstOrNull()
        val pendingTripsKm = tripLogs.filter { !it.isReconciled }.sumOf { it.adjustedOdoKm }
        val liveOdo = (primaryVehicle?.lastConfirmedOdoKm ?: 0.0) + pendingTripsKm

        val forecasts = MaintenanceForecastEngine.evaluateSchedules(
            schedules = schedules,
            historyLogs = maintLogs,
            liveEstimatedOdoKm = liveOdo,
            todayIso = todayIso,
        )
        val obligations = MaintenanceForecastEngine.buildUpcomingObligations(
            forecasts = forecasts,
            horizonDays = 90,
            updatedAt = updatedAt,
        )

        val outboxRows = outbox.map { it.toHubOutboxEvent() }.map { it.toMap() }
        val obligationRows = obligations.map { it.toMap() }

        return CarHubDriveWorkbook(
            sheetName = "${year}_CarHub",
            year = year,
            exportedAt = updatedAt,
            vehicles = vehicles.map { it.toMap() },
            fuelLogs = fuelLogs.map { it.toMap() },
            tripLogs = tripLogs.map { it.toMap() },
            obdTelemetry = obd.map { it.toMap() },
            dtcLogs = dtcs.map { it.toMap() },
            maintenanceSchedules = schedules.map { it.toMap() },
            maintenanceLogs = maintLogs.map { it.toMap() },
            parkingLogs = parking.map { it.toMap() },
            tollsOther = tolls.map { it.toMap() },
            emergencyDocs = docs.map { it.toMap() },
            geofences = geofences.map { it.toMap() },
            analyticsHubOutbox = mapOf(
                "HUB_OUTBOX" to outboxRows,
                "UPCOMING_OBLIGATIONS" to obligationRows,
            ),
        )
    }

    fun toJson(workbook: CarHubDriveWorkbook): String {
        val root = JSONObject()
        root.put("sheetName", workbook.sheetName)
        root.put("year", workbook.year)
        root.put("exportedAt", workbook.exportedAt)
        val tabs = JSONObject()
        tabs.put("VEHICLES", listToJsonArray(workbook.vehicles))
        tabs.put("FUEL_LOGS", listToJsonArray(workbook.fuelLogs))
        tabs.put("TRIP_LOGS", listToJsonArray(workbook.tripLogs))
        tabs.put("OBD_TELEMETRY", listToJsonArray(workbook.obdTelemetry))
        tabs.put("DTC_LOGS", listToJsonArray(workbook.dtcLogs))
        tabs.put("MAINTENANCE_SCHEDULES", listToJsonArray(workbook.maintenanceSchedules))
        tabs.put("MAINTENANCE_LOGS", listToJsonArray(workbook.maintenanceLogs))
        tabs.put("PARKING_LOGS", listToJsonArray(workbook.parkingLogs))
        tabs.put("TOLLS_OTHER", listToJsonArray(workbook.tollsOther))
        tabs.put("EMERGENCY_DOCS", listToJsonArray(workbook.emergencyDocs))
        tabs.put("GEOFENCES", listToJsonArray(workbook.geofences))
        val hubObj = JSONObject()
        hubObj.put("HUB_OUTBOX", listToJsonArray(workbook.analyticsHubOutbox["HUB_OUTBOX"].orEmpty()))
        hubObj.put("UPCOMING_OBLIGATIONS", listToJsonArray(workbook.analyticsHubOutbox["UPCOMING_OBLIGATIONS"].orEmpty()))
        tabs.put("ANALYTICS_HUB_OUTBOX", hubObj)
        root.put("tabs", tabs)
        return root.toString(2)
    }

    private fun listToJsonArray(rows: List<Map<String, Any?>>): JSONArray {
        val arr = JSONArray()
        rows.forEach { row ->
            val obj = JSONObject()
            row.forEach { (k, v) -> obj.put(k, v ?: JSONObject.NULL) }
            arr.put(obj)
        }
        return arr
    }

    private fun VehicleEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "year" to year, "name" to name, "plateNumber" to plateNumber,
        "makeModel" to makeModel, "fuelMode" to fuelMode.name,
        "initialOdoKm" to roundMoney(resolvedInitialOdoKm()), "currentOdoKm" to roundMoney(currentOdoKm),
        "lastConfirmedOdoKm" to roundMoney(lastConfirmedOdoKm), "tankCapacityLiters" to roundMoney(tankCapacityLiters),
        "gaugeTotalTicks" to gaugeTotalTicks, "gaugeAllowHalfTicks" to gaugeAllowHalfTicks, "odoScaleRatio" to odoScaleRatio, "calibrationFactor" to odoScaleRatio,
        "btStereoName" to btStereoName, "btStereoMac" to btStereoMac,
        "obdConnectionType" to obdConnectionType.name, "obdAddress" to obdAddress,
        "isActive" to isActive, "isPrimary" to isPrimary, "updatedAt" to updatedAt,
    )

    private fun FuelLogEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "vehicleId" to vehicleId, "year" to year, "date" to date,
        "odometerKm" to roundMoney(odometerKm), "litersOrKwh" to roundMoney(litersOrKwh),
        "pricePerUnit" to roundMoney(pricePerUnit), "totalCost" to roundMoney(totalCost),
        "isFullTank" to isFullTank, "ticksBefore" to ticksBefore, "ticksAfter" to ticksAfter,
        "stationName" to stationName, "fuelGrade" to fuelGrade,
        "computedKmPerUnit" to computedKmPerUnit?.let(::roundMoney),
        "costPerKm" to costPerKm?.let(::roundMoney), "linkedTxRefId" to linkedTxRefId,
        "updatedAt" to updatedAt,
    )

    private fun TripLogEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "vehicleId" to vehicleId, "year" to year, "startTime" to startTime,
        "endTime" to endTime, "rawGpsKm" to roundMoney(rawGpsKm), "obdDistanceKm" to roundMoney(obdDistanceKm),
        "adjustedOdoKm" to roundMoney(adjustedOdoKm), "scaleFactor" to scaleFactor,
        "checkpointStart" to roundMoney(checkpointStart), "checkpointEnd" to roundMoney(checkpointEnd),
        "triggerSource" to triggerSource.name, "isReconciled" to isReconciled,
        "isUnloggedBucket" to isUnloggedBucket, "updatedAt" to updatedAt,
    )

    private fun ObdTelemetryEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "vehicleId" to vehicleId, "year" to year, "timestamp" to timestamp,
        "pidMask" to pidMask, "rpm" to rpm, "speedKmh" to speedKmh, "coolantTempC" to coolantTempC,
        "batteryVoltage" to roundMoney(batteryVoltage), "fuelLevelPercent" to fuelLevelPercent,
        "fuelTicks" to fuelTicks, "engineLoadPercent" to engineLoadPercent,
        "shortTermFuelTrim" to shortTermFuelTrim, "longTermFuelTrim" to longTermFuelTrim,
        "mafGramsPerSec" to mafGramsPerSec, "obdOdometerKm" to obdOdometerKm,
        "alertSeverity" to alertSeverity.name, "alertMessage" to alertMessage,
    )

    private fun DtcLogEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "vehicleId" to vehicleId, "year" to year, "code" to code,
        "modeType" to modeType, "descriptionEn" to descriptionEn, "descriptionTh" to descriptionTh,
        "severity" to severity.name, "detectedAt" to detectedAt, "clearedAt" to clearedAt, "isCleared" to isCleared,
    )

    private fun MaintenanceScheduleEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "vehicleId" to vehicleId, "year" to year, "category" to category.name,
        "itemKey" to itemKey, "title" to title, "titleTh" to titleTh, "intervalKm" to intervalKm,
        "intervalDays" to intervalDays, "lastDoneOdoKm" to roundMoney(lastDoneOdoKm),
        "lastDoneDate" to lastDoneDate, "baselineCost" to roundMoney(baselineCost),
        "frontPsiTarget" to frontPsiTarget, "rearPsiTarget" to rearPsiTarget,
        "isActive" to isActive, "updatedAt" to updatedAt,
    )

    private fun MaintenanceLogEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "vehicleId" to vehicleId, "scheduleId" to scheduleId, "year" to year,
        "category" to category.name, "itemKey" to itemKey, "title" to title, "date" to date,
        "odometerKm" to roundMoney(odometerKm), "partsCost" to roundMoney(partsCost),
        "laborCost" to roundMoney(laborCost), "totalCost" to roundMoney(totalCost),
        "partsPreBought" to partsPreBought, "linkedPartsTxRefId" to linkedPartsTxRefId,
        "linkedLaborTxRefId" to linkedLaborTxRefId, "workshopName" to workshopName, "updatedAt" to updatedAt,
    )

    private fun ParkingLogEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "vehicleId" to vehicleId, "year" to year, "lat" to lat, "lng" to lng,
        "floorZonePillar" to floorZonePillar, "localPhotoPath" to localPhotoPath, "driveUrl" to driveUrl,
        "timerMinutes" to timerMinutes, "parkingFee" to roundMoney(parkingFee),
        "triggerSource" to triggerSource.name, "isActive" to isActive, "savedAt" to savedAt,
    )

    private fun TollsOtherEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "vehicleId" to vehicleId, "year" to year, "category" to category.name,
        "title" to title, "amount" to roundMoney(amount), "date" to date,
        "odometerKm" to odometerKm?.let(::roundMoney), "linkedTxRefId" to linkedTxRefId, "updatedAt" to updatedAt,
    )

    private fun EmergencyDocEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "vehicleId" to vehicleId, "docType" to docType.name, "title" to title,
        "documentNumber" to documentNumber, "provider" to provider, "hotlinePhone" to hotlinePhone,
        "expiryDate" to expiryDate, "isPinnedOffline" to isPinnedOffline, "updatedAt" to updatedAt,
    )

    private fun GeofenceEntity.toMap(): Map<String, Any?> = mapOf(
        "id" to id, "name" to name, "labelType" to labelType.name, "lat" to lat, "lng" to lng,
        "radiusMeters" to radiusMeters, "suppressParkingNotification" to suppressParkingNotification,
        "isActive" to isActive, "updatedAt" to updatedAt,
        "placeCategory" to placeCategory, "placeNote" to placeNote, "osmSubmittedAt" to osmSubmittedAt,
    )

    private fun HubOutboxEntity.toHubOutboxEvent(): HubOutboxEvent = HubOutboxEvent(
        externalRefId = externalRefId,
        sourceApp = sourceApp,
        sourceYear = sourceYear,
        type = type,
        subCategory = subCategory,
        amount = roundMoney(amount),
        date = date,
        title = title,
        note = note,
        suggestedWalletId = suggestedWalletId,
        taxDeductible = taxDeductible,
        taxCategory = taxCategory,
        linkedEntityId = linkedEntityId,
        status = status,
        updatedAt = updatedAt,
    )

    private fun HubOutboxEvent.toMap(): Map<String, Any?> = mapOf(
        "externalRefId" to externalRefId, "sourceApp" to sourceApp, "sourceYear" to sourceYear,
        "type" to type, "subCategory" to subCategory, "amount" to roundMoney(amount),
        "date" to date, "title" to title, "note" to note, "suggestedWalletId" to suggestedWalletId,
        "taxDeductible" to taxDeductible, "taxCategory" to taxCategory,
        "linkedEntityId" to linkedEntityId, "status" to status, "updatedAt" to updatedAt,
    )

    private fun UpcomingObligation.toMap(): Map<String, Any?> = mapOf(
        "obligationId" to obligationId, "sourceApp" to sourceApp, "title" to title,
        "dueDate" to dueDate, "estimatedAmount" to roundMoney(estimatedAmount),
        "confidence" to confidence, "remainingKm" to remainingKm, "remainingDays" to remainingDays,
        "categoryHint" to categoryHint, "updatedAt" to updatedAt,
    )
}
