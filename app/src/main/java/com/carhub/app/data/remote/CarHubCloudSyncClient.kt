package com.carhub.app.data.remote

import android.content.Context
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
import com.carhub.app.data.local.SeedFixtures
import com.carhub.app.data.local.TollsOtherEntity
import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.CarHubDriveWorkbook
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.SyncStatus
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.model.roundMoney
import com.carhub.app.domain.MaintenanceForecastEngine
import com.carhub.app.domain.MaintenancePresetCatalog
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.carhub.app.service.CarHubAutomationPrefs
import com.carhub.app.service.CarHubCloudSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

data class CloudSyncOutcome(
    val ok: Boolean,
    val message: String,
    val spreadsheetId: String = "",
    val syncedVehicles: Int = 0,
    val syncedFuelLogs: Int = 0,
    val syncedTrips: Int = 0,
)

/**
 * Bidirectional 12-Tab Google Sheets & Apps Script Sync Engine for CarHub Android.
 * Uses the exact same 12-tab column contract as CarHub Desktop (`excelExport.ts`)
 * and Money Expense Central Hub (`parseCarHubAnalyticsOutboxRows`).
 */
object CarHubCloudSyncClient {

    private val LEGACY_PRESET_KEYS: Set<String> by lazy {
        VehicleFuelMode.entries.flatMap { MaintenancePresetCatalog.presetsFor(it) }.map { it.itemKey }.toSet()
    }

    internal fun isLegacyAutoPresetScheduleId(id: String): Boolean =
        id.startsWith("preset-") || LEGACY_PRESET_KEYS.any { key -> id.endsWith("_$key") }

    private val syncMutex = Mutex()
    private val jsonMediaType = "text/plain;charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun extractSpreadsheetId(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isBlank() || trimmed.startsWith("YOUR_", ignoreCase = true)) return ""
        if (trimmed.contains("script.google.com", ignoreCase = true) || trimmed.startsWith("AKfycb", ignoreCase = true)) {
            return ""
        }
        val matcher = Pattern.compile("/spreadsheets/d/([a-zA-Z0-9-_]+)").matcher(trimmed)
        if (matcher.find()) {
            val found = matcher.group(1).orEmpty()
            return if (found.startsWith("YOUR_", ignoreCase = true) || found.startsWith("AKfycb", ignoreCase = true)) "" else found
        }
        return if (!trimmed.contains("/") && trimmed.length >= 15) trimmed else ""
    }

    fun isValidGasUrl(url: String): Boolean {
        val t = url.trim()
        return t.startsWith("https://script.google.com/") && !t.contains("YOUR_")
    }

    /**
     * Builds all 12 tabs as 2D string rows (row 0 = column headers) matching Desktop & Money Expense.
     */
    suspend fun buildTwelveTabRows(
        dao: CarHubDao,
        year: Int,
        todayIso: String = LocalDate.now().toString(),
        deletedIds: Collection<String> = emptyList(),
    ): Map<String, List<List<String>>> {
        val nowIso = Instant.now().toString()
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
        val pendingKm = tripLogs.filter { !it.isReconciled }.sumOf { it.adjustedOdoKm }
        val liveOdo = (primaryVehicle?.lastConfirmedOdoKm ?: 0.0) + pendingKm
        val forecasts = MaintenanceForecastEngine.evaluateSchedules(schedules, maintLogs, liveOdo, todayIso)
        // Per UX contract: future maintenance forecasts stay as Shadow Alerts inside CarHub only
        // and must NOT push forecast noise into Money Expense's Upcoming Budgets.
        val obligations = emptyList<com.carhub.app.data.model.UpcomingObligation>()

        val tabs = LinkedHashMap<String, List<List<String>>>()

        tabs["VEHICLES"] = buildList {
            add(
                listOf(
                    "vehicleId", "name", "makeModel", "year", "plateNumber", "powertrain",
                    "tankCapacityLiters", "batteryCapacityKwh", "gaugeTotalTicks", "currentOdoKm",
                    "calibrationFactor", "frontPsiTarget", "rearPsiTarget", "btDeviceName",
                    "obdDeviceAddress", "obdProtocol", "suggestedWalletId", "lastConfirmedOdoKm",
                    "btStereoMac", "isPrimary", "updatedAt", "initialOdoKm", "gaugeAllowHalfTicks"
                )
            )
            vehicles.forEach { v ->
                val psi = schedules.firstOrNull { it.vehicleId == v.id && it.itemKey == "tire_pressure" }
                add(
                    listOf(
                        v.id,
                        v.name,
                        v.makeModel,
                        v.year.toString(),
                        v.plateNumber,
                        v.fuelMode.name.lowercase(),
                        formatMoney2Dec(v.tankCapacityLiters),
                        if (v.fuelMode == VehicleFuelMode.EV) formatMoney2Dec(v.tankCapacityLiters) else "",
                        v.gaugeTotalTicks.toString(),
                        formatMoney2Dec(v.currentOdoKm),
                        v.odoScaleRatio.toString(),
                        (psi?.frontPsiTarget?.toInt() ?: 33).toString(),
                        (psi?.rearPsiTarget?.toInt() ?: 32).toString(),
                        v.btStereoName,
                        v.obdAddress,
                        v.obdConnectionType.name,
                        "wallet_car_main",
                        formatMoney2Dec(v.lastConfirmedOdoKm),
                        v.btStereoMac,
                        if (v.isPrimary) "TRUE" else "FALSE",
                        v.updatedAt,
                        formatMoney2Dec(v.resolvedInitialOdoKm()),
                        if (v.gaugeAllowHalfTicks) "TRUE" else "FALSE",
                    )
                )
            }
        }

        tabs["FUEL_LOGS"] = buildList {
            add(
                listOf(
                    "fuelLogId", "vehicleId", "date", "odoKm", "liters", "energyKwh",
                    "pricePerUnit", "totalCost", "isFullTank", "ticksBefore", "ticksAfter",
                    "station", "fuelGrade", "missedPrevious", "externalRefId", "notes", "updatedAt"
                )
            )
            fuelLogs.forEach { f ->
                val vMode = vehicles.firstOrNull { it.id == f.vehicleId }?.fuelMode
                val isEv = vMode == VehicleFuelMode.EV
                add(
                    listOf(
                        f.id,
                        f.vehicleId,
                        f.date,
                        formatMoney2Dec(f.odometerKm),
                        if (isEv) "0" else formatMoney2Dec(f.litersOrKwh),
                        if (isEv) formatMoney2Dec(f.litersOrKwh) else "",
                        formatMoney2Dec(f.pricePerUnit),
                        formatMoney2Dec(f.totalCost),
                        if (f.isFullTank) "TRUE" else "FALSE",
                        f.ticksBefore?.toString().orEmpty(),
                        f.ticksAfter?.toString().orEmpty(),
                        f.stationName,
                        f.fuelGrade,
                        "FALSE",
                        f.linkedTxRefId,
                        f.note,
                        f.updatedAt,
                    )
                )
            }
        }

        tabs["TRIP_LOGS"] = buildList {
            add(
                listOf(
                    "tripId", "vehicleId", "startedAt", "endedAt", "originLabel", "destinationLabel",
                    "rawGpsKm", "obdDistanceKm", "adjustedOdoKm", "scaleFactor",
                    "checkpointStartOdo", "checkpointEndOdo", "triggerSource", "reconciled", "notes", "updatedAt"
                )
            )
            tripLogs.forEach { t ->
                val triggerWire = when (t.triggerSource) {
                    TriggerSource.BT_STEREO -> "bt_stereo"
                    TriggerSource.OBD_AUTO -> "obd"
                    TriggerSource.ANDROID_AUTO -> "android_auto"
                    TriggerSource.HEAD_UNIT -> "head_unit"
                    TriggerSource.MANUAL -> "manual"
                    TriggerSource.UNLOGGED_BUCKET -> "unlogged_gap"
                }
                add(
                    listOf(
                        t.id,
                        t.vehicleId,
                        t.startTime,
                        t.endTime,
                        "",
                        "",
                        formatMoney2Dec(t.rawGpsKm),
                        formatMoney2Dec(t.obdDistanceKm),
                        formatMoney2Dec(t.adjustedOdoKm),
                        t.scaleFactor.toString(),
                        formatMoney2Dec(t.checkpointStart),
                        formatMoney2Dec(t.checkpointEnd),
                        triggerWire,
                        if (t.isReconciled) "TRUE" else "FALSE",
                        t.note,
                        t.updatedAt,
                    )
                )
            }
        }

        tabs["OBD_TELEMETRY"] = buildList {
            add(
                listOf(
                    "telemetryId", "vehicleId", "capturedAt", "transport", "rpm", "speedKmh",
                    "coolantTempC", "batteryVoltage", "fuelLevelPct", "engineLoadPct",
                    "shortTermFuelTrimPct", "longTermFuelTrimPct", "mafGps", "obdOdoKm", "supportedPids"
                )
            )
            obd.forEach { o ->
                add(
                    listOf(
                        o.id, o.vehicleId, o.timestamp, "bt_classic_spp",
                        o.rpm.toString(), o.speedKmh.toString(), o.coolantTempC.toString(),
                        formatMoney2Dec(o.batteryVoltage), o.fuelLevelPercent?.toString().orEmpty(),
                        o.engineLoadPercent.toString(), o.shortTermFuelTrim.toString(),
                        o.longTermFuelTrim.toString(), o.mafGramsPerSec.toString(),
                        o.obdOdometerKm?.toString().orEmpty(), o.pidMask,
                    )
                )
            }
        }

        tabs["DTC_LOGS"] = buildList {
            add(
                listOf(
                    "dtcId", "vehicleId", "code", "status", "severity",
                    "descriptionEn", "descriptionTh", "detectedAt", "clearedAt"
                )
            )
            dtcs.forEach { d ->
                add(
                    listOf(
                        d.id, d.vehicleId, d.code,
                        if (d.isCleared) "cleared" else "active",
                        d.severity.name.lowercase(),
                        d.descriptionEn, d.descriptionTh, d.detectedAt, d.clearedAt.orEmpty(),
                    )
                )
            }
        }

        tabs["MAINTENANCE_SCHEDULES"] = buildList {
            add(
                listOf(
                    "scheduleId", "vehicleId", "category", "title", "intervalKm", "intervalMonths",
                    "lastDoneOdo", "lastDoneDate", "estimatedCost", "isActive", "frontPsiRecorded", "rearPsiRecorded", "updatedAt", "notes"
                )
            )
            schedules.forEach { s ->
                val months = s.intervalDays?.let { (it / 30).coerceAtLeast(1).toString() }.orEmpty()
                add(
                    listOf(
                        s.id, s.vehicleId, s.category.wireValue,
                        s.titleTh.ifBlank { s.title },
                        s.intervalKm?.toInt()?.toString().orEmpty(),
                        months,
                        formatMoney2Dec(s.lastDoneOdoKm),
                        s.lastDoneDate,
                        formatMoney2Dec(s.baselineCost),
                        if (s.isActive) "TRUE" else "FALSE",
                        s.frontPsiTarget?.toInt()?.toString().orEmpty(),
                        s.rearPsiTarget?.toInt()?.toString().orEmpty(),
                        s.updatedAt,
                        s.notes,
                    )
                )
            }
        }

        tabs["MAINTENANCE_LOGS"] = buildList {
            add(
                listOf(
                    "maintLogId", "vehicleId", "scheduleId", "category", "title", "date",
                    "odoKm", "partsCost", "laborCost", "totalCost", "partsPreBought",
                    "linkedPartsTxRefId", "linkedLaborTxRefId", "vendor", "notes", "updatedAt"
                )
            )
            maintLogs.forEach { m ->
                add(
                    listOf(
                        m.id, m.vehicleId, m.scheduleId.orEmpty(),
                        m.category.wireValue,
                        m.title, m.date, formatMoney2Dec(m.odometerKm),
                        formatMoney2Dec(m.partsCost), formatMoney2Dec(m.laborCost),
                        formatMoney2Dec(m.totalCost),
                        if (m.partsPreBought) "TRUE" else "FALSE",
                        m.linkedPartsTxRefId, m.linkedLaborTxRefId,
                        m.workshopName, m.note, m.updatedAt,
                    )
                )
            }
        }

        tabs["PARKING_LOGS"] = buildList {
            add(
                listOf(
                    "parkingId", "vehicleId", "parkedAt", "locationName", "floorZonePillar",
                    "lat", "lng", "localPhotoPath", "driveUrl", "timerMinutes", "parkingFee", "isActive", "updatedAt"
                )
            )
            parking.forEach { p ->
                add(
                    listOf(
                        p.id, p.vehicleId, p.savedAt, p.floorZonePillar, p.floorZonePillar,
                        p.lat.toString(), p.lng.toString(), p.localPhotoPath, p.driveUrl,
                        p.timerMinutes.toString(), formatMoney2Dec(p.parkingFee),
                        if (p.isActive) "TRUE" else "FALSE", p.updatedAt,
                    )
                )
            }
        }

        tabs["TOLLS_OTHER"] = buildList {
            add(listOf("tollId", "vehicleId", "date", "category", "title", "amount", "externalRefId", "notes", "updatedAt"))
            tolls.forEach { t ->
                add(
                    listOf(
                        t.id, t.vehicleId, t.date, t.category.name.lowercase(),
                        t.title, formatMoney2Dec(t.amount), t.linkedTxRefId, t.note, t.updatedAt,
                    )
                )
            }
        }

        tabs["EMERGENCY_DOCS"] = buildList {
            add(
                listOf(
                    "docId", "vehicleId", "docType", "title", "policyOrLicenseNo",
                    "providerName", "hotlinePhone", "expiryDate", "notes", "updatedAt"
                )
            )
            docs.forEach { e ->
                add(
                    listOf(
                        e.id, e.vehicleId, e.docType.name.lowercase(), e.title,
                        e.documentNumber, e.provider, e.hotlinePhone, e.expiryDate, e.note, e.updatedAt,
                    )
                )
            }
        }

        tabs["GEOFENCES"] = buildList {
            add(
                listOf(
                    "geofenceId", "name", "kind", "lat", "lng", "radiusMeters", "suppressParkingAlert", "updatedAt",
                    "category", "note", "osmSubmittedAt",
                )
            )
            geofences.forEach { g ->
                add(
                    listOf(
                        g.id, g.name, g.labelType.name.lowercase(),
                        g.lat.toString(), g.lng.toString(), g.radiusMeters.toString(),
                        if (g.suppressParkingNotification) "TRUE" else "FALSE", g.updatedAt,
                        g.placeCategory, g.placeNote, g.osmSubmittedAt,
                    )
                )
            }
        }

        tabs["ANALYTICS_HUB_OUTBOX"] = buildList {
            add(
                listOf(
                    "recordKind", "refOrObligationId", "sourceApp", "sourceYear",
                    "typeOrConfidence", "subCategoryOrHint", "amount", "dateOrDueDate",
                    "title", "noteOrRemaining", "suggestedWalletId", "taxDeductible",
                    "taxCategory", "linkedEntityId", "status", "updatedAt"
                )
            )
            outbox.forEach { ev ->
                add(
                    listOf(
                        "HUB_OUTBOX", ev.externalRefId, ev.sourceApp, ev.sourceYear.toString(),
                        ev.type, ev.subCategory, formatMoney2Dec(ev.amount), ev.date,
                        ev.title, ev.note, ev.suggestedWalletId,
                        if (ev.taxDeductible) "TRUE" else "FALSE",
                        ev.taxCategory, ev.linkedEntityId, ev.status, ev.updatedAt,
                    )
                )
            }
            obligations.forEach { ob ->
                val remNote = "km=${ob.remainingKm ?: "-"} | days=${ob.remainingDays ?: "-"}"
                add(
                    listOf(
                        "UPCOMING_OBLIGATIONS", ob.obligationId, ob.sourceApp, year.toString(),
                        ob.confidence, ob.categoryHint, formatMoney2Dec(ob.estimatedAmount), ob.dueDate,
                        ob.title, remNote, "", "FALSE", "", "", "forecast", ob.updatedAt,
                    )
                )
            }
            deletedIds.map { it.trim() }.filter { it.isNotBlank() }.distinct().forEach { delId ->
                add(
                    listOf(
                        "TOMBSTONE", "tombstone_$delId", "car_hub", year.toString(),
                        "deleted", "", "0.00", "",
                        "", "", "", "FALSE", "", delId, "deleted", nowIso,
                    )
                )
            }
        }

        return tabs
    }

    internal fun restoreDriveConfigLocally(
        context: Context,
        driveConfig: CarHubDriveAppConfig?,
        preferRemoteSheetId: Boolean = false,
    ): Pair<String, String> {
        val localSheet = CarHubAutomationPrefs.getSpreadsheetId(context)
        val remoteSheet = driveConfig?.spreadsheetId?.let(::extractSpreadsheetId).orEmpty()
        val adoptedSheetId = if (preferRemoteSheetId && remoteSheet.isNotBlank()) {
            remoteSheet
        } else {
            localSheet.ifBlank { remoteSheet }
        }
        val localGas = CarHubAutomationPrefs.getGasUrl(context)
        val adoptedGas = if (localGas.isBlank() && driveConfig != null && isValidGasUrl(driveConfig.gasUrl)) {
            driveConfig.gasUrl.trim()
        } else {
            localGas
        }
        if (adoptedSheetId.isNotBlank() && adoptedSheetId != localSheet) {
            CarHubAutomationPrefs.setSpreadsheetId(context, adoptedSheetId)
        }
        if (adoptedGas.isNotBlank() && localGas.isBlank()) {
            CarHubAutomationPrefs.setGasUrl(context, adoptedGas)
        }
        if (driveConfig != null) {
            if (preferRemoteSheetId) {
                CarHubAutomationPrefs.setAutoCloudSyncEnabled(context, driveConfig.autoCloudSync)
            }
            if (driveConfig.geminiApiKey.isNotBlank() && CarHubGeminiService.getConfiguredApiKey(context).isBlank()) {
                CarHubGeminiService.setRuntimeApiKey(context, driveConfig.geminiApiKey)
            }
        }
        return adoptedSheetId to adoptedGas
    }

    /**
     * Restores cloud configuration (`carhub-config.json` from Google Drive appDataFolder)
     * and runs a full 2-way sync using the freshly obtained Google OAuth [accessToken].
     */
    suspend fun restoreAndSyncWithGoogleToken(
        context: Context,
        dao: CarHubDao,
        year: Int,
        accessToken: String,
    ): CloudSyncOutcome = withContext(Dispatchers.IO) {
        val driveConfig = runCatching { CarHubGoogleDriveClient.readAppDataConfig(accessToken)?.second }.getOrNull()
        val (adoptedSheetId, adoptedGas) = restoreDriveConfigLocally(
            context = context,
            driveConfig = driveConfig,
            preferRemoteSheetId = true,
        )
        syncBidirectional(
            context = context,
            dao = dao,
            year = year,
            spreadsheetIdInput = adoptedSheetId,
            gasUrlInput = adoptedGas,
            explicitAccessToken = accessToken,
        )
    }

    /**
     * Full 2-way Sync:
     * Priority 1: Direct Google Drive + Google Sheets API v4 when signed in with Gmail OAuth.
     * Priority 2: Apps Script Web App (`gasUrl`) -> read-only GVIZ CSV fallback.
     */
    suspend fun syncBidirectional(
        context: Context,
        dao: CarHubDao,
        year: Int,
        spreadsheetIdInput: String = CarHubAutomationPrefs.getSpreadsheetId(context),
        gasUrlInput: String = CarHubAutomationPrefs.getGasUrl(context),
        explicitAccessToken: String? = null,
    ): CloudSyncOutcome = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val cleanSheetId = extractSpreadsheetId(spreadsheetIdInput)
            val cleanGasUrl = gasUrlInput.trim().takeIf { isValidGasUrl(it) }.orEmpty()
            val googleToken = explicitAccessToken?.trim()?.takeIf { it.isNotBlank() }
                ?: CarHubGoogleAuthManager.getValidAccessTokenSilently(context)

            if (googleToken != null) {
                val directResult = runCatching {
                    syncViaGoogleDriveAndSheetsApi(
                        context = context,
                        dao = dao,
                        year = year,
                        accessToken = googleToken,
                        initialSheetId = cleanSheetId,
                        gasUrl = cleanGasUrl,
                    )
                }
                val directOutcome = directResult.getOrNull()
                if (directOutcome != null) {
                    return@withLock directOutcome
                }
                val directErr = directResult.exceptionOrNull()
                if (directErr is GoogleAuthExpiredException) {
                    CarHubAutomationPrefs.clearGoogleAuth(context)
                    if (cleanGasUrl.isBlank() && cleanSheetId.isBlank()) {
                        return@withLock CloudSyncOutcome(
                            ok = false,
                            message = directErr.message ?: "สิทธิ์เข้าถึง Gmail หมดอายุ กรุณาเข้าสู่ระบบใหม่อีกครั้ง",
                        )
                    }
                } else if (cleanGasUrl.isBlank() && cleanSheetId.isBlank()) {
                    return@withLock CloudSyncOutcome(
                        ok = false,
                        message = "ซิงค์ผ่าน Google Drive / Sheets ไม่สำเร็จ: ${directErr?.message ?: "Unknown error"}",
                    )
                }
            }

            if (cleanSheetId.isBlank() && cleanGasUrl.isBlank()) {
                return@withLock CloudSyncOutcome(
                    ok = false,
                    message = "กรุณาเข้าสู่ระบบ Gmail หรือวาง Apps Script URL / Spreadsheet ID ในหน้าตั้งค่าก่อนซิงค์",
                )
            }

            var resolvedId = cleanSheetId
            var gasPullFailedReason: String? = null

            // Step 1: Pull remote data first so we merge without overwriting newer records from PC.
            // If GAS GET fails, fall back to read-only GVIZ CSV when a spreadsheetId is known, and
            // skip Step 2 push so we never overwrite the remote sheet on a partial/failed pull.
            val remoteTabs: Map<String, List<List<String>>> = if (cleanGasUrl.isNotBlank()) {
                val gasResult = runCatching { fetchTabsFromGasWithError(cleanGasUrl, year, resolvedId) }
                    .getOrElse { null to (it.message ?: "Apps Script error") }
                val fetched = gasResult.first
                if (fetched != null) {
                    if (fetched.first.isNotBlank()) resolvedId = fetched.first
                    fetched.second
                } else {
                    gasPullFailedReason = gasResult.second ?: "Apps Script ตอบกลับไม่ถูกต้อง"
                    val gvizFallback = if (resolvedId.isNotBlank()) {
                        runCatching { fetchTabsFromGvizCsv(resolvedId) }.getOrNull()
                    } else {
                        null
                    }
                    if (gvizFallback == null) {
                        return@withLock CloudSyncOutcome(
                            ok = false,
                            message = "ดึงข้อมูลจาก Apps Script ไม่สำเร็จ ($gasPullFailedReason) — ยกเลิกการอัปโหลดเพื่อป้องกันการเขียนทับข้อมูลบนคลาวด์",
                            spreadsheetId = resolvedId,
                        )
                    }
                    gvizFallback
                }
            } else {
                val gvizTabs = runCatching { fetchTabsFromGvizCsv(resolvedId) }.getOrNull()
                if (gvizTabs == null) {
                    return@withLock CloudSyncOutcome(
                        ok = false,
                        message = "ดึงข้อมูลจาก Google Sheet ไม่สำเร็จ (ตรวจสอบสิทธิ์การแชร์ชีตหรืออินเทอร์เน็ต)",
                        spreadsheetId = resolvedId,
                    )
                }
                gvizTabs
            }

            clearDemoDataIfRemoteHasRealVehicles(context, dao, year, remoteTabs)
            mergeRemoteTabsIntoRoom(context, dao, year, remoteTabs)

            // Step 2: Push merged 12-tab state to GAS if configured and Step 1 GAS pull succeeded
            if (cleanGasUrl.isNotBlank() && gasPullFailedReason == null) {
                val pushRes = pushToGasInternal(
                    gasUrl = cleanGasUrl,
                    dao = dao,
                    year = year,
                    spreadsheetId = resolvedId,
                    deletedIds = CarHubAutomationPrefs.getDeletedEntityIds(context),
                )
                if (!pushRes.ok) return@withLock pushRes
                if (pushRes.spreadsheetId.isNotBlank()) {
                    resolvedId = pushRes.spreadsheetId
                }
                CarHubAutomationPrefs.clearPendingManualOdos(
                    context,
                    dao.getVehiclesByYear(year).map { it.id },
                )
            }

            val currentSyncedIds = buildSet {
                addAll(dao.getSchedulesByYear(year).map { it.id })
                addAll(dao.getMaintenanceLogsByYear(year).map { it.id })
                addAll(dao.getEmergencyDocs().map { it.id })
                addAll(dao.getAllGeofences().map { it.id })
            }
            CarHubAutomationPrefs.setLastSyncedEntityIds(context, currentSyncedIds)

            if (resolvedId.isNotBlank()) {
                CarHubAutomationPrefs.setSpreadsheetId(context, resolvedId)
            }
            val timeStr = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
            val syncLabel = "${LocalDate.now()} $timeStr"
            CarHubAutomationPrefs.setLastCloudSyncTime(context, syncLabel)

            val vehiclesCount = dao.getVehiclesByYear(year).size
            val fuelsCount = dao.getFuelLogsByYear(year).size
            val tripsCount = dao.getTripsByYear(year).size

            CloudSyncOutcome(
                ok = true,
                message = when {
                    gasPullFailedReason != null ->
                        "ดึงข้อมูลชีต ${year}_CarHub สำเร็จ (ขาเขียน Apps Script ขัดข้อง: $gasPullFailedReason)"
                    cleanGasUrl.isNotBlank() ->
                        "ซิงค์ 2 ทางสำเร็จ (${year}_CarHub: รถ $vehiclesCount คัน • น้ำมัน $fuelsCount • ทริป $tripsCount)"
                    else ->
                        "ดึงข้อมูลจาก Google Sheet สำเร็จ (รถ $vehiclesCount คัน • น้ำมัน $fuelsCount • ทริป $tripsCount)"
                },
                spreadsheetId = resolvedId,
                syncedVehicles = vehiclesCount,
                syncedFuelLogs = fuelsCount,
                syncedTrips = tripsCount,
            )
        }
    }

    private suspend fun syncViaGoogleDriveAndSheetsApi(
        context: Context,
        dao: CarHubDao,
        year: Int,
        accessToken: String,
        initialSheetId: String,
        gasUrl: String,
    ): CloudSyncOutcome {
        val existingDriveEntry = runCatching { CarHubGoogleDriveClient.readAppDataConfig(accessToken) }.getOrNull()
        val (restoredSheet, restoredGas) = restoreDriveConfigLocally(
            context = context,
            driveConfig = existingDriveEntry?.second,
            preferRemoteSheetId = false,
        )
        var resolvedId = initialSheetId.ifBlank { restoredSheet }
        var driveGasUrl = gasUrl.ifBlank { restoredGas }
        if (resolvedId.isBlank()) {
            resolvedId = CarHubGoogleDriveClient.findWorkbookSpreadsheetId(accessToken, year).orEmpty()
        }
        if (resolvedId.isBlank()) {
            resolvedId = CarHubGoogleDriveClient.createWorkbookSpreadsheet(accessToken, year)
                ?: throw IllegalStateException("ไม่สามารถสร้างไฟล์ ${year}_CarHub ใน Google Drive ได้")
        }

        var pulled = CarHubGoogleDriveClient.pullTwelveTabsViaSheetsApi(accessToken, resolvedId)
        if (pulled == null) {
            // Existing ID was deleted or inaccessible — rediscover or create fresh workbook
            val fallbackId = CarHubGoogleDriveClient.findWorkbookSpreadsheetId(accessToken, year)
                ?: CarHubGoogleDriveClient.createWorkbookSpreadsheet(accessToken, year)
                ?: throw IllegalStateException("ไม่พบไฟล์ ${year}_CarHub บน Google Drive")
            resolvedId = fallbackId
            pulled = CarHubGoogleDriveClient.pullTwelveTabsViaSheetsApi(accessToken, resolvedId)
                ?: (emptySet<String>() to emptyMap())
        }

        val (existingSheetTitles, remoteTabs) = pulled
        clearDemoDataIfRemoteHasRealVehicles(context, dao, year, remoteTabs)
        mergeRemoteTabsIntoRoom(context, dao, year, remoteTabs)

        val mergedTabs = buildTwelveTabRows(
            dao = dao,
            year = year,
            deletedIds = CarHubAutomationPrefs.getDeletedEntityIds(context),
        )
        CarHubGoogleDriveClient.pushTwelveTabsViaSheetsApi(
            accessToken = accessToken,
            spreadsheetId = resolvedId,
            existingSheetTitles = existingSheetTitles,
            tabs = mergedTabs,
            previousRowCounts = remoteTabs.mapValues { it.value.size },
        )
        CarHubAutomationPrefs.clearPendingManualOdos(
            context,
            dao.getVehiclesByYear(year).map { it.id },
        )

        val currentSyncedIds = buildSet {
            addAll(dao.getSchedulesByYear(year).map { it.id })
            addAll(dao.getMaintenanceLogsByYear(year).map { it.id })
            addAll(dao.getEmergencyDocs().map { it.id })
            addAll(dao.getAllGeofences().map { it.id })
        }
        CarHubAutomationPrefs.setLastSyncedEntityIds(context, currentSyncedIds)
        CarHubAutomationPrefs.setSpreadsheetId(context, resolvedId)

        val timeStr = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        val syncLabel = "${LocalDate.now()} $timeStr"
        CarHubAutomationPrefs.setLastCloudSyncTime(context, syncLabel)

        runCatching {
            CarHubGoogleDriveClient.saveAppDataConfig(
                accessToken = accessToken,
                config = CarHubDriveAppConfig(
                    schemaVersion = 1,
                    spreadsheetId = resolvedId,
                    gasUrl = driveGasUrl,
                    activeYear = year,
                    autoCloudSync = CarHubAutomationPrefs.isAutoCloudSyncEnabled(context),
                    updatedAt = Instant.now().toString(),
                    updatedBy = "android",
                    geminiApiKey = CarHubGeminiService.getConfiguredApiKey(context),
                ),
                existingEntryOverride = existingDriveEntry,
            )
        }

        val vehiclesCount = dao.getVehiclesByYear(year).size
        val fuelsCount = dao.getFuelLogsByYear(year).size
        val tripsCount = dao.getTripsByYear(year).size
        return CloudSyncOutcome(
            ok = true,
            message = "ซิงค์ Google Drive / Sheets สำเร็จ (Gmail OAuth • ${year}_CarHub: รถ $vehiclesCount คัน • น้ำมัน $fuelsCount • ทริป $tripsCount)",
            spreadsheetId = resolvedId,
            syncedVehicles = vehiclesCount,
            syncedFuelLogs = fuelsCount,
            syncedTrips = tripsCount,
        )
    }

    internal suspend fun clearDemoDataIfRemoteHasRealVehicles(
        context: Context,
        dao: CarHubDao,
        year: Int,
        remoteTabs: Map<String, List<List<String>>>,
    ) {
        val remoteVehicles = parseTableMaps(remoteTabs["VEHICLES"])
        val remoteRealVehicleId = remoteVehicles.firstNotNullOfOrNull { row ->
            val id = row["vehicleid"].orEmpty().trim()
            if (id.isNotBlank() && !SeedFixtures.isDemoId(id)) id else null
        } ?: return

        val localVehicles = dao.getVehiclesByYear(year)
        if (localVehicles.any { SeedFixtures.isDemoId(it.id) }) {
            // Rescue any non-demo user-created records linked to a demo vehicle before cascade delete.
            val rescuedSchedules = dao.getSchedulesByYear(year)
                .filter { SeedFixtures.isDemoId(it.vehicleId) && !SeedFixtures.isDemoId(it.id) }
                .map { it.copy(vehicleId = remoteRealVehicleId) }
            if (rescuedSchedules.isNotEmpty()) dao.upsertSchedules(rescuedSchedules)

            val rescuedMaintLogs = dao.getMaintenanceLogsByYear(year)
                .filter { SeedFixtures.isDemoId(it.vehicleId) && !SeedFixtures.isDemoId(it.id) }
                .map { it.copy(vehicleId = remoteRealVehicleId) }
            if (rescuedMaintLogs.isNotEmpty()) dao.upsertMaintenanceLogs(rescuedMaintLogs)

            val rescuedFuelLogs = dao.getFuelLogsByYear(year)
                .filter { SeedFixtures.isDemoId(it.vehicleId) && !SeedFixtures.isDemoId(it.id) }
                .map { it.copy(vehicleId = remoteRealVehicleId) }
            if (rescuedFuelLogs.isNotEmpty()) dao.upsertFuelLogs(rescuedFuelLogs)

            val rescuedTolls = dao.getTollsOtherByYear(year)
                .filter { SeedFixtures.isDemoId(it.vehicleId) && !SeedFixtures.isDemoId(it.id) }
                .map { it.copy(vehicleId = remoteRealVehicleId) }
            if (rescuedTolls.isNotEmpty()) dao.upsertTollsOther(rescuedTolls)

            CarHubAutomationPrefs.markDemoSeeded(context)
            dao.clearAllDemoData()
        }
    }

    suspend fun autoPushIfConfigured(context: Context, dao: CarHubDao, year: Int) {
        if (!CarHubAutomationPrefs.isAutoCloudSyncEnabled(context)) return
        val gasUrl = CarHubAutomationPrefs.getGasUrl(context)
        val googleSignedIn = CarHubAutomationPrefs.isGoogleSignedIn(context)
        if (!googleSignedIn && !isValidGasUrl(gasUrl)) return
        withContext(Dispatchers.IO) {
            // Always pull & merge before pushing so background auto-sync never clobbers newer
            // remote data with a push-only overwrite.
            val outcome = runCatching {
                syncBidirectional(context = context, dao = dao, year = year)
            }.getOrNull()
            if (outcome?.ok != true) {
                CarHubCloudSyncWorker.enqueueOnNetwork(context, year)
            }
        }
    }

    private suspend fun pushToGasInternal(
        gasUrl: String,
        dao: CarHubDao,
        year: Int,
        spreadsheetId: String,
        deletedIds: Collection<String> = emptyList(),
    ): CloudSyncOutcome {
        return try {
            val tabs = buildTwelveTabRows(dao, year, deletedIds = deletedIds)
            val root = JSONObject()
            root.put("year", year)
            root.put("workbookName", "${year}_CarHub")
            if (spreadsheetId.isNotBlank()) root.put("spreadsheetId", spreadsheetId)

            val sheetsObj = JSONObject()
            tabs.forEach { (tabName, rows) ->
                val tabArr = JSONArray()
                rows.forEach { r ->
                    val rowArr = JSONArray()
                    r.forEach { cell -> rowArr.put(cell) }
                    tabArr.put(rowArr)
                }
                sheetsObj.put(tabName, tabArr)
            }
            root.put("sheets", sheetsObj)

            val req = Request.Builder()
                .url(gasUrl)
                .post(root.toString().toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    return CloudSyncOutcome(
                        ok = false,
                        message = "Apps Script ตอบกลับ HTTP ${res.code} (ตรวจสอบการตั้งค่า Who has access: Anyone)",
                        spreadsheetId = spreadsheetId,
                    )
                }
                val bodyStr = res.body?.string().orEmpty()
                val parsed = runCatching { JSONObject(bodyStr) }.getOrNull()
                if (parsed != null && parsed.optBoolean("ok", false)) {
                    val returnedId = parsed.optString("spreadsheetId", spreadsheetId)
                    CloudSyncOutcome(
                        ok = true,
                        message = "ส่งข้อมูลขึ้น Google Sheets สำเร็จ",
                        spreadsheetId = returnedId,
                    )
                } else {
                    val errMsg = parsed?.optString("error", "Apps Script ไม่ได้ตอบกลับเป็น JSON")
                        ?: "Apps Script ไม่ได้ตอบกลับเป็น JSON (ตรวจสอบสิทธิ์ Deploy: Anyone)"
                    CloudSyncOutcome(ok = false, message = errMsg, spreadsheetId = spreadsheetId)
                }
            }
        } catch (e: Exception) {
            CloudSyncOutcome(
                ok = false,
                message = "ส่งข้อมูลไป Apps Script ไม่สำเร็จ: ${e.message}",
                spreadsheetId = spreadsheetId,
            )
        }
    }

    private fun extractGasError(body: String): String {
        val parsed = runCatching { JSONObject(body) }.getOrNull()
        val jsonErr = parsed?.optString("error").orEmpty().trim()
        if (jsonErr.isNotBlank()) return jsonErr
        val stripped = body
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&quot;", "\"")
            .replace(Regex("\\s+"), " ")
            .trim()
        val errMatch = Regex("(ReferenceError|SyntaxError|TypeError|Exception)[^<]{0,120}", RegexOption.IGNORE_CASE).find(stripped)
        return errMatch?.value?.trim() ?: stripped.take(120).ifBlank { "Apps Script ไม่ได้ตอบกลับเป็น JSON" }
    }

    private fun fetchTabsFromGasWithError(
        gasUrl: String,
        year: Int,
        spreadsheetId: String,
    ): Pair<Pair<String, Map<String, List<List<String>>>>?, String?> {
        return try {
            val sep = if (gasUrl.contains("?")) "&" else "?"
            val idParam = if (spreadsheetId.isNotBlank()) "&spreadsheetId=${URLEncoder.encode(spreadsheetId, "UTF-8")}" else ""
            val url = "${gasUrl}${sep}year=$year$idParam"
            val req = Request.Builder().url(url).get().build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    return null to "HTTP ${res.code}"
                }
                val body = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull()
                    ?: return null to extractGasError(body)
                if (!json.optBoolean("ok", false)) {
                    return null to json.optString("error", "Apps Script ok=false")
                }
                val returnedId = json.optString("spreadsheetId", spreadsheetId)
                val sheetsJson = json.optJSONObject("sheets") ?: return (returnedId to emptyMap<String, List<List<String>>>()) to null
                val map = LinkedHashMap<String, List<List<String>>>()
                CarHubDriveWorkbook.TAB_NAMES.forEach { tab ->
                    val arr = sheetsJson.optJSONArray(tab)
                    if (arr != null) {
                        val rows = ArrayList<List<String>>(arr.length())
                        for (i in 0 until arr.length()) {
                            val rArr = arr.optJSONArray(i) ?: continue
                            val cols = ArrayList<String>(rArr.length())
                            for (j in 0 until rArr.length()) {
                                cols.add(rArr.optString(j, ""))
                            }
                            rows.add(cols)
                        }
                        map[tab] = rows
                    }
                }
                (returnedId to map) to null
            }
        } catch (e: Exception) {
            null to (e.message ?: "Network error")
        }
    }

    private fun fetchTabsFromGvizCsv(spreadsheetId: String): Map<String, List<List<String>>>? {
        if (spreadsheetId.isBlank()) return null
        val map = LinkedHashMap<String, List<List<String>>>()
        var anySuccess = false
        for (tab in CarHubDriveWorkbook.TAB_NAMES) {
            try {
                val encoded = URLEncoder.encode(tab, "UTF-8")
                val url = "https://docs.google.com/spreadsheets/d/$spreadsheetId/gviz/tq?tqx=out:csv&sheet=$encoded"
                val req = Request.Builder().url(url).get().build()
                httpClient.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        val csv = res.body?.string().orEmpty()
                        val rows = parseCsv(csv)
                        if (rows.isNotEmpty()) {
                            map[tab] = rows
                            anySuccess = true
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        return if (anySuccess) map else null
    }

    internal fun parseCsv(csv: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val currentField = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < csv.length) {
            val c = csv[i]
            when {
                inQuotes -> {
                    if (c == '"') {
                        if (i + 1 < csv.length && csv[i + 1] == '"') {
                            currentField.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        currentField.append(c)
                    }
                }
                c == '"' -> inQuotes = true
                c == ',' -> {
                    currentRow.add(currentField.toString().trim())
                    currentField.setLength(0)
                }
                c == '\n' || c == '\r' -> {
                    if (c == '\r' && i + 1 < csv.length && csv[i + 1] == '\n') i++
                    currentRow.add(currentField.toString().trim())
                    currentField.setLength(0)
                    if (currentRow.any { it.isNotBlank() }) {
                        rows.add(ArrayList(currentRow))
                    }
                    currentRow.clear()
                }
                else -> currentField.append(c)
            }
            i++
        }
        if (currentField.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(currentField.toString().trim())
            if (currentRow.any { it.isNotBlank() }) {
                rows.add(currentRow)
            }
        }
        return rows
    }

    internal suspend fun mergeRemoteTabsIntoRoom(
        context: Context,
        dao: CarHubDao,
        year: Int,
        tabs: Map<String, List<List<String>>>,
    ) {
        val nowIso = Instant.now().toString()
        val deletedIds = CarHubAutomationPrefs.getDeletedEntityIds(context)
        val remoteTombstoneIds = parseTableMaps(tabs["ANALYTICS_HUB_OUTBOX"]).mapNotNull { m ->
            if (!m["recordkind"].orEmpty().equals("TOMBSTONE", ignoreCase = true)) return@mapNotNull null
            val linked = m["linkedentityid"].orEmpty().trim()
            val ref = m["reforobligationid"].orEmpty().trim()
            linked.ifBlank { ref.removePrefix("tombstone_").takeIf { ref.startsWith("tombstone_") }.orEmpty() }
                .ifBlank { null }
        }.toSet()
        if (remoteTombstoneIds.isNotEmpty()) {
            CarHubAutomationPrefs.addDeletedEntityIds(context, remoteTombstoneIds)
        }
        val effectiveDeletedIds = deletedIds + remoteTombstoneIds

        // 1. VEHICLES
        val localVehiclesById = dao.getVehiclesByYear(year).associateBy { it.id }
        val pendingManualOdos = CarHubAutomationPrefs.getPendingManualOdos(context)
        val refreshedLocalPendingVehicles = mutableListOf<VehicleEntity>()
        val clearedPendingIds = mutableListOf<String>()
        val remoteVehicles = parseTableMaps(tabs["VEHICLES"]).mapNotNull { m ->
            val id = m["vehicleid"]?.ifBlank { null } ?: m["id"]?.ifBlank { null } ?: return@mapNotNull null
            val existing = localVehiclesById[id]
            val remoteUpdated = m["updatedat"].orEmpty()
            val localMs = parseUpdatedAtEpochMs(existing?.updatedAt)
            val remoteMs = parseUpdatedAtEpochMs(remoteUpdated)
            val hasTimestampOrder = localMs > 0L && remoteMs > 0L && localMs != remoteMs
            val remoteOdo = m["currentodokm"]?.toDoubleOrNull() ?: 0.0
            val remoteConfirmedOdo = m["lastconfirmedodokm"]?.toDoubleOrNull() ?: remoteOdo
            val pending = pendingManualOdos[id]
            if (pending != null) {
                val remoteIsStalePreEdit = kotlin.math.abs(remoteConfirmedOdo - pending.previousConfirmedOdoKm) <= 0.5
                val remoteIsNewerDistinctManualEdit = !remoteIsStalePreEdit &&
                    remoteMs > pending.editedAtEpochMs + 5_000L &&
                    kotlin.math.abs(remoteConfirmedOdo - pending.lastConfirmedOdoKm) > 0.05
                if (!remoteIsNewerDistinctManualEdit) {
                    val winningMs = maxOf(System.currentTimeMillis(), remoteMs + 1_000L, localMs)
                    val winningIso = Instant.ofEpochMilli(winningMs).toString()
                    val preservedCurrent = roundMoney(maxOf(pending.currentOdoKm, pending.lastConfirmedOdoKm))
                    val preservedConfirmed = roundMoney(pending.lastConfirmedOdoKm)
                    val preservedInitial = roundMoney(
                        pending.initialOdoKm.takeIf { it > 0.0 }
                            ?: existing?.initialOdoKm?.takeIf { it > 0.0 }
                            ?: preservedConfirmed
                    )
                    if (existing != null) {
                        refreshedLocalPendingVehicles.add(
                            existing.copy(
                                initialOdoKm = preservedInitial,
                                currentOdoKm = preservedCurrent,
                                lastConfirmedOdoKm = preservedConfirmed,
                                updatedAt = winningIso,
                            )
                        )
                    } else {
                        val modeRaw = (m["powertrain"] ?: m["fuelmode"]).orEmpty().uppercase()
                        val fuelMode = VehicleFuelMode.entries.firstOrNull { it.name == modeRaw } ?: VehicleFuelMode.GASOLINE
                        val obdProtoRaw = (m["obdprotocol"] ?: m["obdconnectiontype"]).orEmpty().uppercase()
                        val obdType = ObdConnectionType.entries.firstOrNull { it.name == obdProtoRaw } ?: ObdConnectionType.MOCK
                        val ratio = (m["calibrationfactor"] ?: m["odoscaleratio"])?.toDoubleOrNull()?.takeIf { it in 0.5..2.0 } ?: 1.0
                        refreshedLocalPendingVehicles.add(
                            VehicleEntity(
                                id = id,
                                year = m["year"]?.toIntOrNull()?.takeIf { it >= 2020 } ?: year,
                                name = m["name"]?.ifBlank { "รถยนต์" } ?: "รถยนต์",
                                plateNumber = m["platenumber"].orEmpty(),
                                makeModel = m["makemodel"].orEmpty(),
                                fuelMode = fuelMode,
                                initialOdoKm = preservedInitial,
                                currentOdoKm = preservedCurrent,
                                lastConfirmedOdoKm = preservedConfirmed,
                                tankCapacityLiters = roundMoney(m["tankcapacityliters"]?.toDoubleOrNull() ?: 45.0),
                                gaugeTotalTicks = m["gaugetotalticks"]?.toIntOrNull()?.coerceIn(4, 20) ?: 10,
                                gaugeAllowHalfTicks = parseBool(m["gaugeallowhalfticks"], true),
                                odoScaleRatio = ratio,
                                btStereoName = m["btdevicename"].orEmpty(),
                                btStereoMac = m["btstereomac"].orEmpty(),
                                obdConnectionType = obdType,
                                obdAddress = m["obddeviceaddress"].orEmpty(),
                                isActive = true,
                                isPrimary = parseBool(m["isprimary"], false),
                                updatedAt = winningIso,
                            )
                        )
                    }
                    return@mapNotNull null
                } else {
                    clearedPendingIds.add(id)
                }
            }

            // Monotonic progress fallback only applies when timestamps cannot determine who edited last.
            val hasMonotonicProgress = !hasTimestampOrder && existing != null && (
                remoteOdo > existing.currentOdoKm + 0.001 ||
                    remoteConfirmedOdo > existing.lastConfirmedOdoKm + 0.001
                )
            if (shouldKeepLocal(existing?.updatedAt, remoteUpdated, hasMonotonicProgress)) {
                return@mapNotNull null
            }
            val remoteStrictlyNewer = existing != null && remoteMs > 0L && localMs > 0L && remoteMs > localMs
            val modeRaw = (m["powertrain"] ?: m["fuelmode"]).orEmpty().uppercase()
            val fuelMode = VehicleFuelMode.entries.firstOrNull { it.name == modeRaw } ?: existing?.fuelMode ?: VehicleFuelMode.GASOLINE
            val obdProtoRaw = (m["obdprotocol"] ?: m["obdconnectiontype"]).orEmpty().uppercase()
            val obdType = ObdConnectionType.entries.firstOrNull { it.name == obdProtoRaw } ?: existing?.obdConnectionType ?: ObdConnectionType.MOCK
            val currentOdo = m["currentodokm"]?.toDoubleOrNull() ?: existing?.currentOdoKm ?: 0.0
            val remoteConfirmedRaw = m["lastconfirmedodokm"]?.toDoubleOrNull()
            val confirmedOdo = remoteConfirmedRaw ?: if (remoteStrictlyNewer || existing == null) {
                currentOdo
            } else {
                existing.lastConfirmedOdoKm
            }
            val resolvedCurrentOdo = if (remoteStrictlyNewer || existing == null) currentOdo else maxOf(currentOdo, existing.currentOdoKm)
            val resolvedConfirmedOdo = if (remoteStrictlyNewer || existing == null) confirmedOdo else maxOf(confirmedOdo, existing.lastConfirmedOdoKm)
            val remoteInitialOdo = m["initialodokm"]?.toDoubleOrNull()?.takeIf { it > 0.0 }
            val resolvedInitialOdo = when {
                remoteStrictlyNewer && remoteInitialOdo != null -> remoteInitialOdo
                existing != null && existing.initialOdoKm > 0.0 -> existing.initialOdoKm
                remoteInitialOdo != null -> remoteInitialOdo
                else -> resolvedConfirmedOdo
            }
            val ratio = (m["calibrationfactor"] ?: m["odoscaleratio"])?.toDoubleOrNull()?.takeIf { it in 0.5..2.0 }
                ?: existing?.odoScaleRatio ?: 1.0
            VehicleEntity(
                id = id,
                year = m["year"]?.toIntOrNull()?.takeIf { it >= 2020 } ?: year,
                name = m["name"]?.ifBlank { existing?.name ?: "รถยนต์" } ?: "รถยนต์",
                plateNumber = m["platenumber"]?.ifBlank { existing?.plateNumber.orEmpty() } ?: existing?.plateNumber.orEmpty(),
                makeModel = m["makemodel"]?.ifBlank { existing?.makeModel.orEmpty() } ?: existing?.makeModel.orEmpty(),
                fuelMode = fuelMode,
                initialOdoKm = roundMoney(resolvedInitialOdo),
                currentOdoKm = roundMoney(resolvedCurrentOdo),
                lastConfirmedOdoKm = roundMoney(resolvedConfirmedOdo),
                tankCapacityLiters = roundMoney(m["tankcapacityliters"]?.toDoubleOrNull() ?: existing?.tankCapacityLiters ?: 45.0),
                gaugeTotalTicks = m["gaugetotalticks"]?.toIntOrNull()?.coerceIn(4, 20) ?: existing?.gaugeTotalTicks ?: 10,
                gaugeAllowHalfTicks = parseBool(m["gaugeallowhalfticks"], existing?.gaugeAllowHalfTicks ?: true),
                odoScaleRatio = ratio,
                btStereoName = m["btdevicename"]?.ifBlank { existing?.btStereoName.orEmpty() } ?: existing?.btStereoName.orEmpty(),
                btStereoMac = m["btstereomac"]?.ifBlank { existing?.btStereoMac.orEmpty() } ?: existing?.btStereoMac.orEmpty(),
                obdConnectionType = obdType,
                obdAddress = m["obddeviceaddress"]?.ifBlank { existing?.obdAddress.orEmpty() } ?: existing?.obdAddress.orEmpty(),
                isActive = true,
                isPrimary = parseBool(m["isprimary"], existing?.isPrimary ?: false),
                updatedAt = remoteUpdated.ifBlank { existing?.updatedAt ?: nowIso },
            )
        }
        if (remoteVehicles.isNotEmpty()) dao.upsertVehicles(remoteVehicles)
        if (refreshedLocalPendingVehicles.isNotEmpty()) dao.upsertVehicles(refreshedLocalPendingVehicles)
        if (clearedPendingIds.isNotEmpty()) CarHubAutomationPrefs.clearPendingManualOdos(context, clearedPendingIds)
        val currentVehicles = dao.getVehiclesByYear(year)
        val primaryVehicleId = currentVehicles.firstOrNull { it.isPrimary }?.id
            ?: currentVehicles.firstOrNull()?.id.orEmpty()

        // 2. FUEL_LOGS
        val localFuelById = dao.getFuelLogsByYear(year).associateBy { it.id }
        val remoteFuel = parseTableMaps(tabs["FUEL_LOGS"]).mapNotNull { m ->
            val id = m["fuellogid"]?.ifBlank { null } ?: m["id"]?.ifBlank { null } ?: return@mapNotNull null
            val existing = localFuelById[id]
            val remoteUpdated = m["updatedat"].orEmpty()
            if (shouldKeepLocal(existing?.updatedAt, remoteUpdated)) return@mapNotNull null
            val liters = m["liters"]?.toDoubleOrNull() ?: 0.0
            val kwh = m["energykwh"]?.toDoubleOrNull() ?: 0.0
            val units = if (kwh > 0.0) kwh else (if (liters > 0.0) liters else (m["litersorkwh"]?.toDoubleOrNull() ?: 0.0))
            FuelLogEntity(
                id = id,
                vehicleId = m["vehicleid"].orEmpty(),
                year = year,
                date = m["date"].orEmpty().ifBlank { LocalDate.now().toString() },
                odometerKm = roundMoney(m["odokm"]?.toDoubleOrNull() ?: m["odometerkm"]?.toDoubleOrNull() ?: 0.0),
                litersOrKwh = roundMoney(units),
                pricePerUnit = roundMoney(m["priceperunit"]?.toDoubleOrNull() ?: 0.0),
                totalCost = roundMoney(m["totalcost"]?.toDoubleOrNull() ?: 0.0),
                isFullTank = parseBool(m["isfulltank"], true),
                ticksBefore = m["ticksbefore"]?.toDoubleOrNull(),
                ticksAfter = m["ticksafter"]?.toDoubleOrNull(),
                stationName = m["station"] ?: m["stationname"].orEmpty(),
                fuelGrade = m["fuelgrade"]?.ifBlank { "Gasohol 95" } ?: "Gasohol 95",
                note = m["notes"] ?: m["note"].orEmpty(),
                linkedTxRefId = m["externalrefid"] ?: m["linkedtxrefid"].orEmpty(),
                syncStatus = SyncStatus.SYNCED,
                updatedAt = remoteUpdated.ifBlank { existing?.updatedAt ?: nowIso },
            )
        }
        if (remoteFuel.isNotEmpty()) dao.upsertFuelLogs(remoteFuel)

        // 3. TRIP_LOGS (with multi-device overlap deduplication & initial ODO spike pruning)
        val localTripsById = dao.getTripsByYear(year).associateBy { it.id }
        val prunedRemoteSpikeIds = linkedSetOf<String>()
        val recoveredInitialByVeh = mutableMapOf<String, Double>()
        val remoteTrips = parseTableMaps(tabs["TRIP_LOGS"]).mapNotNull { m ->
            val id = m["tripid"]?.ifBlank { null } ?: m["id"]?.ifBlank { null } ?: return@mapNotNull null
            if (id in effectiveDeletedIds) return@mapNotNull null
            val existing = localTripsById[id]
            val remoteUpdated = m["updatedat"].orEmpty()
            val remoteReconciled = parseBool(m["reconciled"] ?: m["isreconciled"], false)
            // Monotonic progress exception: a remote trip reconciled by another device should win
            // even when the remote row has no updatedAt timestamp.
            val hasMonotonicProgress = existing != null && remoteReconciled && !existing.isReconciled
            if (shouldKeepLocal(existing?.updatedAt, remoteUpdated, hasMonotonicProgress)) {
                return@mapNotNull null
            }
            val trigStr = m["triggersource"].orEmpty().lowercase()
            val trig = when (trigStr) {
                "bt_stereo" -> TriggerSource.BT_STEREO
                "obd", "obd_auto" -> TriggerSource.OBD_AUTO
                "android_auto" -> TriggerSource.ANDROID_AUTO
                "head_unit" -> TriggerSource.HEAD_UNIT
                "unlogged_gap", "unlogged_bucket" -> TriggerSource.UNLOGGED_BUCKET
                else -> TriggerSource.MANUAL
            }
            val candidateTrip = TripLogEntity(
                id = id,
                vehicleId = m["vehicleid"].orEmpty(),
                year = year,
                startTime = m["startedat"] ?: m["starttime"].orEmpty(),
                endTime = m["endedat"] ?: m["endtime"].orEmpty(),
                rawGpsKm = roundMoney(m["rawgpskm"]?.toDoubleOrNull() ?: 0.0),
                obdDistanceKm = roundMoney(m["obddistancekm"]?.toDoubleOrNull() ?: 0.0),
                adjustedOdoKm = roundMoney(m["adjustedodokm"]?.toDoubleOrNull() ?: 0.0),
                scaleFactor = m["scalefactor"]?.toDoubleOrNull() ?: 1.0,
                checkpointStart = roundMoney((m["checkpointstartodo"] ?: m["checkpointstart"])?.toDoubleOrNull() ?: 0.0),
                checkpointEnd = roundMoney((m["checkpointendodo"] ?: m["checkpointend"])?.toDoubleOrNull() ?: 0.0),
                triggerSource = trig,
                isReconciled = remoteReconciled,
                isUnloggedBucket = trig == TriggerSource.UNLOGGED_BUCKET,
                note = m["notes"] ?: m["note"].orEmpty(),
                updatedAt = remoteUpdated.ifBlank { existing?.updatedAt ?: nowIso },
            )
            if (com.carhub.app.domain.OdoReconciliationEngine.isInitialOdoBaselineSpike(candidateTrip)) {
                if (candidateTrip.isUnloggedBucket || (candidateTrip.rawGpsKm <= 0.0 && candidateTrip.obdDistanceKm <= 0.0)) {
                    if (candidateTrip.checkpointEnd > 0.0 && candidateTrip.vehicleId.isNotBlank()) {
                        recoveredInitialByVeh.putIfAbsent(candidateTrip.vehicleId, roundMoney(candidateTrip.checkpointEnd))
                    }
                    prunedRemoteSpikeIds.add(candidateTrip.id)
                    return@mapNotNull null
                }
                val baseKm = roundMoney(if (candidateTrip.obdDistanceKm > 0.0) candidateTrip.obdDistanceKm else candidateTrip.rawGpsKm)
                val fixedStart = roundMoney((candidateTrip.checkpointEnd - baseKm).coerceAtLeast(0.0))
                if (fixedStart > 0.0 && candidateTrip.vehicleId.isNotBlank()) {
                    recoveredInitialByVeh.putIfAbsent(candidateTrip.vehicleId, fixedStart)
                }
                return@mapNotNull candidateTrip.copy(
                    adjustedOdoKm = baseKm,
                    scaleFactor = 1.0,
                    checkpointStart = fixedStart,
                )
            }
            candidateTrip
        }
        if (remoteTrips.isNotEmpty()) dao.upsertTrips(remoteTrips)
        if (prunedRemoteSpikeIds.isNotEmpty()) {
            prunedRemoteSpikeIds.forEach { dao.deleteTripById(it) }
            CarHubAutomationPrefs.addDeletedEntityIds(context, prunedRemoteSpikeIds)
        }
        if (recoveredInitialByVeh.isNotEmpty()) {
            val refreshed = dao.getVehiclesByYear(year).mapNotNull { v ->
                val rec = recoveredInitialByVeh[v.id]
                if (v.initialOdoKm <= 0.0 && rec != null && rec > 0.0) {
                    v.copy(initialOdoKm = rec, updatedAt = nowIso)
                } else {
                    null
                }
            }
            if (refreshed.isNotEmpty()) dao.upsertVehicles(refreshed)
        }
        val (_, droppedTripIds) = deduplicateOverlappingTrips(dao.getTripsByYear(year))
        if (droppedTripIds.isNotEmpty()) {
            droppedTripIds.forEach { dao.deleteTripById(it) }
            CarHubAutomationPrefs.addDeletedEntityIds(context, droppedTripIds)
        }

        // 4. MAINTENANCE_SCHEDULES
        val localSchedById = dao.getSchedulesByYear(year).associateBy { it.id }
        val rawSchedRows = tabs["MAINTENANCE_SCHEDULES"]
        val hasValidSchedHeader = rawSchedRows?.firstOrNull()?.any {
            val h = it.trim()
            h.equals("scheduleid", ignoreCase = true) || h.equals("id", ignoreCase = true)
        } == true
        val remoteSchedMaps = parseTableMaps(rawSchedRows)
        val remoteSchedIds = remoteSchedMaps.mapNotNull {
            it["scheduleid"]?.ifBlank { null } ?: it["id"]?.ifBlank { null }
        }.toSet()
        localSchedById.keys.forEach { localId ->
            val deletedByTombstone = localId in effectiveDeletedIds
            // Never delete user-created schedules merely because they were absent from a remote tab.
            // Only explicit tombstones delete user records; legacy auto-preset IDs can still prune on valid headers.
            val legacyPresetRemoved = hasValidSchedHeader &&
                localId !in remoteSchedIds &&
                isLegacyAutoPresetScheduleId(localId)
            if (deletedByTombstone || legacyPresetRemoved) {
                dao.deleteScheduleById(localId)
            }
        }
        val remoteSchedules = remoteSchedMaps.mapNotNull { m ->
            val id = m["scheduleid"]?.ifBlank { null } ?: m["id"]?.ifBlank { null } ?: return@mapNotNull null
            if (id in effectiveDeletedIds) return@mapNotNull null
            val existing = localSchedById[id]
            val remoteUpdated = m["updatedat"].orEmpty()
            if (shouldKeepLocal(existing?.updatedAt, remoteUpdated)) return@mapNotNull null
            val (itemKey, cat) = resolveMaintenanceIdentity(
                rawCategory = m["category"],
                existingItemKey = existing?.itemKey,
                existingCategory = existing?.category,
            )
            val title = m["title"].orEmpty().ifBlank { existing?.title ?: itemKey }
            MaintenanceScheduleEntity(
                id = id,
                vehicleId = m["vehicleid"]?.ifBlank { null } ?: existing?.vehicleId?.ifBlank { null } ?: primaryVehicleId,
                year = year,
                category = cat,
                itemKey = itemKey,
                title = existing?.title ?: title,
                titleTh = title,
                intervalKm = m["intervalkm"]?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: existing?.intervalKm,
                intervalDays = m["intervalmonths"]?.toIntOrNull()?.takeIf { it > 0 }?.let { it * 30 }
                    ?: m["intervaldays"]?.toIntOrNull()?.takeIf { it > 0 }
                    ?: existing?.intervalDays,
                lastDoneOdoKm = roundMoney((m["lastdoneodo"] ?: m["lastdoneodokm"])?.toDoubleOrNull() ?: existing?.lastDoneOdoKm ?: 0.0),
                lastDoneDate = m["lastdonedate"]?.ifBlank { existing?.lastDoneDate.orEmpty() } ?: existing?.lastDoneDate.orEmpty(),
                baselineCost = roundMoney((m["estimatedcost"] ?: m["baselinecost"])?.toDoubleOrNull() ?: existing?.baselineCost ?: 0.0),
                frontPsiTarget = m["frontpsirecorded"]?.toDoubleOrNull() ?: existing?.frontPsiTarget,
                rearPsiTarget = m["rearpsirecorded"]?.toDoubleOrNull() ?: existing?.rearPsiTarget,
                isActive = parseBool(m["isactive"] ?: m["active"], true),
                notes = m["notes"]?.ifBlank { null } ?: existing?.notes.orEmpty(),
                updatedAt = remoteUpdated.ifBlank { existing?.updatedAt ?: nowIso },
            )
        }
        if (remoteSchedules.isNotEmpty()) dao.upsertSchedules(remoteSchedules)

        // 5. MAINTENANCE_LOGS
        val localMaintById = dao.getMaintenanceLogsByYear(year).associateBy { it.id }
        val remoteMaintMaps = parseTableMaps(tabs["MAINTENANCE_LOGS"])
        localMaintById.keys.forEach { localId ->
            // Only delete local maintenance logs on explicit tombstone (never due to missing/empty remote tab).
            if (localId in effectiveDeletedIds) {
                dao.deleteOutboxByEntityId(localId)
                dao.deleteMaintenanceLogById(localId)
            }
        }
        val remoteMaint = remoteMaintMaps.mapNotNull { m ->
            val id = m["maintlogid"]?.ifBlank { null } ?: m["maintenanceid"]?.ifBlank { null } ?: m["id"]?.ifBlank { null } ?: return@mapNotNull null
            if (id in effectiveDeletedIds) return@mapNotNull null
            val existing = localMaintById[id]
            val remoteUpdated = m["updatedat"].orEmpty()
            if (shouldKeepLocal(existing?.updatedAt, remoteUpdated)) return@mapNotNull null
            val (itemKey, resolvedCategory) = resolveMaintenanceIdentity(
                rawCategory = m["category"],
                existingItemKey = existing?.itemKey,
                existingCategory = existing?.category,
            )
            MaintenanceLogEntity(
                id = id,
                vehicleId = m["vehicleid"]?.ifBlank { null } ?: existing?.vehicleId?.ifBlank { null } ?: primaryVehicleId,
                scheduleId = m["scheduleid"]?.ifBlank { null },
                year = year,
                category = resolvedCategory,
                itemKey = itemKey,
                title = m["title"].orEmpty(),
                date = m["date"].orEmpty(),
                odometerKm = roundMoney((m["odokm"] ?: m["odometerkm"])?.toDoubleOrNull() ?: 0.0),
                partsCost = roundMoney(m["partscost"]?.toDoubleOrNull() ?: 0.0),
                laborCost = roundMoney(m["laborcost"]?.toDoubleOrNull() ?: 0.0),
                totalCost = roundMoney(m["totalcost"]?.toDoubleOrNull() ?: 0.0),
                partsPreBought = parseBool(m["partsprebought"], false),
                linkedPartsTxRefId = m["linkedpartstxrefid"].orEmpty(),
                linkedLaborTxRefId = m["linkedlabortxrefid"].orEmpty(),
                workshopName = m["vendor"] ?: m["workshop"] ?: m["workshopname"].orEmpty(),
                note = m["notes"] ?: m["note"].orEmpty(),
                updatedAt = remoteUpdated.ifBlank { existing?.updatedAt ?: nowIso },
            )
        }
        if (remoteMaint.isNotEmpty()) dao.upsertMaintenanceLogs(remoteMaint)

        // 6. PARKING_LOGS (merge concurrent spots & enforce 1 active spot per vehicle)
        val localParkingById = dao.getParkingLogsByYear(year).associateBy { it.id }
        parseTableMaps(tabs["PARKING_LOGS"]).forEach { m ->
            val id = m["parkingid"]?.ifBlank { null } ?: m["id"]?.ifBlank { null } ?: return@forEach
            if (id in effectiveDeletedIds) return@forEach
            val existing = localParkingById[id]
            val remoteUpdated = m["updatedat"].orEmpty()
            if (shouldKeepLocal(existing?.updatedAt, remoteUpdated)) return@forEach
            dao.upsertParkingLog(
                ParkingLogEntity(
                    id = id,
                    vehicleId = m["vehicleid"].orEmpty(),
                    year = year,
                    lat = m["lat"]?.toDoubleOrNull() ?: 0.0,
                    lng = m["lng"]?.toDoubleOrNull() ?: 0.0,
                    floorZonePillar = m["floorzonepillar"]?.ifBlank { m["locationname"].orEmpty() } ?: "",
                    localPhotoPath = m["localphotopath"].orEmpty(),
                    driveUrl = m["driveurl"].orEmpty(),
                    timerMinutes = m["timerminutes"]?.toIntOrNull() ?: 0,
                    parkingFee = roundMoney(m["parkingfee"]?.toDoubleOrNull() ?: 0.0),
                    isActive = parseBool(m["isactive"], false),
                    savedAt = m["parkedat"] ?: m["savedat"] ?: nowIso,
                    updatedAt = remoteUpdated.ifBlank { existing?.updatedAt ?: nowIso },
                )
            )
        }
        val (consolidatedParking, droppedParkingIds) = consolidateParkingLogs(dao.getParkingLogsByYear(year))
        consolidatedParking.forEach { dao.upsertParkingLog(it) }
        if (droppedParkingIds.isNotEmpty()) {
            droppedParkingIds.forEach { dao.deleteParkingById(it) }
            CarHubAutomationPrefs.addDeletedEntityIds(context, droppedParkingIds)
        }

        // 7. TOLLS_OTHER
        val localTollsById = dao.getTollsOtherByYear(year).associateBy { it.id }
        val remoteTolls = parseTableMaps(tabs["TOLLS_OTHER"]).mapNotNull { m ->
            val id = m["tollid"]?.ifBlank { null } ?: m["id"]?.ifBlank { null } ?: return@mapNotNull null
            val existing = localTollsById[id]
            val remoteUpdated = m["updatedat"].orEmpty()
            if (shouldKeepLocal(existing?.updatedAt, remoteUpdated)) return@mapNotNull null
            val catRaw = m["category"].orEmpty().uppercase()
            val cat = TollOtherCategory.entries.firstOrNull { it.name == catRaw } ?: TollOtherCategory.OTHER
            TollsOtherEntity(
                id = id,
                vehicleId = m["vehicleid"].orEmpty(),
                year = year,
                category = cat,
                title = m["title"].orEmpty(),
                amount = roundMoney(m["amount"]?.toDoubleOrNull() ?: 0.0),
                date = m["date"].orEmpty(),
                linkedTxRefId = m["externalrefid"].orEmpty(),
                note = m["notes"].orEmpty(),
                updatedAt = remoteUpdated.ifBlank { existing?.updatedAt ?: nowIso },
            )
        }
        if (remoteTolls.isNotEmpty()) dao.upsertTollsOther(remoteTolls)

        // 8. EMERGENCY_DOCS
        val localDocsById = dao.getEmergencyDocs().associateBy { it.id }
        val remoteDocMaps = parseTableMaps(tabs["EMERGENCY_DOCS"])
        localDocsById.keys.forEach { localId ->
            if (localId in effectiveDeletedIds) {
                dao.deleteEmergencyDocById(localId)
            }
        }
        val remoteDocs = remoteDocMaps.mapNotNull { m ->
            val id = m["docid"]?.ifBlank { null } ?: m["id"]?.ifBlank { null } ?: return@mapNotNull null
            if (id in effectiveDeletedIds) return@mapNotNull null
            val existing = localDocsById[id]
            val remoteUpdated = m["updatedat"].orEmpty()
            if (shouldKeepLocal(existing?.updatedAt, remoteUpdated)) return@mapNotNull null
            val dtRaw = m["doctype"].orEmpty().uppercase()
            val docType = EmergencyDocType.entries.firstOrNull { it.name == dtRaw } ?: EmergencyDocType.OTHER
            EmergencyDocEntity(
                id = id,
                vehicleId = m["vehicleid"].orEmpty(),
                docType = docType,
                title = m["title"].orEmpty(),
                documentNumber = m["policyorlicenseno"] ?: m["documentnumber"].orEmpty(),
                provider = m["providername"] ?: m["provider"].orEmpty(),
                hotlinePhone = m["hotlinephone"].orEmpty(),
                expiryDate = m["expirydate"].orEmpty(),
                note = m["notes"].orEmpty(),
                isPinnedOffline = true,
                updatedAt = remoteUpdated.ifBlank { existing?.updatedAt ?: nowIso },
            )
        }
        if (remoteDocs.isNotEmpty()) dao.upsertEmergencyDocs(remoteDocs)

        // 9. GEOFENCES
        val localGeoById = dao.getAllGeofences().associateBy { it.id }
        val remoteGeoMaps = parseTableMaps(tabs["GEOFENCES"])
        localGeoById.keys.forEach { localId ->
            if (localId in effectiveDeletedIds) {
                dao.deleteGeofenceById(localId)
            }
        }
        val remoteGeos = remoteGeoMaps.mapNotNull { m ->
            val id = m["geofenceid"]?.ifBlank { null } ?: m["id"]?.ifBlank { null } ?: return@mapNotNull null
            if (id in effectiveDeletedIds) return@mapNotNull null
            val existing = localGeoById[id]
            val remoteUpdated = m["updatedat"].orEmpty()
            if (shouldKeepLocal(existing?.updatedAt, remoteUpdated)) return@mapNotNull null
            val kindRaw = (m["kind"] ?: m["labeltype"]).orEmpty().uppercase()
            val labelType = GeofenceLabelType.entries.firstOrNull { it.name == kindRaw } ?: GeofenceLabelType.CUSTOM
            GeofenceEntity(
                id = id,
                name = m["name"].orEmpty().ifBlank { "พื้นที่" },
                labelType = labelType,
                lat = m["lat"]?.toDoubleOrNull() ?: 0.0,
                lng = m["lng"]?.toDoubleOrNull() ?: 0.0,
                radiusMeters = m["radiusmeters"]?.toDoubleOrNull() ?: 150.0,
                suppressParkingNotification = parseBool(
                    m["suppressparkingalert"],
                    labelType != GeofenceLabelType.FREQUENT,
                ),
                isActive = true,
                updatedAt = remoteUpdated.ifBlank { existing?.updatedAt ?: nowIso },
                placeCategory = m["category"] ?: existing?.placeCategory.orEmpty(),
                placeNote = m["note"] ?: existing?.placeNote.orEmpty(),
                osmSubmittedAt = m["osmsubmittedat"] ?: existing?.osmSubmittedAt.orEmpty(),
            )
        }
        if (remoteGeos.isNotEmpty()) dao.upsertGeofences(remoteGeos)

        // 10.DTC_LOGS & OBD_TELEMETRY & HUB_OUTBOX
        val remoteDtcs = parseTableMaps(tabs["DTC_LOGS"]).mapNotNull { m ->
            val id = m["dtcid"]?.ifBlank { null } ?: return@mapNotNull null
            val sev = ObdAlertSeverity.entries.firstOrNull { it.name == m["severity"].orEmpty().uppercase() } ?: ObdAlertSeverity.WARNING
            DtcLogEntity(
                id = id,
                vehicleId = m["vehicleid"].orEmpty(),
                year = year,
                code = m["code"].orEmpty(),
                modeType = "03_CONFIRMED",
                descriptionEn = m["descriptionen"].orEmpty(),
                descriptionTh = m["descriptionth"].orEmpty(),
                severity = sev,
                detectedAt = m["detectedat"].orEmpty().ifBlank { nowIso },
                clearedAt = m["clearedat"]?.ifBlank { null },
                isCleared = m["status"].equals("cleared", ignoreCase = true),
            )
        }
        if (remoteDtcs.isNotEmpty()) dao.upsertDtcLogs(remoteDtcs)

        parseTableMaps(tabs["OBD_TELEMETRY"]).forEach { m ->
            val id = m["telemetryid"]?.ifBlank { null } ?: return@forEach
            dao.insertObdTelemetry(
                ObdTelemetryEntity(
                    id = id,
                    vehicleId = m["vehicleid"].orEmpty(),
                    year = year,
                    timestamp = m["capturedat"].orEmpty().ifBlank { nowIso },
                    pidMask = m["supportedpids"].orEmpty(),
                    rpm = m["rpm"]?.toDoubleOrNull() ?: 0.0,
                    speedKmh = m["speedkmh"]?.toDoubleOrNull() ?: 0.0,
                    coolantTempC = m["coolanttempc"]?.toDoubleOrNull() ?: 0.0,
                    batteryVoltage = roundMoney(m["batteryvoltage"]?.toDoubleOrNull() ?: 0.0),
                    fuelLevelPercent = m["fuellevelpct"]?.toDoubleOrNull(),
                    fuelTicks = null,
                    engineLoadPercent = m["engineloadpct"]?.toDoubleOrNull() ?: 0.0,
                    shortTermFuelTrim = m["shorttermfueltrimpct"]?.toDoubleOrNull() ?: 0.0,
                    longTermFuelTrim = m["longtermfueltrimpct"]?.toDoubleOrNull() ?: 0.0,
                    mafGramsPerSec = m["mafgps"]?.toDoubleOrNull() ?: 0.0,
                    obdOdometerKm = m["obdodokm"]?.toDoubleOrNull(),
                )
            )
        }

        val remoteOutbox = parseTableMaps(tabs["ANALYTICS_HUB_OUTBOX"]).mapNotNull { m ->
            val kind = m["recordkind"].orEmpty().uppercase()
            if (kind.isNotBlank() && kind != "HUB_OUTBOX") return@mapNotNull null
            val refId = m["reforobligationid"]?.ifBlank { null } ?: return@mapNotNull null
            val linkedId = m["linkedentityid"].orEmpty()
            if (linkedId in effectiveDeletedIds) return@mapNotNull null
            val amt = m["amount"]?.toDoubleOrNull() ?: 0.0
            if (amt <= 0.0) return@mapNotNull null
            HubOutboxEntity(
                externalRefId = refId,
                sourceApp = m["sourceapp"]?.ifBlank { "car_hub" } ?: "car_hub",
                sourceYear = m["sourceyear"]?.toIntOrNull() ?: year,
                type = m["typeorconfidence"]?.ifBlank { "expense" } ?: "expense",
                subCategory = m["subcategoryorhint"]?.ifBlank { "รถยนต์" } ?: "รถยนต์",
                amount = roundMoney(amt),
                date = m["dateorduedate"].orEmpty().ifBlank { LocalDate.now().toString() },
                title = m["title"].orEmpty(),
                note = m["noteorremaining"].orEmpty(),
                suggestedWalletId = m["suggestedwalletid"].orEmpty(),
                taxDeductible = parseBool(m["taxdeductible"], false),
                taxCategory = m["taxcategory"].orEmpty(),
                linkedEntityId = m["linkedentityid"].orEmpty(),
                status = m["status"]?.ifBlank { "pending_review" } ?: "pending_review",
                updatedAt = m["updatedat"]?.ifBlank { nowIso } ?: nowIso,
            )
        }
        if (remoteOutbox.isNotEmpty()) dao.upsertHubOutboxBatch(remoteOutbox)
    }

    private fun parseTableMaps(rows: List<List<String>>?): List<Map<String, String>> {
        if (rows == null || rows.size < 2) return emptyList()
        val headers = rows[0].map { it.trim().lowercase() }
        return rows.drop(1).mapNotNull { row ->
            if (row.all { it.isBlank() }) return@mapNotNull null
            val map = HashMap<String, String>(headers.size)
            headers.forEachIndexed { idx, h ->
                if (h.isNotBlank()) {
                    map[h] = row.getOrNull(idx)?.trim().orEmpty()
                }
            }
            map
        }
    }

    private fun parseBool(raw: String?, fallback: Boolean): Boolean {
        if (raw.isNullOrBlank()) return fallback
        return when (raw.trim().lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> fallback
        }
    }

    internal fun parseUpdatedAtEpochMs(raw: String?): Long {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return 0L
        runCatching { return Instant.parse(text).toEpochMilli() }
        runCatching { return LocalDate.parse(text.take(10)).atStartOfDay().toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }
        return 0L
    }

    /**
     * Decides whether an existing local row should be kept (skip the remote row).
     * Uses parsed epoch millis (Last-Write-Wins across all devices) instead of raw string comparison.
     */
    internal fun shouldKeepLocal(
        existingUpdatedAt: String?,
        remoteUpdated: String,
        remoteHasProgress: Boolean = false,
    ): Boolean {
        if (existingUpdatedAt == null) return false
        if (remoteUpdated.isBlank()) return !remoteHasProgress
        val localMs = parseUpdatedAtEpochMs(existingUpdatedAt)
        val remoteMs = parseUpdatedAtEpochMs(remoteUpdated)
        if (localMs == 0L || remoteMs == 0L) {
            return existingUpdatedAt > remoteUpdated
        }
        return localMs > remoteMs
    }

    private fun triggerPriority(source: TriggerSource): Int = when (source) {
        TriggerSource.HEAD_UNIT -> 5
        TriggerSource.OBD_AUTO -> 4
        TriggerSource.ANDROID_AUTO -> 3
        TriggerSource.BT_STEREO -> 2
        TriggerSource.MANUAL -> 1
        TriggerSource.UNLOGGED_BUCKET -> 0
    }

    private fun isTripManuallyEdited(trip: TripLogEntity): Boolean {
        val upd = parseUpdatedAtEpochMs(trip.updatedAt)
        val end = parseUpdatedAtEpochMs(trip.endTime)
        return upd > 0L && end > 0L && upd > end + 120_000L
    }

    private fun choosePreferredTrip(a: TripLogEntity, b: TripLogEntity): TripLogEntity {
        if (a.isReconciled != b.isReconciled) return if (a.isReconciled) a else b
        val aEdited = isTripManuallyEdited(a)
        val bEdited = isTripManuallyEdited(b)
        if (aEdited != bEdited) return if (aEdited) a else b
        if (aEdited && bEdited) {
            val aUpd = parseUpdatedAtEpochMs(a.updatedAt)
            val bUpd = parseUpdatedAtEpochMs(b.updatedAt)
            if (aUpd != bUpd) return if (aUpd > bUpd) a else b
        }
        val aPri = triggerPriority(a.triggerSource)
        val bPri = triggerPriority(b.triggerSource)
        if (aPri != bPri) return if (aPri > bPri) a else b
        if (kotlin.math.abs(a.rawGpsKm - b.rawGpsKm) > 0.05) {
            return if (a.rawGpsKm > b.rawGpsKm) a else b
        }
        return if (parseUpdatedAtEpochMs(a.updatedAt) >= parseUpdatedAtEpochMs(b.updatedAt)) a else b
    }

    /**
     * Deduplicates overlapping trips recorded simultaneously by the car head unit and phone.
     * Policy: Manual edits / reconciled trips always win (Last-Write-Wins); otherwise Head Unit wins.
     */
    internal fun deduplicateOverlappingTrips(trips: List<TripLogEntity>): Pair<List<TripLogEntity>, List<String>> {
        val unlogged = trips.filter { it.triggerSource == TriggerSource.UNLOGGED_BUCKET }
        val normal = trips.filter { it.triggerSource != TriggerSource.UNLOGGED_BUCKET }
        val winners = mutableListOf<TripLogEntity>()
        val droppedIds = mutableListOf<String>()

        normal.groupBy { it.vehicleId }.values.forEach { vehicleTrips ->
            val sorted = vehicleTrips.sortedBy { parseUpdatedAtEpochMs(it.startTime) }
            val keptForVehicle = mutableListOf<TripLogEntity>()
            for (cand in sorted) {
                val candStart = parseUpdatedAtEpochMs(cand.startTime)
                val candEnd = parseUpdatedAtEpochMs(cand.endTime)
                var merged = false
                if (candStart > 0L && candEnd >= candStart) {
                    for (idx in keptForVehicle.indices) {
                        val existing = keptForVehicle[idx]
                        val exStart = parseUpdatedAtEpochMs(existing.startTime)
                        val exEnd = parseUpdatedAtEpochMs(existing.endTime)
                        if (exStart <= 0L || exEnd < exStart) continue
                        val overlapStart = maxOf(candStart, exStart)
                        val overlapEnd = minOf(candEnd, exEnd)
                        val overlapMs = (overlapEnd - overlapStart).coerceAtLeast(0L)
                        val minDur = minOf((candEnd - candStart).coerceAtLeast(1L), (exEnd - exStart).coerceAtLeast(1L))
                        val isOverlap = overlapMs >= (minDur * 0.60) ||
                            (kotlin.math.abs(candStart - exStart) <= 180_000L && kotlin.math.abs(candEnd - exEnd) <= 180_000L)
                        if (isOverlap) {
                            val winner = choosePreferredTrip(existing, cand)
                            val loser = if (winner.id == existing.id) cand else existing
                            keptForVehicle[idx] = winner
                            droppedIds.add(loser.id)
                            merged = true
                            break
                        }
                    }
                }
                if (!merged) keptForVehicle.add(cand)
            }
            winners.addAll(keptForVehicle)
        }
        return (winners + unlogged) to droppedIds.distinct()
    }

    /**
     * Merges duplicate parking spots recorded at the same time/place (e.g. head unit + phone)
     * preserving phone pillar/photo/timer details and ensuring at most 1 active spot per vehicle.
     */
    internal fun consolidateParkingLogs(logs: List<ParkingLogEntity>): Pair<List<ParkingLogEntity>, List<String>> {
        val result = mutableListOf<ParkingLogEntity>()
        val droppedIds = mutableListOf<String>()

        logs.groupBy { it.vehicleId }.values.forEach { vehicleLogs ->
            val sorted = vehicleLogs.sortedByDescending {
                maxOf(parseUpdatedAtEpochMs(it.savedAt), parseUpdatedAtEpochMs(it.updatedAt))
            }
            val mergedList = mutableListOf<ParkingLogEntity>()
            for (cand in sorted) {
                val candTime = parseUpdatedAtEpochMs(cand.savedAt).takeIf { it > 0L } ?: parseUpdatedAtEpochMs(cand.updatedAt)
                var mergedIdx = -1
                for (i in mergedList.indices) {
                    val ex = mergedList[i]
                    val exTime = parseUpdatedAtEpochMs(ex.savedAt).takeIf { it > 0L } ?: parseUpdatedAtEpochMs(ex.updatedAt)
                    val timeClose = candTime > 0L && exTime > 0L && kotlin.math.abs(candTime - exTime) <= 180_000L
                    val distClose = ParkingAndGeofenceEngine.distanceMeters(ex.lat, ex.lng, cand.lat, cand.lng) <= 80.0
                    if (timeClose && distClose) {
                        mergedIdx = i
                        break
                    }
                }
                if (mergedIdx >= 0) {
                    val ex = mergedList[mergedIdx]
                    val exUpd = parseUpdatedAtEpochMs(ex.updatedAt)
                    val candUpd = parseUpdatedAtEpochMs(cand.updatedAt)
                    val newer = if (candUpd > exUpd) cand else ex
                    val older = if (newer.id == ex.id) cand else ex
                    val pickSpecificPillar = listOf(newer.floorZonePillar, older.floorZonePillar)
                        .firstOrNull { it.isNotBlank() && it != "จุดจอด GPS" }
                        ?: newer.floorZonePillar.ifBlank { older.floorZonePillar }
                    mergedList[mergedIdx] = newer.copy(
                        floorZonePillar = pickSpecificPillar,
                        localPhotoPath = newer.localPhotoPath.ifBlank { older.localPhotoPath },
                        driveUrl = newer.driveUrl.ifBlank { older.driveUrl },
                        timerMinutes = if (newer.timerMinutes > 0) newer.timerMinutes else older.timerMinutes,
                        timerExpiresAtMs = newer.timerExpiresAtMs ?: older.timerExpiresAtMs,
                        isActive = newer.isActive || older.isActive,
                    )
                    droppedIds.add(older.id)
                } else {
                    mergedList.add(cand)
                }
            }

            val firstActiveIdx = mergedList.indexOfFirst { it.isActive }
            val normalized = if (firstActiveIdx >= 0) {
                mergedList.mapIndexed { idx, spot ->
                    if (idx != firstActiveIdx && spot.isActive) spot.copy(isActive = false) else spot
                }
            } else {
                mergedList
            }
            result.addAll(normalized)
        }
        return result to droppedIds.distinct()
    }

    private fun maintenanceCategoryFromName(raw: String): MaintenanceCategory? {
        val key = raw.trim().lowercase()
        return when (key) {
            "pm_scheduled", "pm", "fluid" -> MaintenanceCategory.PM_SCHEDULED
            "parts_repair", "parts", "repair", "consumable" -> MaintenanceCategory.PARTS_REPAIR
            "care_cleaning", "care", "tire_psi", "tire_pressure", "car_wash" -> MaintenanceCategory.CARE_CLEANING
            "tax_insurance", "renewal", "insurance", "prb", "road_tax", "tro_inspection", "drivers_license", "car_loan" ->
                MaintenanceCategory.TAX_INSURANCE
            else -> MaintenanceCategory.entries.firstOrNull {
                it.name.equals(raw.trim(), ignoreCase = true) || it.wireValue.equals(key, ignoreCase = true)
            }
        }
    }

    private fun inferMaintenanceCategory(itemKey: String): MaintenanceCategory {
        val key = itemKey.trim().lowercase()
        return when {
            key in setOf(
                "insurance", "prb", "road_tax", "annual_tax", "tro_inspection", "drivers_license", "car_loan", "renewal", "tax_insurance",
            ) -> MaintenanceCategory.TAX_INSURANCE
            key in setOf("tire_pressure", "tire_psi", "car_wash", "care", "care_cleaning") ||
                key.contains("wash") || key.contains("clean") || key.contains("ล้าง") -> MaintenanceCategory.CARE_CLEANING
            key.contains("oil") || key.contains("fluid") || key.contains("coolant") || key.contains("pm") ||
                key.contains("filter") || key.contains("น้ำมัน") -> MaintenanceCategory.PM_SCHEDULED
            else -> MaintenanceCategory.PARTS_REPAIR
        }
    }

    /**
     * Safely restores (itemKey, category) for MaintenanceSchedule/MaintenanceLog rows.
     * When the remote "category" column holds a valid enum name / mapped category we preserve
     * the real itemKey and apply the category; otherwise it is treated as an itemKey and the
     * category is inferred from the key mapping.
     */
    private fun resolveMaintenanceIdentity(
        rawCategory: String?,
        existingItemKey: String?,
        existingCategory: MaintenanceCategory?,
    ): Pair<String, MaintenanceCategory> {
        val raw = rawCategory?.trim().orEmpty()
        if (raw.isBlank()) {
            val key = existingItemKey?.trim().orEmpty().ifBlank { "custom_pm" }
            return key to (existingCategory ?: inferMaintenanceCategory(key))
        }
        val mappedCategory = maintenanceCategoryFromName(raw)
        if (mappedCategory != null) {
            val key = existingItemKey?.trim().orEmpty().ifBlank { raw.lowercase() }
            return key to mappedCategory
        }
        return raw to (existingCategory ?: inferMaintenanceCategory(raw))
    }
}
