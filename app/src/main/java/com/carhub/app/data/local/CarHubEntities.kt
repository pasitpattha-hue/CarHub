package com.carhub.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.SyncStatus
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode

@Entity(
    tableName = "vehicles",
    indices = [Index(value = ["year"], name = "idx_vehicles_year")],
)
data class VehicleEntity(
    @PrimaryKey val id: String,
    val year: Int,
    val name: String,
    val plateNumber: String,
    val makeModel: String,
    val fuelMode: VehicleFuelMode,
    val initialOdoKm: Double = 0.0,
    val currentOdoKm: Double,
    val lastConfirmedOdoKm: Double,
    val tankCapacityLiters: Double,
    val gaugeTotalTicks: Int = 10,
    val gaugeAllowHalfTicks: Boolean = true,
    val odoScaleRatio: Double = 1.0,
    val btStereoName: String = "",
    val btStereoMac: String = "",
    val obdConnectionType: ObdConnectionType = ObdConnectionType.MOCK,
    val obdAddress: String = "",
    val isActive: Boolean = true,
    val isPrimary: Boolean = false,
    val updatedAt: String,
) {
    fun resolvedInitialOdoKm(earliestPositiveLogOdoKm: Double? = null): Double {
        if (initialOdoKm > 0.0) return initialOdoKm
        if (earliestPositiveLogOdoKm != null && earliestPositiveLogOdoKm > 0.0) return earliestPositiveLogOdoKm
        if (lastConfirmedOdoKm > 0.0) return lastConfirmedOdoKm
        return currentOdoKm.coerceAtLeast(0.0)
    }
}

@Entity(
    tableName = "fuel_logs",
    indices = [
        Index(value = ["vehicleId", "year"], name = "idx_fuel_logs_veh_year"),
        Index(value = ["year"], name = "idx_fuel_logs_year"),
    ],
)
data class FuelLogEntity(
    @PrimaryKey val id: String,
    val vehicleId: String,
    val year: Int,
    val date: String,
    val odometerKm: Double,
    val litersOrKwh: Double,
    val pricePerUnit: Double,
    val totalCost: Double,
    val isFullTank: Boolean,
    val ticksBefore: Double?, // 0.5 step granularity
    val ticksAfter: Double?,  // 0.5 step granularity
    val stationName: String = "",
    val fuelGrade: String = "Gasohol 95",
    val computedKmPerUnit: Double? = null,
    val costPerKm: Double? = null,
    val sanityWarning: String? = null,
    val note: String = "",
    val linkedTxRefId: String = "",
    val syncStatus: SyncStatus = SyncStatus.PENDING_SYNC,
    val updatedAt: String,
)

@Entity(
    tableName = "trip_logs",
    indices = [
        Index(value = ["vehicleId", "year"], name = "idx_trip_logs_veh_year"),
        Index(value = ["year"], name = "idx_trip_logs_year"),
    ],
)
data class TripLogEntity(
    @PrimaryKey val id: String,
    val vehicleId: String,
    val year: Int,
    val startTime: String,
    val endTime: String,
    val rawGpsKm: Double,
    val obdDistanceKm: Double,
    val adjustedOdoKm: Double,
    val scaleFactor: Double = 1.0,
    val checkpointStart: Double,
    val checkpointEnd: Double,
    val triggerSource: TriggerSource,
    val isReconciled: Boolean = false,
    val isUnloggedBucket: Boolean = false,
    val note: String = "",
    val updatedAt: String,
)

@Entity(
    tableName = "obd_telemetry",
    indices = [
        Index(value = ["vehicleId", "year"], name = "idx_obd_veh_year"),
        Index(value = ["year"], name = "idx_obd_year"),
    ],
)
data class ObdTelemetryEntity(
    @PrimaryKey val id: String,
    val vehicleId: String,
    val year: Int,
    val timestamp: String,
    val pidMask: String,
    val rpm: Double,
    val speedKmh: Double,
    val coolantTempC: Double,
    val batteryVoltage: Double,
    val fuelLevelPercent: Double?,
    val fuelTicks: Double?,
    val engineLoadPercent: Double,
    val shortTermFuelTrim: Double,
    val longTermFuelTrim: Double,
    val mafGramsPerSec: Double,
    val obdOdometerKm: Double?,
    val alertMessage: String? = null,
    val alertSeverity: ObdAlertSeverity = ObdAlertSeverity.INFO,
)

@Entity(
    tableName = "dtc_logs",
    indices = [
        Index(value = ["vehicleId", "year"], name = "idx_dtc_veh_year"),
        Index(value = ["year"], name = "idx_dtc_year"),
    ],
)
data class DtcLogEntity(
    @PrimaryKey val id: String,
    val vehicleId: String,
    val year: Int,
    val code: String,
    val modeType: String, // "03_CONFIRMED" | "07_PENDING"
    val descriptionEn: String,
    val descriptionTh: String,
    val severity: ObdAlertSeverity,
    val detectedAt: String,
    val clearedAt: String? = null,
    val isCleared: Boolean = false,
)

@Entity(
    tableName = "maintenance_schedules",
    indices = [
        Index(value = ["vehicleId", "year"], name = "idx_sched_veh_year"),
        Index(value = ["year"], name = "idx_sched_year"),
    ],
)
data class MaintenanceScheduleEntity(
    @PrimaryKey val id: String,
    val vehicleId: String,
    val year: Int,
    val category: MaintenanceCategory,
    val itemKey: String,
    val title: String,
    val titleTh: String,
    val intervalKm: Double?,
    val intervalDays: Int?,
    val lastDoneOdoKm: Double,
    val lastDoneDate: String,
    val baselineCost: Double,
    val frontPsiTarget: Double? = null,
    val rearPsiTarget: Double? = null,
    val isActive: Boolean = true,
    val notes: String = "",
    val updatedAt: String,
)

@Entity(
    tableName = "maintenance_logs",
    indices = [
        Index(value = ["vehicleId", "year"], name = "idx_mlog_veh_year"),
        Index(value = ["year"], name = "idx_mlog_year"),
    ],
)
data class MaintenanceLogEntity(
    @PrimaryKey val id: String,
    val vehicleId: String,
    val scheduleId: String?,
    val year: Int,
    val category: MaintenanceCategory,
    val itemKey: String,
    val title: String,
    val date: String,
    val odometerKm: Double,
    val partsCost: Double,
    val laborCost: Double,
    val totalCost: Double,
    val partsPreBought: Boolean = false,
    val linkedPartsTxRefId: String = "",
    val linkedLaborTxRefId: String = "",
    val workshopName: String = "",
    val note: String = "",
    val updatedAt: String,
)

@Entity(
    tableName = "parking_logs",
    indices = [
        Index(value = ["vehicleId", "year"], name = "idx_park_veh_year"),
        Index(value = ["year"], name = "idx_park_year"),
    ],
)
data class ParkingLogEntity(
    @PrimaryKey val id: String,
    val vehicleId: String,
    val year: Int,
    val lat: Double,
    val lng: Double,
    val floorZonePillar: String = "",
    val localPhotoPath: String = "",
    val driveUrl: String = "",
    val timerMinutes: Int = 0,
    val timerExpiresAtMs: Long? = null,
    val parkingFee: Double = 0.0,
    val triggerSource: TriggerSource = TriggerSource.BT_STEREO,
    val suppressedByGeofence: Boolean = false,
    val isActive: Boolean = true,
    val savedAt: String,
    val updatedAt: String,
)

@Entity(
    tableName = "tolls_other",
    indices = [
        Index(value = ["vehicleId", "year"], name = "idx_tolls_veh_year"),
        Index(value = ["year"], name = "idx_tolls_year"),
    ],
)
data class TollsOtherEntity(
    @PrimaryKey val id: String,
    val vehicleId: String,
    val year: Int,
    val category: TollOtherCategory,
    val title: String,
    val amount: Double,
    val date: String,
    val odometerKm: Double? = null,
    val linkedTxRefId: String = "",
    val note: String = "",
    val updatedAt: String,
)

@Entity(
    tableName = "emergency_docs",
    indices = [Index(value = ["vehicleId"], name = "idx_emg_veh")],
)
data class EmergencyDocEntity(
    @PrimaryKey val id: String,
    val vehicleId: String,
    val docType: EmergencyDocType,
    val title: String,
    val documentNumber: String,
    val provider: String,
    val hotlinePhone: String,
    val expiryDate: String,
    val localAttachmentPath: String = "",
    val note: String = "",
    val isPinnedOffline: Boolean = true,
    val updatedAt: String,
)

@Entity(tableName = "geofences")
data class GeofenceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val labelType: GeofenceLabelType,
    val lat: Double,
    val lng: Double,
    val radiusMeters: Double = 150.0,
    val suppressParkingNotification: Boolean = true,
    val isActive: Boolean = true,
    val updatedAt: String,
    /** FREQUENT places only: key of [com.carhub.app.domain.FrequentPlacesEngine.PLACE_CATEGORIES]. */
    val placeCategory: String = "",
    val placeNote: String = "",
    /** ISO time the user opened the OSM editor to contribute this place (blank = not yet). */
    val osmSubmittedAt: String = "",
)

@Entity(
    tableName = "analytics_hub_outbox",
    indices = [Index(value = ["sourceYear"], name = "idx_outbox_year")],
)
data class HubOutboxEntity(
    @PrimaryKey val externalRefId: String,
    val sourceApp: String = "car_hub",
    val sourceYear: Int,
    val type: String = "expense",
    val subCategory: String,
    val amount: Double,
    val date: String,
    val title: String,
    val note: String,
    val suggestedWalletId: String = "",
    val taxDeductible: Boolean = false,
    val taxCategory: String = "",
    val linkedEntityId: String = "",
    val status: String = "pending_review",
    val updatedAt: String,
)
