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
    @TypeConverter fun toMaintenanceCategory(v: String): MaintenanceCategory = MaintenanceCategory.valueOf(v)

    @TypeConverter fun fromTriggerSource(v: TriggerSource): String = v.name
    @TypeConverter fun toTriggerSource(v: String): TriggerSource =
        runCatching { TriggerSource.valueOf(v) }.getOrDefault(TriggerSource.MANUAL)

    @TypeConverter fun fromSyncStatus(v: SyncStatus): String = v.name
    @TypeConverter fun toSyncStatus(v: String): SyncStatus = SyncStatus.valueOf(v)

    @TypeConverter fun fromTollCategory(v: TollOtherCategory): String = v.name
    @TypeConverter fun toTollCategory(v: String): TollOtherCategory = TollOtherCategory.valueOf(v)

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
    version = 2,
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

        fun getInstance(context: Context): CarHubDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CarHubDatabase::class.java,
                    "carhub_database.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
