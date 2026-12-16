package com.carhub.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface CarHubDao {

    // Vehicles
    @Query("SELECT * FROM vehicles WHERE year = :year ORDER BY isPrimary DESC, name ASC")
    fun observeVehiclesByYear(year: Int): Flow<List<VehicleEntity>>

    @Query("SELECT * FROM vehicles WHERE year = :year ORDER BY isPrimary DESC, name ASC")
    suspend fun getVehiclesByYear(year: Int): List<VehicleEntity>

    @Query("SELECT DISTINCT year FROM vehicles ORDER BY year DESC")
    fun observeAvailableYears(): Flow<List<Int>>

    @Query("SELECT DISTINCT year FROM vehicles ORDER BY year DESC")
    suspend fun getAvailableYears(): List<Int>

    @Query("SELECT * FROM vehicles WHERE id = :id LIMIT 1")
    suspend fun getVehicleById(id: String): VehicleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVehicle(vehicle: VehicleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVehicles(vehicles: List<VehicleEntity>)

    // Fuel Logs
    @Query("SELECT * FROM fuel_logs WHERE year = :year ORDER BY date DESC, odometerKm DESC")
    fun observeFuelLogsByYear(year: Int): Flow<List<FuelLogEntity>>

    @Query("SELECT * FROM fuel_logs WHERE year = :year AND vehicleId = :vehicleId ORDER BY odometerKm ASC, date ASC")
    suspend fun getFuelLogsForVehicle(year: Int, vehicleId: String): List<FuelLogEntity>

    @Query("SELECT * FROM fuel_logs WHERE year = :year ORDER BY date DESC, odometerKm DESC")
    suspend fun getFuelLogsByYear(year: Int): List<FuelLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFuelLog(log: FuelLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFuelLogs(logs: List<FuelLogEntity>)

    // Trip Logs
    @Query("SELECT * FROM trip_logs WHERE year = :year ORDER BY startTime DESC")
    fun observeTripsByYear(year: Int): Flow<List<TripLogEntity>>

    @Query("SELECT * FROM trip_logs WHERE year = :year AND vehicleId = :vehicleId AND isReconciled = 0 ORDER BY startTime ASC")
    suspend fun getPendingTrips(year: Int, vehicleId: String): List<TripLogEntity>

    @Query("SELECT * FROM trip_logs WHERE year = :year ORDER BY startTime DESC")
    suspend fun getTripsByYear(year: Int): List<TripLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrip(trip: TripLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrips(trips: List<TripLogEntity>)

    // OBD Telemetry
    @Query("SELECT * FROM obd_telemetry WHERE year = :year ORDER BY timestamp DESC LIMIT 100")
    fun observeObdTelemetryByYear(year: Int): Flow<List<ObdTelemetryEntity>>

    @Query("SELECT * FROM obd_telemetry WHERE year = :year ORDER BY timestamp DESC")
    suspend fun getObdTelemetryByYear(year: Int): List<ObdTelemetryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertObdTelemetry(entry: ObdTelemetryEntity)

    // DTC Logs
    @Query("SELECT * FROM dtc_logs WHERE year = :year ORDER BY isCleared ASC, detectedAt DESC")
    fun observeDtcLogsByYear(year: Int): Flow<List<DtcLogEntity>>

    @Query("SELECT * FROM dtc_logs WHERE year = :year ORDER BY detectedAt DESC")
    suspend fun getDtcLogsByYear(year: Int): List<DtcLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDtcLog(log: DtcLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDtcLogs(logs: List<DtcLogEntity>)

    @Query("UPDATE dtc_logs SET isCleared = 1, clearedAt = :clearedAt WHERE vehicleId = :vehicleId AND isCleared = 0")
    suspend fun markVehicleDtcsCleared(vehicleId: String, clearedAt: String)

    // Maintenance Schedules
    @Query("SELECT * FROM maintenance_schedules WHERE year = :year ORDER BY category ASC, title ASC")
    fun observeSchedulesByYear(year: Int): Flow<List<MaintenanceScheduleEntity>>

    @Query("SELECT * FROM maintenance_schedules WHERE year = :year ORDER BY category ASC, title ASC")
    suspend fun getSchedulesByYear(year: Int): List<MaintenanceScheduleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSchedule(schedule: MaintenanceScheduleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSchedules(schedules: List<MaintenanceScheduleEntity>)

    // Maintenance Logs
    @Query("SELECT * FROM maintenance_logs WHERE year = :year ORDER BY date DESC, odometerKm DESC")
    fun observeMaintenanceLogsByYear(year: Int): Flow<List<MaintenanceLogEntity>>

    @Query("SELECT * FROM maintenance_logs WHERE year = :year ORDER BY date DESC, odometerKm DESC")
    suspend fun getMaintenanceLogsByYear(year: Int): List<MaintenanceLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMaintenanceLog(log: MaintenanceLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMaintenanceLogs(logs: List<MaintenanceLogEntity>)

    // Parking Logs
    @Query("SELECT * FROM parking_logs WHERE year = :year ORDER BY isActive DESC, savedAt DESC")
    fun observeParkingLogsByYear(year: Int): Flow<List<ParkingLogEntity>>

    @Query("SELECT * FROM parking_logs WHERE year = :year ORDER BY savedAt DESC")
    suspend fun getParkingLogsByYear(year: Int): List<ParkingLogEntity>

    @Query("SELECT * FROM parking_logs WHERE isActive = 1 ORDER BY savedAt DESC LIMIT 1")
    suspend fun getActiveParkingSpot(): ParkingLogEntity?

    @Query("UPDATE parking_logs SET isActive = 0 WHERE isActive = 1")
    suspend fun deactivateAllParkingSpots()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertParkingLog(log: ParkingLogEntity)

    // Tolls & Other
    @Query("SELECT * FROM tolls_other WHERE year = :year ORDER BY date DESC")
    fun observeTollsOtherByYear(year: Int): Flow<List<TollsOtherEntity>>

    @Query("SELECT * FROM tolls_other WHERE year = :year ORDER BY date DESC")
    suspend fun getTollsOtherByYear(year: Int): List<TollsOtherEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTollOther(item: TollsOtherEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTollsOther(items: List<TollsOtherEntity>)

    // Emergency Docs
    @Query("SELECT * FROM emergency_docs ORDER BY isPinnedOffline DESC, expiryDate ASC")
    fun observeEmergencyDocs(): Flow<List<EmergencyDocEntity>>

    @Query("SELECT * FROM emergency_docs ORDER BY isPinnedOffline DESC, expiryDate ASC")
    suspend fun getEmergencyDocs(): List<EmergencyDocEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEmergencyDoc(doc: EmergencyDocEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEmergencyDocs(docs: List<EmergencyDocEntity>)

    // Geofences
    @Query("SELECT * FROM geofences ORDER BY labelType ASC, name ASC")
    fun observeGeofences(): Flow<List<GeofenceEntity>>

    @Query("SELECT * FROM geofences WHERE isActive = 1")
    suspend fun getActiveGeofences(): List<GeofenceEntity>

    @Query("SELECT * FROM geofences")
    suspend fun getAllGeofences(): List<GeofenceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGeofence(geofence: GeofenceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGeofences(geofences: List<GeofenceEntity>)

    // Hub Outbox
    @Query("SELECT * FROM analytics_hub_outbox WHERE sourceYear = :year ORDER BY date DESC, updatedAt DESC")
    fun observeHubOutboxByYear(year: Int): Flow<List<HubOutboxEntity>>

    @Query("SELECT * FROM analytics_hub_outbox WHERE sourceYear = :year ORDER BY date DESC, updatedAt DESC")
    suspend fun getHubOutboxByYear(year: Int): List<HubOutboxEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHubOutbox(event: HubOutboxEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHubOutboxBatch(events: List<HubOutboxEntity>)

    // Delete & Demo Cleanup
    @Query("DELETE FROM vehicles WHERE id = :vehicleId")
    suspend fun deleteVehicleById(vehicleId: String)

    @Query("DELETE FROM fuel_logs WHERE vehicleId = :vehicleId")
    suspend fun deleteFuelLogsByVehicle(vehicleId: String)

    @Query("DELETE FROM trip_logs WHERE vehicleId = :vehicleId")
    suspend fun deleteTripsByVehicle(vehicleId: String)

    @Query("DELETE FROM trip_logs WHERE id = :tripId")
    suspend fun deleteTripById(tripId: String)

    @Query("DELETE FROM parking_logs WHERE id = :parkingId")
    suspend fun deleteParkingById(parkingId: String)

    @Query("DELETE FROM obd_telemetry WHERE vehicleId = :vehicleId")
    suspend fun deleteObdByVehicle(vehicleId: String)

    @Query("DELETE FROM dtc_logs WHERE vehicleId = :vehicleId")
    suspend fun deleteDtcsByVehicle(vehicleId: String)

    @Query("DELETE FROM maintenance_schedules WHERE vehicleId = :vehicleId")
    suspend fun deleteSchedulesByVehicle(vehicleId: String)

    @Query("DELETE FROM maintenance_logs WHERE vehicleId = :vehicleId")
    suspend fun deleteMaintenanceLogsByVehicle(vehicleId: String)

    @Query("DELETE FROM parking_logs WHERE vehicleId = :vehicleId")
    suspend fun deleteParkingLogsByVehicle(vehicleId: String)

    @Query("DELETE FROM tolls_other WHERE vehicleId = :vehicleId")
    suspend fun deleteTollsByVehicle(vehicleId: String)

    @Query("DELETE FROM emergency_docs WHERE vehicleId = :vehicleId")
    suspend fun deleteEmergencyDocsByVehicle(vehicleId: String)

    @Query(
        "DELETE FROM analytics_hub_outbox WHERE " +
            "linkedEntityId IN (SELECT id FROM fuel_logs WHERE vehicleId = :vehicleId) OR " +
            "linkedEntityId IN (SELECT id FROM maintenance_logs WHERE vehicleId = :vehicleId) OR " +
            "linkedEntityId IN (SELECT id FROM tolls_other WHERE vehicleId = :vehicleId)"
    )
    suspend fun deleteOutboxByVehicle(vehicleId: String)

    @Transaction
    suspend fun deleteVehicleCascade(vehicleId: String) {
        deleteOutboxByVehicle(vehicleId)
        deleteFuelLogsByVehicle(vehicleId)
        deleteTripsByVehicle(vehicleId)
        deleteObdByVehicle(vehicleId)
        deleteDtcsByVehicle(vehicleId)
        deleteSchedulesByVehicle(vehicleId)
        deleteMaintenanceLogsByVehicle(vehicleId)
        deleteParkingLogsByVehicle(vehicleId)
        deleteTollsByVehicle(vehicleId)
        deleteEmergencyDocsByVehicle(vehicleId)
        deleteVehicleById(vehicleId)
    }

    @Query("DELETE FROM geofences WHERE id = :geofenceId")
    suspend fun deleteGeofenceById(geofenceId: String)

    @Query("DELETE FROM emergency_docs WHERE id = :docId")
    suspend fun deleteEmergencyDocById(docId: String)

    @Query("SELECT id FROM maintenance_schedules")
    suspend fun getAllScheduleIds(): List<String>

    @Query("DELETE FROM maintenance_schedules WHERE id = :scheduleId")
    suspend fun deleteScheduleById(scheduleId: String)

    @Query("DELETE FROM maintenance_schedules")
    suspend fun deleteAllMaintenanceSchedules()

    @Query("DELETE FROM maintenance_logs WHERE id = :logId")
    suspend fun deleteMaintenanceLogById(logId: String)

    @Query("DELETE FROM analytics_hub_outbox WHERE linkedEntityId = :entityId")
    suspend fun deleteOutboxByEntityId(entityId: String)

    @Query("DELETE FROM maintenance_schedules WHERE vehicleId = :vehicleId")
    suspend fun deleteAllSchedulesForVehicle(vehicleId: String)

    @Query("DELETE FROM geofences WHERE id LIKE '%_demo_%'")
    suspend fun deleteDemoGeofences()

    @Query("DELETE FROM emergency_docs WHERE id LIKE '%_demo_%'")
    suspend fun deleteDemoEmergencyDocs()

    @Query("DELETE FROM analytics_hub_outbox WHERE externalRefId LIKE '%_demo_%' OR linkedEntityId LIKE '%_demo_%'")
    suspend fun deleteDemoOutbox()

    @Query("SELECT id FROM vehicles WHERE id LIKE '%_demo_%'")
    suspend fun getDemoVehicleIds(): List<String>

    @Transaction
    suspend fun clearAllDemoData() {
        getDemoVehicleIds().forEach { deleteVehicleCascade(it) }
        deleteDemoGeofences()
        deleteDemoEmergencyDocs()
        deleteDemoOutbox()
    }
}
