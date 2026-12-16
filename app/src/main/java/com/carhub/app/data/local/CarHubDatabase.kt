package com.carhub.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.SyncStatus
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode

class CarHubConverters {
    @TypeConverter fun fromFuelMode(v: VehicleFuelMode): String = v.name
    @TypeConverter fun toFuelMode(v: String): VehicleFuelMode = VehicleFuelMode.valueOf(v)

    @TypeConverter fun fromMaintenanceCategory(v: MaintenanceCategory): String = v.name
    @TypeConverter fun toMaintenanceCategory(v: String): MaintenanceCategory = when (v.trim().uppercase()) {
        "PM_SCHEDULED", "FLUID" -> MaintenanceCategory.PM_SCHEDULED
        "PARTS_REPAIR", "CONSUMABLE" -> MaintenanceCategory.PARTS_REPAIR
        "CARE_CLEANING", "CARE", "CAR_WASH", "TIRE_PSI" -> MaintenanceCategory.CARE_CLEANING
        "TAX_INSURANCE", "RENEWAL" -> MaintenanceCategory.TAX_INSURANCE
        else -> MaintenanceCategory.PM_SCHEDULED
    }

    @TypeConverter fun fromTriggerSource(v: TriggerSource): String = v.name
    @TypeConverter fun toTriggerSource(v: String): TriggerSource =
        runCatching { TriggerSource.valueOf(v) }.getOrDefault(TriggerSource.MANUAL)

    @TypeConverter fun fromSyncStatus(v: SyncStatus): String = v.name
    @TypeConverter fun toSyncStatus(v: String): SyncStatus = SyncStatus.valueOf(v)

    @TypeConverter fun fromTollCategory(v: TollOtherCategory): String = v.name
    @TypeConverter fun toTollCategory(v: String): TollOtherCategory =
        runCatching { TollOtherCategory.valueOf(v) }.getOrDefault(TollOtherCategory.OTHER)

    @TypeConverter fun fromDocType(v: EmergencyDocType): String = v.name
    @TypeConverter fun toDocType(v: String): EmergencyDocType = EmergencyDocType.valueOf(v)

    @TypeConverter fun fromGeofenceType(v: GeofenceLabelType): String = v.name
    @TypeConverter fun toGeofenceType(v: String): GeofenceLabelType = GeofenceLabelType.valueOf(v)

    @TypeConverter fun fromObdConnType(v: ObdConnectionType): String = v.name
    @TypeConverter fun toObdConnType(v: String): ObdConnectionType = ObdConnectionType.valueOf(v)

    @TypeConverter fun fromObdSeverity(v: ObdAlertSeverity): String = v.name
    @TypeConverter fun toObdSeverity(v: String): ObdAlertSeverity = ObdAlertSeverity.valueOf(v)
}

@Database(
    entities = [
        VehicleEntity::class,
        FuelLogEntity::class,
        TripLogEntity::class,
        ObdTelemetryEntity::class,
        DtcLogEntity::class,
        MaintenanceScheduleEntity::class,
        MaintenanceLogEntity::class,
        ParkingLogEntity::class,
        TollsOtherEntity::class,
        EmergencyDocEntity::class,
        GeofenceEntity::class,
        HubOutboxEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
@TypeConverters(CarHubConverters::class)
abstract class CarHubDatabase : RoomDatabase() {
    abstract fun carHubDao(): CarHubDao

    companion object {
        @Volatile
        private var INSTANCE: CarHubDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vehicles ADD COLUMN odoScaleRatio REAL NOT NULL DEFAULT 1.0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "CREATE INDEX IF NOT EXISTS idx_vehicles_year ON vehicles(year)",
                    "CREATE INDEX IF NOT EXISTS idx_fuel_logs_veh_year ON fuel_logs(vehicleId, year)",
                    "CREATE INDEX IF NOT EXISTS idx_fuel_logs_year ON fuel_logs(year)",
                    "CREATE INDEX IF NOT EXISTS idx_trip_logs_veh_year ON trip_logs(vehicleId, year)",
                    "CREATE INDEX IF NOT EXISTS idx_trip_logs_year ON trip_logs(year)",
                    "CREATE INDEX IF NOT EXISTS idx_obd_veh_year ON obd_telemetry(vehicleId, year)",
                    "CREATE INDEX IF NOT EXISTS idx_obd_year ON obd_telemetry(year)",
                    "CREATE INDEX IF NOT EXISTS idx_dtc_veh_year ON dtc_logs(vehicleId, year)",
                    "CREATE INDEX IF NOT EXISTS idx_dtc_year ON dtc_logs(year)",
                    "CREATE INDEX IF NOT EXISTS idx_sched_veh_year ON maintenance_schedules(vehicleId, year)",
                    "CREATE INDEX IF NOT EXISTS idx_sched_year ON maintenance_schedules(year)",
                    "CREATE INDEX IF NOT EXISTS idx_mlog_veh_year ON maintenance_logs(vehicleId, year)",
                    "CREATE INDEX IF NOT EXISTS idx_mlog_year ON maintenance_logs(year)",
                    "CREATE INDEX IF NOT EXISTS idx_park_veh_year ON parking_logs(vehicleId, year)",
                    "CREATE INDEX IF NOT EXISTS idx_park_year ON parking_logs(year)",
                    "CREATE INDEX IF NOT EXISTS idx_tolls_veh_year ON tolls_other(vehicleId, year)",
                    "CREATE INDEX IF NOT EXISTS idx_tolls_year ON tolls_other(year)",
                    "CREATE INDEX IF NOT EXISTS idx_emg_veh ON emergency_docs(vehicleId)",
                    "CREATE INDEX IF NOT EXISTS idx_outbox_year ON analytics_hub_outbox(sourceYear)",
                ).forEach { db.execSQL(it) }
            }
        }

        fun getInstance(context: Context): CarHubDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CarHubDatabase::class.java,
                    "carhub_database.db",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
