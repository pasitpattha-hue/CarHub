package com.carhub.app.data.model

import java.math.BigDecimal
import java.math.RoundingMode

fun roundMoney(value: Double): Double {
    if (!value.isFinite()) return 0.0
    return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toDouble()
}

fun formatMoney2Dec(value: Double): String = String.format(java.util.Locale.US, "%.2f", roundMoney(value))

fun formatCurrencyComma(value: Double): String = String.format(java.util.Locale.US, "%,.2f", roundMoney(value))

enum class VehicleFuelMode {
    GASOLINE,
    DIESEL,
    HYBRID,
    EV,
    MOTORCYCLE,
}

enum class MaintenanceCategory(val labelTh: String, val wireValue: String) {
    PM_SCHEDULED("บำรุงรักษาตามระยะ (PM)", "pm_scheduled"),
    PARTS_REPAIR("เปลี่ยนอะไหล่ / ซ่อมตามอาการ", "parts_repair"),
    CARE_CLEANING("ดูแลรถ / ล้างทำความสะอาด", "care_cleaning"),
    TAX_INSURANCE("ตรอ. / พ.ร.บ. / ประกัน", "tax_insurance"),
}

enum class TriggerSource {
    BT_STEREO,
    ANDROID_AUTO,
    OBD_AUTO,
    HEAD_UNIT,
    MANUAL,
    UNLOGGED_BUCKET,
}

enum class SyncStatus {
    LOCAL_ONLY,
    PENDING_SYNC,
    SYNCED,
}

enum class TollOtherCategory(val labelTh: String) {
    M_PASS("M-Pass"),
    EASY_PASS("Easy Pass"),
    M_FLOW("M-Flow"),
    PARKING("ค่าจอดรถ"),
    CAR_WASH("ล้างรถ"),
    FINE("ค่าปรับ"),
    OTHER("อื่น ๆ"),
}

enum class EmergencyDocType {
    INSURANCE_CLASS1,
    PRB,
    DRIVERS_LICENSE,
    ROADSIDE_HOTLINE,
    LOAN_CONTRACT,
    OTHER,
}

enum class GeofenceLabelType {
    HOME,
    WORK,
    CUSTOM,

    /** Frequently visited public place (auto-detected or user-added). Never suppresses parking or clips GPX. */
    FREQUENT,
}

enum class ObdConnectionType {
    MOCK,
    BLUETOOTH_SPP,
    BLE_GATT,
    WIFI_TCP,
}

enum class ObdAlertSeverity {
    INFO,
    WARNING,
    CRITICAL,
}

enum class ObligationConfidence(val wireValue: String) {
    EXACT("exact"),
    HISTORICAL_AVG("historical_avg"),
    BASELINE("baseline"),
}

/**
 * Shared Hub Contract item exported to ANALYTICS_HUB_OUTBOX / HUB_OUTBOX.
 */
data class HubOutboxEvent(
    val externalRefId: String,
    val sourceApp: String = "car_hub",
    val sourceYear: Int,
    val type: String = "expense", // "income" | "expense"
    val subCategory: String,
    val amount: Double, // 2-decimal precision
    val date: String, // YYYY-MM-DD
    val title: String,
    val note: String,
    val suggestedWalletId: String = "",
    val taxDeductible: Boolean = false,
    val taxCategory: String = "",
    val linkedEntityId: String = "",
    val status: String = "pending_review",
    val updatedAt: String,
)

/**
 * Shared Hub Contract item exported to UPCOMING_OBLIGATIONS.
 */
data class UpcomingObligation(
    val obligationId: String,
    val sourceApp: String = "car_hub",
    val title: String,
    val dueDate: String, // YYYY-MM-DD
    val estimatedAmount: Double, // 2-decimal precision
    val confidence: String, // "exact" | "historical_avg" | "baseline"
    val remainingKm: Double?,
    val remainingDays: Long?,
    val categoryHint: String,
    val updatedAt: String,
)

/**
 * 12-Tab Google Sheets / Drive Sync Workbook Contract (YYYY_CarHub).
 */
data class CarHubDriveWorkbook(
    val sheetName: String, // e.g., "2026_CarHub"
    val year: Int,
    val exportedAt: String,
    val vehicles: List<Map<String, Any?>>,
    val fuelLogs: List<Map<String, Any?>>,
    val tripLogs: List<Map<String, Any?>>,
    val obdTelemetry: List<Map<String, Any?>>,
    val dtcLogs: List<Map<String, Any?>>,
    val maintenanceSchedules: List<Map<String, Any?>>,
    val maintenanceLogs: List<Map<String, Any?>>,
    val parkingLogs: List<Map<String, Any?>>,
    val tollsOther: List<Map<String, Any?>>,
    val emergencyDocs: List<Map<String, Any?>>,
    val geofences: List<Map<String, Any?>>,
    val analyticsHubOutbox: Map<String, List<Map<String, Any?>>>,
) {
    companion object {
        val TAB_NAMES = listOf(
            "VEHICLES",
            "FUEL_LOGS",
            "TRIP_LOGS",
            "OBD_TELEMETRY",
            "DTC_LOGS",
            "MAINTENANCE_SCHEDULES",
            "MAINTENANCE_LOGS",
            "PARKING_LOGS",
            "TOLLS_OTHER",
            "EMERGENCY_DOCS",
            "GEOFENCES",
            "ANALYTICS_HUB_OUTBOX",
        )
    }
}
