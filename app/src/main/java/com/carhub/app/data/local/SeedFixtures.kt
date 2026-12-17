package com.carhub.app.data.local

import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.SyncStatus
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.domain.MaintenancePresetCatalog

/**
 * 100% dummy vehicles and fixtures for public repo & offline demo.
 * Never embeds real plates, real Fuelio files, or personal Spreadsheet IDs.
 */
object SeedFixtures {

    const val DEMO_YEAR = 2026
    const val DEMO_VEHICLE_ID = "veh_demo_sedan_01"
    const val DEMO_EV_ID = "veh_demo_ev_02"

    fun isDemoId(id: String): Boolean = id.contains("_demo_", ignoreCase = true)

    fun demoVehicles(year: Int = DEMO_YEAR): List<VehicleEntity> = listOf(
        VehicleEntity(
            id = DEMO_VEHICLE_ID,
            year = year,
            name = "Demo Sedan Hybrid",
            plateNumber = "กข 1234 (Demo)",
            makeModel = "Honda Civic e:HEV 2024",
            fuelMode = VehicleFuelMode.HYBRID,
            initialOdoKm = 24000.0,
            currentOdoKm = 24500.0,
            lastConfirmedOdoKm = 24455.0,
            tankCapacityLiters = 40.0,
            gaugeTotalTicks = 10,
            btStereoName = "CarAudio-Demo",
            btStereoMac = "00:11:22:33:44:55",
            obdConnectionType = ObdConnectionType.MOCK,
            obdAddress = "192.168.0.10:35000",
            isActive = true,
            isPrimary = true,
            updatedAt = "2026-12-01T08:00:00Z",
        ),
        VehicleEntity(
            id = DEMO_EV_ID,
            year = year,
            name = "Demo City EV",
            plateNumber = "คต 5678 (Demo)",
            makeModel = "BYD Dolphin Extended",
            fuelMode = VehicleFuelMode.EV,
            initialOdoKm = 12300.0,
            currentOdoKm = 12300.0,
            lastConfirmedOdoKm = 12300.0,
            tankCapacityLiters = 60.48,
            gaugeTotalTicks = 10,
            btStereoName = "EV-Link-Demo",
            btStereoMac = "AA:BB:CC:DD:EE:FF",
            obdConnectionType = ObdConnectionType.MOCK,
            obdAddress = "",
            isActive = true,
            isPrimary = false,
            updatedAt = "2026-12-01T08:00:00Z",
        ),
    )

    fun demoFuelLogs(year: Int = DEMO_YEAR): List<FuelLogEntity> = listOf(
        FuelLogEntity(
            id = "fuel_demo_01",
            vehicleId = DEMO_VEHICLE_ID,
            year = year,
            date = "$year-11-10",
            odometerKm = 24000.0,
            litersOrKwh = 28.0,
            pricePerUnit = 36.45,
            totalCost = 1020.60,
            isFullTank = true,
            ticksBefore = 3.0,
            ticksAfter = 10.0,
            stationName = "Demo Station Rama 9",
            fuelGrade = "Gasohol 95",
            computedKmPerUnit = 19.64,
            costPerKm = 1.86,
            linkedTxRefId = "car_fuel_2026_fuel_demo_01",
            syncStatus = SyncStatus.SYNCED,
            updatedAt = "$year-11-10T18:30:00Z",
        ),
        FuelLogEntity(
            id = "fuel_demo_02",
            vehicleId = DEMO_VEHICLE_ID,
            year = year,
            date = "$year-11-24",
            odometerKm = 24455.0,
            litersOrKwh = 24.5,
            pricePerUnit = 36.10,
            totalCost = 884.45,
            isFullTank = true,
            ticksBefore = 4.0,
            ticksAfter = 10.0,
            stationName = "Demo Station Bangna",
            fuelGrade = "Gasohol 95",
            computedKmPerUnit = 18.57,
            costPerKm = 1.94,
            linkedTxRefId = "car_fuel_2026_fuel_demo_02",
            syncStatus = SyncStatus.PENDING_SYNC,
            updatedAt = "$year-11-24T17:10:00Z",
        ),
    )

    fun demoTripLogs(year: Int = DEMO_YEAR): List<TripLogEntity> = listOf(
        TripLogEntity(
            id = "trip_demo_01",
            vehicleId = DEMO_VEHICLE_ID,
            year = year,
            startTime = "$year-11-25T08:15:00",
            endTime = "$year-11-25T08:52:00",
            rawGpsKm = 21.4,
            obdDistanceKm = 22.0,
            adjustedOdoKm = 22.0,
            scaleFactor = 1.0,
            checkpointStart = 24455.0,
            checkpointEnd = 24477.0,
            triggerSource = TriggerSource.BT_STEREO,
            isReconciled = false,
            note = "Morning commute (pending ODO checkpoint)",
            updatedAt = "$year-11-25T08:52:00Z",
        ),
        TripLogEntity(
            id = "trip_demo_02",
            vehicleId = DEMO_VEHICLE_ID,
            year = year,
            startTime = "$year-11-26T18:05:00",
            endTime = "$year-11-26T18:49:00",
            rawGpsKm = 22.8,
            obdDistanceKm = 23.0,
            adjustedOdoKm = 23.0,
            scaleFactor = 1.0,
            checkpointStart = 24477.0,
            checkpointEnd = 24500.0,
            triggerSource = TriggerSource.OBD_AUTO,
            isReconciled = false,
            note = "Evening return trip (pending ODO checkpoint)",
            updatedAt = "$year-11-26T18:49:00Z",
        ),
    )

    fun demoSchedules(year: Int = DEMO_YEAR): List<MaintenanceScheduleEntity> {
        val primarySchedules = MaintenancePresetCatalog.buildScheduleEntities(
            vehicleId = DEMO_VEHICLE_ID,
            fuelMode = VehicleFuelMode.HYBRID,
            year = year,
            currentOdoKm = 24000.0,
            seedDate = "$year-11-18",
        ).map { schedule ->
            when (schedule.itemKey) {
                "engine_oil" -> schedule.copy(lastDoneOdoKm = 16000.0, lastDoneDate = "$year-07-01")
                "insurance" -> schedule.copy(lastDoneDate = "$year-01-15")
                "car_wash" -> schedule.copy(lastDoneDate = "$year-11-18")
                "tire_pressure" -> schedule.copy(lastDoneOdoKm = 24000.0, lastDoneDate = "$year-11-25")
                "car_loan" -> schedule.copy(lastDoneDate = "$year-11-25")
                else -> schedule
            }
        }
        val evSchedules = MaintenancePresetCatalog.buildScheduleEntities(
            vehicleId = DEMO_EV_ID,
            fuelMode = VehicleFuelMode.EV,
            year = year,
            currentOdoKm = 12000.0,
            seedDate = "$year-11-20",
        )
        return primarySchedules + evSchedules
    }

    fun demoMaintenanceLogs(year: Int = DEMO_YEAR): List<MaintenanceLogEntity> = listOf(
        MaintenanceLogEntity(
            id = "maint_demo_01",
            vehicleId = DEMO_VEHICLE_ID,
            scheduleId = "${DEMO_VEHICLE_ID}_engine_oil",
            year = year,
            category = MaintenanceCategory.PM_SCHEDULED,
            itemKey = "engine_oil",
            title = "Engine Oil 0W-20 + Filter",
            date = "$year-07-01",
            odometerKm = 16000.0,
            partsCost = 1450.0,
            laborCost = 450.0,
            totalCost = 1900.0,
            partsPreBought = false,
            linkedPartsTxRefId = "car_maint_parts_2026_maint_demo_01",
            linkedLaborTxRefId = "car_maint_labor_2026_maint_demo_01",
            workshopName = "Demo Service Center",
            note = "Routine 16,000 km service",
            updatedAt = "$year-07-01T14:00:00Z",
        ),
    )

    fun demoParkingLogs(year: Int = DEMO_YEAR): List<ParkingLogEntity> = listOf(
        ParkingLogEntity(
            id = "park_demo_01",
            vehicleId = DEMO_VEHICLE_ID,
            year = year,
            lat = 13.7465,
            lng = 100.5347,
            floorZonePillar = "B2 - Zone Green - Pillar D04",
            timerMinutes = 120,
            parkingFee = 0.0,
            triggerSource = TriggerSource.BT_STEREO,
            isActive = true,
            savedAt = "$year-11-26T18:50:00Z",
            updatedAt = "$year-11-26T18:50:00Z",
        ),
    )

    fun demoTollsOther(year: Int = DEMO_YEAR): List<TollsOtherEntity> = listOf(
        TollsOtherEntity(
            id = "toll_demo_01",
            vehicleId = DEMO_VEHICLE_ID,
            year = year,
            category = TollOtherCategory.EASY_PASS,
            title = "Easy Pass Top-up",
            amount = 500.00,
            date = "$year-11-12",
            odometerKm = 24100.0,
            linkedTxRefId = "car_toll_2026_toll_demo_01",
            note = "Expressway balance",
            updatedAt = "$year-11-12T09:00:00Z",
        ),
        TollsOtherEntity(
            id = "toll_demo_02",
            vehicleId = DEMO_VEHICLE_ID,
            year = year,
            category = TollOtherCategory.CAR_WASH,
            title = "Express Foam Wash",
            amount = 280.00,
            date = "$year-11-18",
            odometerKm = 24310.0,
            linkedTxRefId = "car_wash_2026_toll_demo_02",
            note = "Interior vacuum + exterior wax",
            updatedAt = "$year-11-18T16:15:00Z",
        ),
    )

    fun demoEmergencyDocs(): List<EmergencyDocEntity> = listOf(
        EmergencyDocEntity(
            id = "doc_demo_ins",
            vehicleId = DEMO_VEHICLE_ID,
            docType = EmergencyDocType.INSURANCE_CLASS1,
            title = "Class 1 Motor Insurance (Demo)",
            documentNumber = "POL-DEMO-2026-0001",
            provider = "Demo Insurance Co.",
            hotlinePhone = "1555",
            expiryDate = "2027-01-15",
            note = "24/7 Claims & Tow Truck included",
            isPinnedOffline = true,
            updatedAt = "2026-01-15T10:00:00Z",
        ),
        EmergencyDocEntity(
            id = "doc_demo_prb",
            vehicleId = DEMO_VEHICLE_ID,
            docType = EmergencyDocType.PRB,
            title = "Compulsory PRB Policy (Demo)",
            documentNumber = "PRB-DEMO-2026-0099",
            provider = "Demo General Insurance",
            hotlinePhone = "1791",
            expiryDate = "2027-01-15",
            note = "Keep digital copy ready for roadside check",
            isPinnedOffline = true,
            updatedAt = "2026-01-15T10:00:00Z",
        ),
        EmergencyDocEntity(
            id = "doc_demo_license",
            vehicleId = DEMO_VEHICLE_ID,
            docType = EmergencyDocType.DRIVERS_LICENSE,
            title = "Thai 5-Year Driver's License (Demo)",
            documentNumber = "DL-DEMO-88001122",
            provider = "Department of Land Transport",
            hotlinePhone = "1584",
            expiryDate = "2029-05-20",
            note = "Personal car license",
            isPinnedOffline = true,
            updatedAt = "2026-01-15T10:00:00Z",
        ),
        EmergencyDocEntity(
            id = "doc_demo_roadside",
            vehicleId = DEMO_VEHICLE_ID,
            docType = EmergencyDocType.ROADSIDE_HOTLINE,
            title = "Highway Patrol & Roadside Assist",
            documentNumber = "HOTLINE-1193",
            provider = "Highway Rescue / Manufacturer Assist",
            hotlinePhone = "1193",
            expiryDate = "2099-12-31",
            note = "1-tap emergency dial",
            isPinnedOffline = true,
            updatedAt = "2026-01-15T10:00:00Z",
        ),
    )

    fun demoGeofences(): List<GeofenceEntity> = listOf(
        GeofenceEntity(
            id = "geo_demo_home",
            name = "Home (Demo)",
            labelType = GeofenceLabelType.HOME,
            lat = 13.7563,
            lng = 100.5018,
            radiusMeters = 150.0,
            suppressParkingNotification = true,
            isActive = true,
            updatedAt = "2026-01-01T00:00:00Z",
        ),
        GeofenceEntity(
            id = "geo_demo_work",
            name = "Office (Demo)",
            labelType = GeofenceLabelType.WORK,
            lat = 13.7295,
            lng = 100.5310,
            radiusMeters = 200.0,
            suppressParkingNotification = true,
            isActive = true,
            updatedAt = "2026-01-01T00:00:00Z",
        ),
    )

    fun demoObdTelemetry(year: Int = DEMO_YEAR): List<ObdTelemetryEntity> = listOf(
        ObdTelemetryEntity(
            id = "obd_demo_01",
            vehicleId = DEMO_VEHICLE_ID,
            year = year,
            timestamp = "$year-11-26T18:45:00Z",
            pidMask = "0100:BE3FA813|0120:80000001|0140:44000000|01A0:04000000",
            rpm = 1450.0,
            speedKmh = 62.0,
            coolantTempC = 89.0,
            batteryVoltage = 14.1,
            fuelLevelPercent = 65.0,
            fuelTicks = 6.5,
            engineLoadPercent = 34.5,
            shortTermFuelTrim = 1.56,
            longTermFuelTrim = -0.78,
            mafGramsPerSec = 11.4,
            obdOdometerKm = 24500.0,
            alertMessage = null,
            alertSeverity = ObdAlertSeverity.INFO,
        ),
    )

    suspend fun seedIfEmpty(dao: CarHubDao) {
        if (dao.getAvailableYears().isNotEmpty()) return
        dao.upsertVehicles(demoVehicles(DEMO_YEAR))
        dao.upsertFuelLogs(demoFuelLogs(DEMO_YEAR))
        dao.upsertTrips(demoTripLogs(DEMO_YEAR))
        dao.upsertMaintenanceLogs(demoMaintenanceLogs(DEMO_YEAR))
        demoParkingLogs(DEMO_YEAR).forEach { dao.upsertParkingLog(it) }
        dao.upsertTollsOther(demoTollsOther(DEMO_YEAR))
        dao.upsertEmergencyDocs(demoEmergencyDocs())
        dao.upsertGeofences(demoGeofences())
        demoObdTelemetry(DEMO_YEAR).forEach { dao.insertObdTelemetry(it) }
    }
}
