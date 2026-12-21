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
    version = 6,
    exportSchema = false,
)
@TypeConverters(CarHubConverters::class)
abstract class CarHubDatabase : RoomDatabase() {
    abstract fun carHubDao(): CarHubDao

    fun flushWalCheckpoint() {
        runCatching {
            openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
        }
    }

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

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vehicles ADD COLUMN initialOdoKm REAL NOT NULL DEFAULT 0.0")
                db.execSQL(
                    """
                    UPDATE vehicles
                    SET initialOdoKm = COALESCE(
                        (SELECT MIN(checkpointEnd) FROM trip_logs
                         WHERE trip_logs.vehicleId = vehicles.id
                           AND checkpointStart <= 0.0
                           AND isUnloggedBucket = 1
                           AND adjustedOdoKm > 2500.0
                           AND checkpointEnd > 0.0),
                        0.0
                    )
                    WHERE initialOdoKm <= 0.0
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    DELETE FROM trip_logs
                    WHERE isUnloggedBucket = 1
                      AND checkpointStart <= 0.0
                      AND adjustedOdoKm > 2500.0
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE vehicles
                    SET initialOdoKm = COALESCE(
                        (SELECT MAX(0.0, checkpointEnd - (CASE WHEN obdDistanceKm > 0.0 THEN obdDistanceKm ELSE rawGpsKm END))
                         FROM trip_logs
                         WHERE trip_logs.vehicleId = vehicles.id
                           AND isUnloggedBucket = 0
                           AND checkpointStart <= 0.0
                           AND adjustedOdoKm > 2500.0
                           AND (rawGpsKm > 0.0 OR obdDistanceKm > 0.0)
                         ORDER BY startTime ASC
                         LIMIT 1),
                        initialOdoKm
                    )
                    WHERE initialOdoKm <= 0.0
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE trip_logs
                    SET adjustedOdoKm = CASE WHEN obdDistanceKm > 0.0 THEN obdDistanceKm ELSE rawGpsKm END,
                        scaleFactor = 1.0,
                        checkpointStart = MAX(0.0, checkpointEnd - (CASE WHEN obdDistanceKm > 0.0 THEN obdDistanceKm ELSE rawGpsKm END))
                    WHERE isUnloggedBucket = 0
                      AND checkpointStart <= 0.0
                      AND adjustedOdoKm > 2500.0
                      AND (rawGpsKm > 0.0 OR obdDistanceKm > 0.0)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE vehicles
                    SET initialOdoKm = COALESCE(
                        (SELECT MIN(odometerKm) FROM fuel_logs WHERE fuel_logs.vehicleId = vehicles.id AND odometerKm > 0.0),
                        (SELECT MIN(checkpointStart) FROM trip_logs WHERE trip_logs.vehicleId = vehicles.id AND checkpointStart > 0.0),
                        (SELECT MIN(odometerKm) FROM maintenance_logs WHERE maintenance_logs.vehicleId = vehicles.id AND odometerKm > 0.0),
                        CASE WHEN lastConfirmedOdoKm > 0.0 THEN lastConfirmedOdoKm WHEN currentOdoKm > 0.0 THEN currentOdoKm ELSE 0.0 END
                    )
                    WHERE initialOdoKm <= 0.0
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE geofences ADD COLUMN placeCategory TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE geofences ADD COLUMN placeNote TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE geofences ADD COLUMN osmSubmittedAt TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vehicles ADD COLUMN gaugeAllowHalfTicks INTEGER NOT NULL DEFAULT 1")
            }
        }

        fun getInstance(context: Context): CarHubDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CarHubDatabase::class.java,
                    "carhub_database.db",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
