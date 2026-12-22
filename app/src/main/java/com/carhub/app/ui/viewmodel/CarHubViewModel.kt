package com.carhub.app.ui.viewmodel

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import androidx.car.app.connection.CarConnection
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Observer
import androidx.lifecycle.viewModelScope
import com.carhub.app.data.local.CarHubDatabase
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
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.SyncStatus
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.UpcomingObligation
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.model.roundMoney
import com.carhub.app.data.remote.CarHubCloudSyncClient
import com.carhub.app.data.remote.CarHubDriveSyncSerializer
import com.carhub.app.data.remote.CarHubGoogleAuthManager
import com.carhub.app.data.remote.CarHubWitnessSyncClient
import com.carhub.app.data.remote.ScannedInsurancePolicy
import com.carhub.app.data.remote.ScannedMaintenanceItem
import com.carhub.app.domain.DtcClearToken
import com.carhub.app.domain.DrivingAnalyticsEngine
import com.carhub.app.domain.DrivingSummaryStats
import com.carhub.app.domain.FuelCalculationResult
import com.carhub.app.domain.FuelConsumptionEngine
import com.carhub.app.domain.FuelioImportResult
import com.carhub.app.domain.FuelioImporter
import com.carhub.app.domain.FrequentPlacesEngine
import com.carhub.app.domain.PlaceCandidate
import com.carhub.app.domain.MaintenanceForecastEngine
import com.carhub.app.domain.MockObdAdapter
import com.carhub.app.domain.ObdConnectionProfile
import com.carhub.app.domain.ObdLiveSnapshot
import com.carhub.app.domain.ObdProtocolEngine
import com.carhub.app.domain.OdoReconciliationEngine
import com.carhub.app.domain.OdoSanityGuard
import com.carhub.app.domain.OdoSanityIssue
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.carhub.app.domain.ScheduleForecast
import com.carhub.app.domain.WitnessAndDvrEngine
import com.carhub.app.domain.WitnessBlockOp
import com.carhub.app.domain.WitnessCase
import com.carhub.app.domain.WitnessCaseStatus
import com.carhub.app.domain.WitnessViolationType
import com.carhub.app.domain.YearlyRolloverManager
import com.carhub.app.service.ActiveDriveSnapshot
import com.carhub.app.service.AndroidAutoStatus
import com.carhub.app.service.CarHubAutomationPrefs
import com.carhub.app.service.CarHubCloudSyncWorker
import com.carhub.app.service.DriveTriggerLauncher
import com.carhub.app.service.HeadUnitDisplayMode
import com.carhub.app.service.HeadUnitRailSide
import com.carhub.app.service.HomeArrivalOdoPrompter
import com.carhub.app.service.LiveDriveBus
import com.carhub.app.service.MaintenanceAlertNotifier
import com.carhub.app.service.PendingHomeOdoPrompt
import com.carhub.app.service.PendingManualVehicleOdo
import com.carhub.app.ui.components.hasLocationPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class CarHubTab(val title: String) {
    DASHBOARD("Dashboard"),
    FUEL("Fuel"),
    MAINTENANCE("Care & Ops"),
    TRIPS_PARKING("Trips & Park"),
    OBD("OBD & DTC"),
    EMERGENCY("Emergency"),
    SETTINGS("Settings"),
}

data class CarHubUiState(
    val activeYear: Int = SeedFixtures.DEMO_YEAR,
    val availableYears: List<Int> = listOf(SeedFixtures.DEMO_YEAR),
    val selectedVehicleId: String = SeedFixtures.DEMO_VEHICLE_ID,
    val vehicles: List<VehicleEntity> = emptyList(),
    val fuelLogs: List<FuelLogEntity> = emptyList(),
    val fuelCalculations: Map<String, FuelCalculationResult> = emptyMap(),
    val tripLogs: List<TripLogEntity> = emptyList(),
    val obdTelemetry: List<ObdTelemetryEntity> = emptyList(),
    val dtcLogs: List<DtcLogEntity> = emptyList(),
    val schedules: List<MaintenanceScheduleEntity> = emptyList(),
    val forecasts: List<ScheduleForecast> = emptyList(),
    val maintenanceLogs: List<MaintenanceLogEntity> = emptyList(),
    val parkingLogs: List<ParkingLogEntity> = emptyList(),
    val tollsOther: List<TollsOtherEntity> = emptyList(),
    val emergencyDocs: List<EmergencyDocEntity> = emptyList(),
    val geofences: List<GeofenceEntity> = emptyList(),
    val hubOutbox: List<HubOutboxEntity> = emptyList(),
    val upcomingObligations: List<UpcomingObligation> = emptyList(),
    val liveEstimatedOdoKm: Double = 0.0,
    val avgKmPerUnit: Double = 0.0,
    val avgCostPerKm: Double = 0.0,
    val liveObdSnapshot: ObdLiveSnapshot? = null,
    val pendingDtcClearToken: DtcClearToken? = null,
    val pendingFuelioImport: FuelioImportResult? = null,
    val lastDriveExportJson: String? = null,
    val lastSanityIssues: List<OdoSanityIssue> = emptyList(),
    val statusBanner: String? = null,
    val androidAutoStatus: AndroidAutoStatus = AndroidAutoStatus.NOT_CONNECTED,
    val activeDrive: ActiveDriveSnapshot = ActiveDriveSnapshot(),
    val autoTripOnBluetooth: Boolean = true,
    val autoTripOnAndroidAuto: Boolean = true,
    val autoParkingOnAndroidAuto: Boolean = true,
    val homeOdoPromptEnabled: Boolean = true,
    val pendingHomeOdoPrompt: PendingHomeOdoPrompt? = null,
    val cloudSpreadsheetId: String = "",
    val cloudGasUrl: String = "",
    val autoCloudSyncEnabled: Boolean = true,
    val lastCloudSyncTime: String = "",
    val isCloudSyncing: Boolean = false,
    val googleSignedIn: Boolean = false,
    val googleAccountEmail: String = "",
    val googleAccountName: String = "",
    val isGoogleAuthBusy: Boolean = false,
    val themeMode: String = "system",
    val headUnitDisplayMode: HeadUnitDisplayMode = HeadUnitDisplayMode.AUTO,
    val headUnitRailSide: HeadUnitRailSide = HeadUnitRailSide.RIGHT,
    val avoidRightEdgeOverlays: Boolean = true,
    val keepScreenOnInCar: Boolean = true,
    val autoTripOnHeadUnitBoot: Boolean = true,
    val autoCaptureTollNotifications: Boolean = false,
    val drivingSummary: DrivingSummaryStats = DrivingSummaryStats(),
    val witnessCases: List<WitnessCase> = emptyList(),
    val witnessHeadHash: String = "",
    val witnessBlockCount: Int = 0,
    val isWitnessSyncing: Boolean = false,
    val dvrFolderUri: String = "",
    val headUnitLanHost: String = "",
    val localLanIps: List<String> = emptyList(),
    /** Saved FREQUENT places ranked by real visit count (place, visits). */
    val frequentPlaces: List<Pair<GeofenceEntity, Int>> = emptyList(),
    /** Auto-detected repeated parking spots waiting for the driver to confirm & name. */
    val placeCandidates: List<PlaceCandidate> = emptyList(),
) {
    val activeVehicle: VehicleEntity?
        get() = vehicles.firstOrNull { it.id == selectedVehicleId } ?: vehicles.firstOrNull()

    val hasDemoData: Boolean
        get() = vehicles.any { SeedFixtures.isDemoId(it.id) } ||
            geofences.any { SeedFixtures.isDemoId(it.id) } ||
            emergencyDocs.any { SeedFixtures.isDemoId(it.id) }
}

private data class TransientState(
    val selectedVehicleId: String = SeedFixtures.DEMO_VEHICLE_ID,
    val liveObdSnapshot: ObdLiveSnapshot? = null,
    val pendingDtcClearToken: DtcClearToken? = null,
    val pendingFuelioImport: FuelioImportResult? = null,
    val lastDriveExportJson: String? = null,
    val lastSanityIssues: List<OdoSanityIssue> = emptyList(),
    val statusBanner: String? = null,
    val autoTripOnBluetooth: Boolean = true,
    val autoTripOnAndroidAuto: Boolean = true,
    val autoParkingOnAndroidAuto: Boolean = true,
    val homeOdoPromptEnabled: Boolean = true,
    val cloudSpreadsheetId: String = "",
    val cloudGasUrl: String = "",
    val autoCloudSyncEnabled: Boolean = true,
    val lastCloudSyncTime: String = "",
    val isCloudSyncing: Boolean = false,
    val googleSignedIn: Boolean = false,
    val googleAccountEmail: String = "",
    val googleAccountName: String = "",
    val isGoogleAuthBusy: Boolean = false,
    val themeMode: String = "system",
    val headUnitDisplayMode: HeadUnitDisplayMode = HeadUnitDisplayMode.AUTO,
    val headUnitRailSide: HeadUnitRailSide = HeadUnitRailSide.RIGHT,
    val avoidRightEdgeOverlays: Boolean = true,
    val keepScreenOnInCar: Boolean = true,
    val autoTripOnHeadUnitBoot: Boolean = true,
    val autoCaptureTollNotifications: Boolean = false,
    val witnessCases: List<WitnessCase> = emptyList(),
    val witnessHeadHash: String = "",
    val witnessBlockCount: Int = 0,
    val isWitnessSyncing: Boolean = false,
    val dvrFolderUri: String = "",
    val headUnitLanHost: String = "",
    val localLanIps: List<String> = emptyList(),
    val dismissedPlaceKeys: Set<String> = emptySet(),
)

private data class AutomationBundle(
    val aaStatus: AndroidAutoStatus,
    val activeDrive: ActiveDriveSnapshot,
    val pendingHomePrompt: PendingHomeOdoPrompt?,
)

@OptIn(ExperimentalCoroutinesApi::class)
class CarHubViewModel(application: Application) : AndroidViewModel(application) {

    private val db = CarHubDatabase.getInstance(application)
    private val dao = db.carHubDao()
    private val activeYearFlow = MutableStateFlow(SeedFixtures.DEMO_YEAR)
    private val transientFlow = MutableStateFlow(
        TransientState(
            autoTripOnBluetooth = CarHubAutomationPrefs.isAutoTripOnBluetooth(application),
            autoTripOnAndroidAuto = CarHubAutomationPrefs.isAutoTripOnAndroidAuto(application),
            autoParkingOnAndroidAuto = CarHubAutomationPrefs.isAutoParkingOnAndroidAuto(application),
            homeOdoPromptEnabled = CarHubAutomationPrefs.isHomeOdoPromptEnabled(application),
            cloudSpreadsheetId = CarHubAutomationPrefs.getSpreadsheetId(application),
            cloudGasUrl = CarHubAutomationPrefs.getGasUrl(application),
            autoCloudSyncEnabled = CarHubAutomationPrefs.isAutoCloudSyncEnabled(application),
            lastCloudSyncTime = CarHubAutomationPrefs.getLastCloudSyncTime(application),
            googleSignedIn = CarHubAutomationPrefs.isGoogleSignedIn(application),
            googleAccountEmail = CarHubAutomationPrefs.getGoogleAccountEmail(application),
            googleAccountName = CarHubAutomationPrefs.getGoogleAccountName(application),
            themeMode = CarHubAutomationPrefs.getThemeMode(application),
            headUnitDisplayMode = CarHubAutomationPrefs.getHeadUnitDisplayMode(application),
            headUnitRailSide = CarHubAutomationPrefs.getHeadUnitRailSide(application),
            avoidRightEdgeOverlays = CarHubAutomationPrefs.isAvoidRightEdgeOverlays(application),
            keepScreenOnInCar = CarHubAutomationPrefs.isKeepScreenOnInCar(application),
            autoTripOnHeadUnitBoot = CarHubAutomationPrefs.isAutoTripOnHeadUnitBoot(application),
            autoCaptureTollNotifications = CarHubAutomationPrefs.isAutoCaptureTollNotificationsEnabled(application),
            dvrFolderUri = CarHubAutomationPrefs.getDvrFolderTreeUri(application),
            headUnitLanHost = CarHubAutomationPrefs.getHeadUnitLanHost(application),
            dismissedPlaceKeys = CarHubAutomationPrefs.getDismissedPlaceCandidateKeys(application),
        )
    )
    private val mockObdAdapter = MockObdAdapter()

    private val carConnectionLiveData = CarConnection(application).type
    private var lastCarConnectionType: Int? = null
    private val carConnectionObserver = Observer<Int> { connType ->
        val nextStatus = when (connType) {
            CarConnection.CONNECTION_TYPE_PROJECTION -> AndroidAutoStatus.PROJECTION
            CarConnection.CONNECTION_TYPE_NATIVE -> AndroidAutoStatus.NATIVE
            else -> AndroidAutoStatus.NOT_CONNECTED
        }
        LiveDriveBus.androidAutoStatus.value = nextStatus

        val prev = lastCarConnectionType
        lastCarConnectionType = connType
        val isNowConnected = nextStatus != AndroidAutoStatus.NOT_CONNECTED
        val wasConnected = prev == CarConnection.CONNECTION_TYPE_PROJECTION || prev == CarConnection.CONNECTION_TYPE_NATIVE

        val appCtx = getApplication<Application>()
        if (isNowConnected && !wasConnected) {
            if (CarHubAutomationPrefs.isAutoTripOnAndroidAuto(appCtx) && !LiveDriveBus.activeDrive.value.isRecording) {
                DriveTriggerLauncher.startTripForTrigger(
                    context = appCtx,
                    vehicleId = uiState.value.activeVehicle?.id,
                    triggerSource = TriggerSource.ANDROID_AUTO,
                )
            }
        } else if (!isNowConnected && wasConnected) {
            DriveTriggerLauncher.endTripForTrigger(
                context = appCtx,
                vehicleId = uiState.value.activeVehicle?.id,
                triggerSource = TriggerSource.ANDROID_AUTO,
                saveParking = CarHubAutomationPrefs.isAutoParkingOnAndroidAuto(appCtx),
            )
        }
    }

    init {
        LiveDriveBus.pendingHomeOdoPrompt.value = CarHubAutomationPrefs.getPendingHomeOdoPrompt(application)
        runCatching { carConnectionLiveData.observeForever(carConnectionObserver) }
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            CarHubWitnessSyncClient.startLanPeerServerIfNeeded(appCtx)
            val initLedger = WitnessAndDvrEngine.loadLedger(appCtx)
            transientFlow.value = transientFlow.value.copy(
                witnessCases = initLedger.cases,
                witnessHeadHash = initLedger.headBlockHash,
                witnessBlockCount = initLedger.blocks.size,
                localLanIps = CarHubWitnessSyncClient.getLocalLanIpAddresses(),
            )
            if (!CarHubAutomationPrefs.isDemoSeeded(appCtx)) {
                SeedFixtures.seedIfEmpty(dao)
                CarHubAutomationPrefs.markDemoSeeded(appCtx)
            }
            val years = dao.getAvailableYears()
            if (years.isNotEmpty() && activeYearFlow.value !in years) {
                activeYearFlow.value = years.first()
            }
            restorePendingManualOdosIfNeeded(activeYearFlow.value)
            healLegacyInitialOdoSpikes(activeYearFlow.value)
            if (CarHubAutomationPrefs.isAutoCloudSyncEnabled(appCtx) &&
                (CarHubAutomationPrefs.isGoogleSignedIn(appCtx) ||
                    CarHubAutomationPrefs.getGasUrl(appCtx).isNotBlank() ||
                    CarHubAutomationPrefs.getSpreadsheetId(appCtx).isNotBlank())
            ) {
                val res = CarHubCloudSyncClient.syncBidirectional(appCtx, dao, activeYearFlow.value)
                if (res.ok) db.flushWalCheckpoint()
                val syncedWitness = runCatching { CarHubWitnessSyncClient.syncViaGoogleDrive(appCtx) }.getOrNull()
                if (res.ok || syncedWitness != null) {
                    val vehicles = dao.getVehiclesByYear(activeYearFlow.value)
                    val preferredId = vehicles.firstOrNull { it.isPrimary }?.id ?: vehicles.firstOrNull()?.id.orEmpty()
                    transientFlow.value = transientFlow.value.copy(
                        selectedVehicleId = if (SeedFixtures.isDemoId(transientFlow.value.selectedVehicleId) && preferredId.isNotBlank()) {
                            preferredId
                        } else {
                            transientFlow.value.selectedVehicleId
                        },
                        cloudSpreadsheetId = CarHubAutomationPrefs.getSpreadsheetId(appCtx),
                        cloudGasUrl = CarHubAutomationPrefs.getGasUrl(appCtx),
                        lastCloudSyncTime = CarHubAutomationPrefs.getLastCloudSyncTime(appCtx),
                        googleSignedIn = CarHubAutomationPrefs.isGoogleSignedIn(appCtx),
                        witnessCases = syncedWitness?.cases ?: transientFlow.value.witnessCases,
                        witnessHeadHash = syncedWitness?.headBlockHash ?: transientFlow.value.witnessHeadHash,
                        witnessBlockCount = syncedWitness?.blocks?.size ?: transientFlow.value.witnessBlockCount,
                    )
                }
            }
            triggerPmAlertCheckForYear(activeYearFlow.value)
        }
    }

    private suspend fun persistManualVehicleOdo(
        previousConfirmedOdoKm: Double,
        updatedVehicle: VehicleEntity,
    ) {
        val appCtx = getApplication<Application>()
        dao.upsertVehicle(updatedVehicle)
        db.flushWalCheckpoint()
        val nowMs = CarHubCloudSyncClient.parseUpdatedAtEpochMs(updatedVehicle.updatedAt)
            .takeIf { it > 0L } ?: System.currentTimeMillis()
        CarHubAutomationPrefs.savePendingManualOdo(
            appCtx,
            PendingManualVehicleOdo(
                vehicleId = updatedVehicle.id,
                year = updatedVehicle.year,
                previousConfirmedOdoKm = roundMoney(previousConfirmedOdoKm),
                initialOdoKm = roundMoney(updatedVehicle.initialOdoKm),
                currentOdoKm = roundMoney(updatedVehicle.currentOdoKm),
                lastConfirmedOdoKm = roundMoney(updatedVehicle.lastConfirmedOdoKm),
                editedAtIso = updatedVehicle.updatedAt,
                editedAtEpochMs = nowMs,
            ),
        )
        CarHubAutomationPrefs.setActiveTripCheckpoint(appCtx, null)
        val live = LiveDriveBus.activeDrive.value
        if (live.isRecording && live.vehicleId == updatedVehicle.id) {
            LiveDriveBus.resetActiveSessionBaseline(updatedVehicle.lastConfirmedOdoKm, updatedVehicle.updatedAt)
        }
        CarHubCloudSyncWorker.enqueueOnNetwork(appCtx, updatedVehicle.year)
    }

    private suspend fun restorePendingManualOdosIfNeeded(year: Int) {
        val appCtx = getApplication<Application>()
        val pendingMap = CarHubAutomationPrefs.getPendingManualOdos(appCtx)
        if (pendingMap.isEmpty()) return
        val localVehicles = dao.getVehiclesByYear(year).associateBy { it.id }
        var restoredAny = false
        pendingMap.values.filter { it.year == year }.forEach { pending ->
            val current = localVehicles[pending.vehicleId] ?: return@forEach
            val curMs = CarHubCloudSyncClient.parseUpdatedAtEpochMs(current.updatedAt)
            if (curMs < pending.editedAtEpochMs ||
                kotlin.math.abs(current.lastConfirmedOdoKm - pending.lastConfirmedOdoKm) > 0.01 ||
                kotlin.math.abs(current.currentOdoKm - pending.currentOdoKm) > 0.01
            ) {
                dao.upsertVehicle(
                    current.copy(
                        initialOdoKm = roundMoney(pending.initialOdoKm),
                        currentOdoKm = roundMoney(pending.currentOdoKm),
                        lastConfirmedOdoKm = roundMoney(pending.lastConfirmedOdoKm),
                        updatedAt = pending.editedAtIso.ifBlank { current.updatedAt },
                    )
                )
                restoredAny = true
            }
        }
        if (restoredAny) {
            db.flushWalCheckpoint()
        }
    }

    private suspend fun healLegacyInitialOdoSpikes(year: Int) {
        val appCtx = getApplication<Application>()
        val vehicles = dao.getVehiclesByYear(year).associateBy { it.id }.toMutableMap()
        val trips = dao.getTripsByYear(year)
        val deletedSpikeIds = linkedSetOf<String>()
        val updatedVehicles = linkedMapOf<String, VehicleEntity>()
        val updatedTrips = mutableListOf<TripLogEntity>()
        val nowIso = Instant.now().toString()

        for (trip in trips) {
            if (!OdoReconciliationEngine.isInitialOdoBaselineSpike(trip)) continue
            val veh = vehicles[trip.vehicleId]
            if (trip.isUnloggedBucket || (trip.rawGpsKm <= 0.0 && trip.obdDistanceKm <= 0.0)) {
                if (veh != null && veh.initialOdoKm <= 0.0 && trip.checkpointEnd > 0.0) {
                    val patched = veh.copy(initialOdoKm = roundMoney(trip.checkpointEnd), updatedAt = nowIso)
                    vehicles[veh.id] = patched
                    updatedVehicles[veh.id] = patched
                }
                dao.deleteTripById(trip.id)
                deletedSpikeIds.add(trip.id)
            } else {
                val baseKm = roundMoney(if (trip.obdDistanceKm > 0.0) trip.obdDistanceKm else trip.rawGpsKm)
                val fixedStart = roundMoney((trip.checkpointEnd - baseKm).coerceAtLeast(0.0))
                if (veh != null && veh.initialOdoKm <= 0.0 && fixedStart > 0.0) {
                    val patched = veh.copy(initialOdoKm = fixedStart, updatedAt = nowIso)
                    vehicles[veh.id] = patched
                    updatedVehicles[veh.id] = patched
                }
                updatedTrips.add(
                    trip.copy(
                        adjustedOdoKm = baseKm,
                        scaleFactor = 1.0,
                        checkpointStart = fixedStart,
                        updatedAt = nowIso,
                    )
                )
            }
        }
        if (updatedVehicles.isNotEmpty()) {
            dao.upsertVehicles(updatedVehicles.values.toList())
        }
        if (updatedTrips.isNotEmpty()) {
            dao.upsertTrips(updatedTrips)
        }
        if (deletedSpikeIds.isNotEmpty()) {
            CarHubAutomationPrefs.addDeletedEntityIds(appCtx, deletedSpikeIds)
        }
    }

    private suspend fun triggerPmAlertCheckForYear(year: Int) {
        val appCtx = getApplication<Application>()
        val vehicles = dao.getVehiclesByYear(year)
        val primary = vehicles.firstOrNull { it.isPrimary } ?: vehicles.firstOrNull() ?: return
        val schedules = dao.getSchedulesByYear(year).filter { it.vehicleId == primary.id && it.isActive }
        if (schedules.isEmpty()) return
        val trips = dao.getTripsByYear(year).filter { it.vehicleId == primary.id }
        val pendingKm = trips.filter { !it.isReconciled }.sumOf { it.adjustedOdoKm }
        val liveOdo = MaintenanceForecastEngine.computeLiveEstimatedOdo(primary.lastConfirmedOdoKm, pendingKm)
        val logs = dao.getMaintenanceLogsByYear(year).filter { it.vehicleId == primary.id }
        val forecasts = MaintenanceForecastEngine.evaluateSchedules(schedules, logs, liveOdo, LocalDate.now().toString())
        MaintenanceAlertNotifier.checkAndNotify(appCtx, forecasts, primary.name)
    }

    override fun onCleared() {
        runCatching { carConnectionLiveData.removeObserver(carConnectionObserver) }
        super.onCleared()
    }

    private val yearScopedBase = activeYearFlow.flatMapLatest { year ->
        combine(
            dao.observeVehiclesByYear(year),
            dao.observeFuelLogsByYear(year),
            dao.observeTripsByYear(year),
            dao.observeSchedulesByYear(year),
            dao.observeMaintenanceLogsByYear(year),
        ) { vehicles, fuels, trips, schedules, maintLogs ->
            YearBundleA(year, vehicles, fuels, trips, schedules, maintLogs)
        }
    }

    private val yearScopedExtras = activeYearFlow.flatMapLatest { year ->
        combine(
            dao.observeObdTelemetryByYear(year),
            dao.observeDtcLogsByYear(year),
            dao.observeParkingLogsByYear(year),
            dao.observeTollsOtherByYear(year),
            dao.observeHubOutboxByYear(year),
        ) { obd, dtc, parking, tolls, outbox ->
            YearBundleB(obd, dtc, parking, tolls, outbox)
        }
    }

    private val globalData = combine(
        dao.observeAvailableYears(),
        dao.observeEmergencyDocs(),
        dao.observeGeofences(),
    ) { years, docs, fences ->
        Triple(years, docs, fences)
    }

    private val automationFlow = combine(
        LiveDriveBus.androidAutoStatus,
        LiveDriveBus.activeDrive,
        LiveDriveBus.pendingHomeOdoPrompt,
    ) { aaStatus, activeDrive, homePrompt ->
        AutomationBundle(aaStatus, activeDrive, homePrompt)
    }

    val uiState: StateFlow<CarHubUiState> = combine(
        yearScopedBase,
        yearScopedExtras,
        globalData,
        transientFlow,
        automationFlow,
    ) { a, b, global, tr, auto ->
        val aaStatus = auto.aaStatus
        val driveSnap = auto.activeDrive
        val vehicle = a.vehicles.firstOrNull { it.id == tr.selectedVehicleId }
            ?: a.vehicles.firstOrNull { it.isPrimary }
            ?: a.vehicles.firstOrNull()
        val vId = vehicle?.id ?: tr.selectedVehicleId

        val vFuelLogs = a.fuelLogs.filter { it.vehicleId == vId }
        val fuelEvalList = if (vehicle != null) {
            FuelConsumptionEngine.evaluateLogs(
                logs = vFuelLogs,
                fuelMode = vehicle.fuelMode,
                tankCapacityLiters = vehicle.tankCapacityLiters,
                gaugeTotalTicks = vehicle.gaugeTotalTicks,
            )
        } else {
            emptyList()
        }
        val fuelCalcMap = fuelEvalList.associateBy { it.logId }
        val validKmUnits = fuelEvalList.mapNotNull { it.kmPerUnit }
        val avgKmPerUnit = if (validKmUnits.isNotEmpty()) roundMoney(validKmUnits.average()) else 0.0

        val vTrips = a.trips.filter { it.vehicleId == vId }
        val activeEstimatedKm = if (driveSnap.isRecording && driveSnap.vehicleId == vId) driveSnap.estimatedOdoKmDelta else 0.0
        val pendingTripsKm = vTrips.filter { !it.isReconciled }.sumOf { it.adjustedOdoKm } + activeEstimatedKm
        val liveOdo = MaintenanceForecastEngine.computeLiveEstimatedOdo(
            lastConfirmedOdoKm = vehicle?.lastConfirmedOdoKm ?: 0.0,
            pendingTripsKm = pendingTripsKm,
        )

        val vMaintLogs = a.maintLogs.filter { it.vehicleId == vId }
        val vTolls = b.tolls.filter { it.vehicleId == vId }
        val earliestFuelOdo = vFuelLogs.mapNotNull { it.odometerKm.takeIf { odo -> odo > 0.0 } }.minOrNull()
        val effectiveInitialOdo = vehicle?.resolvedInitialOdoKm(earliestFuelOdo) ?: 0.0
        val validTrips = vTrips.filterNot(OdoReconciliationEngine::isInitialOdoBaselineSpike)
        val totalSpend = vFuelLogs.sumOf { it.totalCost } + vMaintLogs.sumOf { it.totalCost } + vTolls.sumOf { it.amount }
        val drivenSinceInitial = if (vehicle != null && effectiveInitialOdo > 0.0) {
            (liveOdo - effectiveInitialOdo).coerceAtLeast(0.0)
        } else {
            0.0
        }
        val tripsDrivenKm = validTrips.sumOf { it.adjustedOdoKm } + activeEstimatedKm
        val totalDrivenKm = maxOf(drivenSinceInitial, tripsDrivenKm)
        val avgCostPerKm = if (totalDrivenKm > 0.0) roundMoney(totalSpend / totalDrivenKm) else 0.0

        val vSchedules = a.schedules.filter { it.vehicleId == vId }
        val todayIso = LocalDate.now().toString()
        val forecasts = MaintenanceForecastEngine.evaluateSchedules(
            schedules = vSchedules,
            historyLogs = vMaintLogs,
            liveEstimatedOdoKm = liveOdo,
            todayIso = todayIso,
        )
        val obligations = MaintenanceForecastEngine.buildUpcomingObligations(
            forecasts = forecasts,
            horizonDays = 90L,
            updatedAt = Instant.now().toString(),
        )
        val activeTripKm = if (driveSnap.isRecording && driveSnap.vehicleId == vId) driveSnap.rawGpsKm else 0.0
        val drivingSummary = DrivingAnalyticsEngine.computeSummary(
            trips = validTrips,
            fuelLogs = vFuelLogs,
            activeTripKm = activeTripKm,
            today = LocalDate.now(),
            initialOdoKm = effectiveInitialOdo,
        )

        CarHubUiState(
            activeYear = a.year,
            availableYears = global.first.ifEmpty { listOf(a.year) },
            selectedVehicleId = vId,
            vehicles = a.vehicles,
            fuelLogs = vFuelLogs,
            fuelCalculations = fuelCalcMap,
            tripLogs = vTrips,
            obdTelemetry = b.obd.filter { it.vehicleId == vId },
            dtcLogs = b.dtc.filter { it.vehicleId == vId },
            schedules = vSchedules,
            forecasts = forecasts,
            maintenanceLogs = vMaintLogs,
            parkingLogs = b.parking.filter { it.vehicleId == vId },
            tollsOther = vTolls,
            emergencyDocs = global.second,
            geofences = global.third,
            hubOutbox = b.outbox,
            upcomingObligations = obligations,
            liveEstimatedOdoKm = liveOdo,
            avgKmPerUnit = avgKmPerUnit,
            avgCostPerKm = avgCostPerKm,
            liveObdSnapshot = tr.liveObdSnapshot,
            pendingDtcClearToken = tr.pendingDtcClearToken,
            pendingFuelioImport = tr.pendingFuelioImport,
            lastDriveExportJson = tr.lastDriveExportJson,
            lastSanityIssues = tr.lastSanityIssues,
            statusBanner = tr.statusBanner,
            androidAutoStatus = aaStatus,
            activeDrive = driveSnap,
            autoTripOnBluetooth = tr.autoTripOnBluetooth,
            autoTripOnAndroidAuto = tr.autoTripOnAndroidAuto,
            autoParkingOnAndroidAuto = tr.autoParkingOnAndroidAuto,
            homeOdoPromptEnabled = tr.homeOdoPromptEnabled,
            pendingHomeOdoPrompt = auto.pendingHomePrompt,
            cloudSpreadsheetId = tr.cloudSpreadsheetId,
            cloudGasUrl = tr.cloudGasUrl,
            autoCloudSyncEnabled = tr.autoCloudSyncEnabled,
            lastCloudSyncTime = tr.lastCloudSyncTime,
            isCloudSyncing = tr.isCloudSyncing,
            googleSignedIn = tr.googleSignedIn,
            googleAccountEmail = tr.googleAccountEmail,
            googleAccountName = tr.googleAccountName,
            isGoogleAuthBusy = tr.isGoogleAuthBusy,
            themeMode = tr.themeMode,
            headUnitDisplayMode = tr.headUnitDisplayMode,
            headUnitRailSide = tr.headUnitRailSide,
            avoidRightEdgeOverlays = tr.avoidRightEdgeOverlays,
            keepScreenOnInCar = tr.keepScreenOnInCar,
            autoTripOnHeadUnitBoot = tr.autoTripOnHeadUnitBoot,
            autoCaptureTollNotifications = tr.autoCaptureTollNotifications,
            drivingSummary = drivingSummary,
            witnessCases = tr.witnessCases,
            witnessHeadHash = tr.witnessHeadHash,
            witnessBlockCount = tr.witnessBlockCount,
            isWitnessSyncing = tr.isWitnessSyncing,
            dvrFolderUri = tr.dvrFolderUri,
            headUnitLanHost = tr.headUnitLanHost,
            localLanIps = tr.localLanIps,
            frequentPlaces = FrequentPlacesEngine.rankPlaces(global.third, b.parking),
            placeCandidates = FrequentPlacesEngine.detectCandidates(
                parkingLogs = b.parking,
                places = global.third,
                dismissedKeys = tr.dismissedPlaceKeys,
            ),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = CarHubUiState(),
    )

    fun selectYear(year: Int) {
        activeYearFlow.value = year
    }

    fun selectVehicle(vehicleId: String) {
        transientFlow.value = transientFlow.value.copy(selectedVehicleId = vehicleId)
    }

    fun dismissBanner() {
        transientFlow.value = transientFlow.value.copy(statusBanner = null)
    }

    fun addFuelLog(
        date: String,
        odometerKm: Double,
        totalCost: Double,
        pricePerUnit: Double,
        isFullTank: Boolean,
        ticksBefore: Double?,
        ticksAfter: Double?,
        stationName: String,
        fuelGrade: String,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            val cleanTotalCost = roundMoney(totalCost)
            val cleanPrice = roundMoney(pricePerUnit)
            val computedUnits = FuelConsumptionEngine.computeUnitsFromAmount(cleanTotalCost, cleanPrice)
            if (cleanTotalCost <= 0.0 || cleanPrice <= 0.0 || computedUnits <= 0.0) return@launch

            val nowIso = Instant.now().toString()
            val logId = "fuel_${UUID.randomUUID().toString().take(8)}"
            val refId = "car_fuel_${state.activeYear}_$logId"

            val snappedBefore = ticksBefore?.let { FuelConsumptionEngine.snapTicks(it, vehicle.gaugeTotalTicks, vehicle.gaugeAllowHalfTicks) }
            val snappedAfter = ticksAfter?.let { FuelConsumptionEngine.snapTicks(it, vehicle.gaugeTotalTicks, vehicle.gaugeAllowHalfTicks) }

            val candidate = FuelLogEntity(
                id = logId,
                vehicleId = vehicle.id,
                year = state.activeYear,
                date = date,
                odometerKm = roundMoney(odometerKm),
                litersOrKwh = computedUnits,
                pricePerUnit = cleanPrice,
                totalCost = cleanTotalCost,
                isFullTank = isFullTank,
                ticksBefore = snappedBefore,
                ticksAfter = snappedAfter,
                stationName = stationName,
                fuelGrade = fuelGrade,
                linkedTxRefId = refId,
                syncStatus = SyncStatus.PENDING_SYNC,
                updatedAt = nowIso,
            )

            val evals = FuelConsumptionEngine.evaluateLogs(
                logs = state.fuelLogs + candidate,
                fuelMode = vehicle.fuelMode,
                tankCapacityLiters = vehicle.tankCapacityLiters,
                gaugeTotalTicks = vehicle.gaugeTotalTicks,
            )
            val myEval = evals.firstOrNull { it.logId == logId }

            val baselineForSanity = if (vehicle.lastConfirmedOdoKm > 0.0) vehicle.lastConfirmedOdoKm else odometerKm
            val issues = OdoSanityGuard.validate(
                lastOdoKm = baselineForSanity,
                newOdoKm = odometerKm,
                fuelMode = vehicle.fuelMode,
                kmPerUnit = myEval?.kmPerUnit,
            )

            val finalLog = candidate.copy(
                computedKmPerUnit = myEval?.kmPerUnit,
                costPerKm = myEval?.costPerKm,
                sanityWarning = issues.joinToString("; ") { it.message }.ifBlank { null },
            )
            dao.upsertFuelLog(finalLog)

            // Reconcile pending trips & calibrate GPS-to-ODO ratio when ODO moves forward cleanly
            if (odometerKm > vehicle.lastConfirmedOdoKm) {
                val pending = dao.getPendingTrips(state.activeYear, vehicle.id)
                val rec = OdoReconciliationEngine.reconcile(
                    vehicleId = vehicle.id,
                    year = state.activeYear,
                    lastConfirmedOdoKm = vehicle.lastConfirmedOdoKm,
                    newConfirmedOdoKm = odometerKm,
                    pendingTrips = pending,
                    fuelMode = vehicle.fuelMode,
                    kmPerUnit = myEval?.kmPerUnit,
                    timestampIso = nowIso,
                )
                if (rec.reconciledTrips.isNotEmpty()) {
                    dao.upsertTrips(rec.reconciledTrips)
                }
                val newRatio = OdoReconciliationEngine.computeCalibratedOdoRatio(
                    previousRatio = vehicle.odoScaleRatio,
                    segmentScaleFactor = rec.scaleFactor,
                    sumRawGpsKm = rec.sumRawTripKm,
                )
                val resolvedInitialOdo = rec.inferredInitialOdoKm
                    ?: vehicle.initialOdoKm.takeIf { it > 0.0 }
                    ?: roundMoney(odometerKm)
                val updatedVeh = vehicle.copy(
                    initialOdoKm = resolvedInitialOdo,
                    currentOdoKm = roundMoney(odometerKm),
                    lastConfirmedOdoKm = roundMoney(odometerKm),
                    odoScaleRatio = newRatio,
                    updatedAt = nowIso,
                )
                persistManualVehicleOdo(
                    previousConfirmedOdoKm = vehicle.lastConfirmedOdoKm,
                    updatedVehicle = updatedVeh,
                )
            }

            dao.upsertHubOutbox(
                HubOutboxEntity(
                    externalRefId = refId,
                    sourceApp = "car_hub",
                    sourceYear = state.activeYear,
                    type = "expense",
                    subCategory = "รถยนต์",
                    amount = cleanTotalCost,
                    date = date,
                    title = "${vehicle.name} Fuel ($fuelGrade)",
                    note = "${formatMoney2Dec(computedUnits)} L @ ${formatMoney2Dec(cleanPrice)} • ODO ${formatMoney2Dec(odometerKm)}",
                    linkedEntityId = logId,
                    status = "pending_review",
                    updatedAt = nowIso,
                )
            )

            transientFlow.value = transientFlow.value.copy(
                lastSanityIssues = issues,
                statusBanner = if (issues.isNotEmpty()) {
                    "Fuel saved with Sanity Alert: ${issues.first().message}"
                } else {
                    "บันทึกเติมเชื้อเพลิงแล้ว (฿${formatMoney2Dec(cleanTotalCost)} • ${formatMoney2Dec(computedUnits)} L)"
                },
            )
            triggerBackgroundAutoPush(state.activeYear)
        }
    }

    fun reconcilePendingTrips(
        newConfirmedOdoKm: Double,
        stopActiveTripIfAwaitingCalibration: Boolean = true,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            val cleanNewOdo = roundMoney(newConfirmedOdoKm.coerceAtLeast(0.0))
            val pending = dao.getPendingTrips(state.activeYear, vehicle.id)
            val nowIso = Instant.now().toString()
            val activeDrive = LiveDriveBus.activeDrive.value
            val hadArrivalOrParkingPrompt =
                CarHubAutomationPrefs.getPendingHomeOdoPrompt(getApplication()) != null ||
                    !activeDrive.arrivedHomeGeofenceName.isNullOrBlank()
            val shouldStopTrip = stopActiveTripIfAwaitingCalibration &&
                activeDrive.isRecording &&
                activeDrive.vehicleId == vehicle.id &&
                hadArrivalOrParkingPrompt
            val activeSegment = HomeArrivalOdoPrompter.buildActiveTripSegmentIfNeeded(
                vehicle = vehicle,
                activeDrive = activeDrive,
                pendingTrips = pending,
                nowIso = nowIso,
            )
            val tripsForReconcile = if (activeSegment != null) pending + activeSegment else pending

            fun clearPromptAndStopIfNeeded() {
                CarHubAutomationPrefs.setPendingHomeOdoPrompt(getApplication(), null)
                runCatching {
                    val manager = getApplication<Application>().getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    manager.cancel(HomeArrivalOdoPrompter.NOTIFICATION_ID)
                }
                if (shouldStopTrip) {
                    DriveTriggerLauncher.endTripForTrigger(
                        context = getApplication(),
                        vehicleId = vehicle.id,
                        triggerSource = TriggerSource.MANUAL,
                        saveParking = false,
                        forceEnd = true,
                    )
                }
            }

            if (cleanNewOdo < vehicle.lastConfirmedOdoKm) {
                if (tripsForReconcile.isNotEmpty()) {
                    dao.upsertTrips(
                        tripsForReconcile.map { trip ->
                            trip.copy(
                                isReconciled = true,
                                checkpointEnd = cleanNewOdo,
                                updatedAt = nowIso,
                            )
                        }
                    )
                }
                val updatedInitial = if (vehicle.initialOdoKm > 0.0) {
                    roundMoney(minOf(vehicle.initialOdoKm, cleanNewOdo))
                } else {
                    cleanNewOdo
                }
                persistManualVehicleOdo(
                    previousConfirmedOdoKm = vehicle.lastConfirmedOdoKm,
                    updatedVehicle = vehicle.copy(
                        initialOdoKm = updatedInitial,
                        currentOdoKm = cleanNewOdo,
                        lastConfirmedOdoKm = cleanNewOdo,
                        updatedAt = nowIso,
                    ),
                )
                clearPromptAndStopIfNeeded()
                val stoppedSuffix = if (shouldStopTrip) " • หยุดจับ ODO แล้ว" else ""
                transientFlow.value = transientFlow.value.copy(
                    lastSanityIssues = emptyList(),
                    statusBanner = "แก้ไขเลขไมล์ ODO เป็น ${formatCurrencyComma(cleanNewOdo)} km แล้ว (บันทึกในเครื่องเรียบร้อย)$stoppedSuffix",
                )
                triggerPmAlertCheckForYear(state.activeYear)
                triggerBackgroundAutoPush(state.activeYear)
                return@launch
            }

            val rec = OdoReconciliationEngine.reconcile(
                vehicleId = vehicle.id,
                year = state.activeYear,
                lastConfirmedOdoKm = vehicle.lastConfirmedOdoKm,
                newConfirmedOdoKm = cleanNewOdo,
                pendingTrips = tripsForReconcile,
                fuelMode = vehicle.fuelMode,
                timestampIso = nowIso,
            )
            if (rec.reconciledTrips.isNotEmpty()) {
                dao.upsertTrips(rec.reconciledTrips)
            }
            val updatedRatio = OdoReconciliationEngine.computeCalibratedOdoRatio(
                previousRatio = vehicle.odoScaleRatio,
                segmentScaleFactor = rec.scaleFactor,
                sumRawGpsKm = rec.sumRawTripKm,
            )
            val resolvedInitialOdo = rec.inferredInitialOdoKm
                ?: vehicle.initialOdoKm.takeIf { it > 0.0 }
                ?: cleanNewOdo
            persistManualVehicleOdo(
                previousConfirmedOdoKm = vehicle.lastConfirmedOdoKm,
                updatedVehicle = vehicle.copy(
                    initialOdoKm = resolvedInitialOdo,
                    currentOdoKm = cleanNewOdo,
                    lastConfirmedOdoKm = cleanNewOdo,
                    odoScaleRatio = updatedRatio,
                    updatedAt = nowIso,
                ),
            )
            clearPromptAndStopIfNeeded()
            val stoppedSuffix = if (shouldStopTrip) " • หยุดจับ ODO แล้ว" else ""
            transientFlow.value = transientFlow.value.copy(
                lastSanityIssues = rec.sanityIssues,
                statusBanner = if (rec.inferredInitialOdoKm != null && rec.reconciledTrips.isEmpty()) {
                    "ตั้งเลขไมล์เริ่มต้นรถเป็น ${formatCurrencyComma(cleanNewOdo)} km แล้ว (ไม่นับเป็นระยะทางวิ่งในกราฟ)$stoppedSuffix"
                } else {
                    "เทียบเลขไมล์ ${rec.reconciledTrips.size} ทริป • ปรับ GPS Ratio เป็น ×${"%.4f".format(updatedRatio)}$stoppedSuffix"
                },
            )
            triggerPmAlertCheckForYear(state.activeYear)
            triggerBackgroundAutoPush(state.activeYear)
        }
    }

    /**
     * Marks the active vehicle as awaiting ODO calibration after a parking tap even when
     * GPS coordinates are unavailable (e.g. underground garage), keeping ODO tracking alive.
     */
    fun markParkingAwaitingOdoCalibration(placeLabel: String = "จุดจอดรถ") {
        viewModelScope.launch(Dispatchers.IO) {
            val vehicle = uiState.value.activeVehicle ?: return@launch
            val liveDrive = LiveDriveBus.activeDrive.value
            HomeArrivalOdoPrompter.promptForHomeOdo(
                context = getApplication(),
                vehicleId = vehicle.id,
                homeGeofenceName = placeLabel.ifBlank { "จุดจอดรถ" },
                additionalActiveRawGpsKm = if (liveDrive.isRecording && liveDrive.vehicleId == vehicle.id) {
                    liveDrive.rawGpsKm
                } else {
                    0.0
                },
                postNotification = false,
                respectHomePromptPref = false,
            )
        }
    }

    fun logSplitMaintenance(
        schedule: MaintenanceScheduleEntity?,
        category: MaintenanceCategory,
        itemKey: String,
        title: String,
        date: String,
        odometerKm: Double,
        partsCost: Double,
        laborCost: Double,
        partsPreBought: Boolean,
        existingPartsTxRefId: String,
        workshopName: String,
        note: String,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            val nowIso = Instant.now().toString()
            val logId = "maint_${UUID.randomUUID().toString().take(8)}"

            val submission = MaintenanceForecastEngine.buildSplitMaintenanceSubmission(
                logId = logId,
                vehicleId = vehicle.id,
                scheduleId = schedule?.id,
                year = state.activeYear,
                category = category,
                itemKey = itemKey,
                title = title,
                date = date,
                odometerKm = odometerKm,
                partsCost = partsCost,
                laborCost = laborCost,
                partsPreBought = partsPreBought,
                existingPartsTxRefId = existingPartsTxRefId,
                workshopName = workshopName,
                note = note,
                updatedAt = nowIso,
            )

            dao.upsertMaintenanceLog(submission.maintenanceLog)
            if (submission.outboxEvents.isNotEmpty()) {
                dao.upsertHubOutboxBatch(submission.outboxEvents)
            }
            if (schedule != null) {
                dao.upsertSchedule(
                    schedule.copy(
                        lastDoneOdoKm = roundMoney(odometerKm),
                        lastDoneDate = date,
                        updatedAt = nowIso,
                    )
                )
            }
            transientFlow.value = transientFlow.value.copy(
                statusBanner = "Saved '$title' (Outbox events: ${submission.outboxEvents.size})",
            )
            persistAndSyncMaintenance(state.activeYear)
        }
    }

    fun addCustomMaintenanceEntry(
        title: String,
        category: MaintenanceCategory,
        date: String,
        odometerKm: Double,
        enableRecurrence: Boolean,
        intervalKm: Double?,
        intervalMonths: Int?,
        partsCost: Double,
        laborCost: Double,
        workshopName: String,
        note: String,
        sendToMoneyExpense: Boolean = true,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            val cleanTitle = title.trim()
            if (cleanTitle.isBlank()) return@launch
            val nowIso = Instant.now().toString()
            val itemKey = cleanTitle.lowercase().replace(Regex("[^a-z0-9ก-ฮ]+"), "_").trim('_').ifBlank { "custom_pm" }

            var createdScheduleId: String? = null
            val cleanKm = intervalKm?.takeIf { it > 0.0 }
            val cleanDays = intervalMonths?.takeIf { it > 0 }?.let { it * 30 }
            if (enableRecurrence && (cleanKm != null || cleanDays != null)) {
                val schedId = "sched_${UUID.randomUUID().toString().take(8)}"
                createdScheduleId = schedId
                dao.upsertSchedule(
                    MaintenanceScheduleEntity(
                        id = schedId,
                        vehicleId = vehicle.id,
                        year = state.activeYear,
                        category = category,
                        itemKey = itemKey,
                        title = cleanTitle,
                        titleTh = cleanTitle,
                        intervalKm = cleanKm,
                        intervalDays = cleanDays,
                        lastDoneOdoKm = roundMoney(odometerKm),
                        lastDoneDate = date,
                        baselineCost = roundMoney((partsCost + laborCost).coerceAtLeast(0.0)),
                        isActive = true,
                        notes = note,
                        updatedAt = nowIso,
                    )
                )
            }

            val logId = "maint_${UUID.randomUUID().toString().take(8)}"
            val submission = MaintenanceForecastEngine.buildSplitMaintenanceSubmission(
                logId = logId,
                vehicleId = vehicle.id,
                scheduleId = createdScheduleId,
                year = state.activeYear,
                category = category,
                itemKey = itemKey,
                title = cleanTitle,
                date = date,
                odometerKm = odometerKm,
                partsCost = partsCost,
                laborCost = laborCost,
                partsPreBought = false,
                workshopName = workshopName,
                note = note,
                updatedAt = nowIso,
            )
            dao.upsertMaintenanceLog(submission.maintenanceLog)
            if (sendToMoneyExpense && submission.outboxEvents.isNotEmpty()) {
                dao.upsertHubOutboxBatch(submission.outboxEvents)
            }
            transientFlow.value = transientFlow.value.copy(
                statusBanner = when {
                    !sendToMoneyExpense -> "บันทึกประวัติย้อนหลัง \"$cleanTitle\" แล้ว (ไม่ส่งกวน Money Expense)"
                    createdScheduleId != null -> "บันทึก \"$cleanTitle\" พร้อมรอบแจ้งเตือนแล้ว (ส่งรอบันทึกใน Money Expense)"
                    else -> "บันทึกประวัติ \"$cleanTitle\" แล้ว"
                }
            )
            persistAndSyncMaintenance(state.activeYear)
        }
    }

    fun saveReceiptMaintenanceItems(
        date: String,
        odoKm: Double,
        workshop: String,
        items: List<ScannedMaintenanceItem>,
        enableRecurrencePerItem: List<Boolean>,
        sendToMoneyExpense: Boolean = true,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            if (items.isEmpty()) return@launch
            val nowIso = Instant.now().toString()
            var savedCount = 0
            var outboxCount = 0

            items.forEachIndexed { idx, item ->
                val cleanTitle = item.title.trim()
                if (cleanTitle.isBlank()) return@forEachIndexed
                val itemKey = cleanTitle.lowercase().replace(Regex("[^a-z0-9ก-ฮ]+"), "_").trim('_').ifBlank { "receipt_item" }
                val wantRecurrence = enableRecurrencePerItem.getOrElse(idx) {
                    item.suggestedIntervalKm != null || item.suggestedIntervalMonths != null
                }
                val cleanKm = item.suggestedIntervalKm?.takeIf { it > 0.0 }
                val cleanDays = item.suggestedIntervalMonths?.takeIf { it > 0 }?.let { it * 30 }
                var schedId: String? = null
                if (wantRecurrence && (cleanKm != null || cleanDays != null)) {
                    schedId = "sched_${UUID.randomUUID().toString().take(8)}"
                    dao.upsertSchedule(
                        MaintenanceScheduleEntity(
                            id = schedId,
                            vehicleId = vehicle.id,
                            year = state.activeYear,
                            category = item.category,
                            itemKey = itemKey,
                            title = cleanTitle,
                            titleTh = cleanTitle,
                            intervalKm = cleanKm,
                            intervalDays = cleanDays,
                            lastDoneOdoKm = roundMoney(odoKm),
                            lastDoneDate = date,
                            baselineCost = roundMoney(item.partsCost + item.laborCost),
                            isActive = true,
                            notes = item.note,
                            updatedAt = nowIso,
                        )
                    )
                }

                val logId = "maint_${UUID.randomUUID().toString().take(8)}"
                val submission = MaintenanceForecastEngine.buildSplitMaintenanceSubmission(
                    logId = logId,
                    vehicleId = vehicle.id,
                    scheduleId = schedId,
                    year = state.activeYear,
                    category = item.category,
                    itemKey = itemKey,
                    title = cleanTitle,
                    date = date,
                    odometerKm = odoKm,
                    partsCost = item.partsCost,
                    laborCost = item.laborCost,
                    partsPreBought = false,
                    workshopName = workshop,
                    note = item.note,
                    updatedAt = nowIso,
                )
                dao.upsertMaintenanceLog(submission.maintenanceLog)
                if (sendToMoneyExpense && submission.outboxEvents.isNotEmpty()) {
                    dao.upsertHubOutboxBatch(submission.outboxEvents)
                    outboxCount += submission.outboxEvents.size
                }
                savedCount++
            }

            transientFlow.value = transientFlow.value.copy(
                statusBanner = "บันทึก $savedCount รายการจากใบเสร็จ AI (ส่งเข้า Money Expense Hub: $outboxCount รายการ)"
            )
            persistAndSyncMaintenance(state.activeYear)
        }
    }

    fun saveScannedInsurancePolicy(
        policy: ScannedInsurancePolicy,
        createRenewalReminder: Boolean,
        logPremiumExpense: Boolean,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            val nowIso = Instant.now().toString()
            val docId = "doc_${UUID.randomUUID().toString().take(8)}"
            dao.upsertEmergencyDoc(
                EmergencyDocEntity(
                    id = docId,
                    vehicleId = vehicle.id,
                    docType = policy.docType,
                    title = policy.title,
                    documentNumber = policy.policyNumber,
                    provider = policy.provider,
                    hotlinePhone = policy.hotlinePhone,
                    expiryDate = policy.expiryDate,
                    note = policy.coverageSummary,
                    isPinnedOffline = true,
                    updatedAt = nowIso,
                )
            )

            if (createRenewalReminder && policy.expiryDate.length >= 10) {
                val schedId = "sched_ins_${UUID.randomUUID().toString().take(8)}"
                dao.upsertSchedule(
                    MaintenanceScheduleEntity(
                        id = schedId,
                        vehicleId = vehicle.id,
                        year = state.activeYear,
                        category = MaintenanceCategory.TAX_INSURANCE,
                        itemKey = if (policy.docType == EmergencyDocType.PRB) "prb" else "insurance",
                        title = policy.title,
                        titleTh = policy.title,
                        intervalKm = null,
                        intervalDays = 365,
                        lastDoneOdoKm = roundMoney(vehicle.currentOdoKm),
                        lastDoneDate = policy.startDate.take(10),
                        baselineCost = roundMoney(policy.premiumAmount),
                        isActive = true,
                        notes = "หมดอายุ: ${policy.expiryDate} • ${policy.provider}",
                        updatedAt = nowIso,
                    )
                )
            }

            if (logPremiumExpense && policy.premiumAmount > 0.0) {
                val logId = "maint_ins_${UUID.randomUUID().toString().take(8)}"
                val submission = MaintenanceForecastEngine.buildSplitMaintenanceSubmission(
                    logId = logId,
                    vehicleId = vehicle.id,
                    scheduleId = null,
                    year = state.activeYear,
                    category = MaintenanceCategory.TAX_INSURANCE,
                    itemKey = if (policy.docType == EmergencyDocType.PRB) "prb" else "insurance",
                    title = "${policy.title} (${policy.provider})",
                    date = policy.startDate.take(10),
                    odometerKm = vehicle.currentOdoKm,
                    partsCost = policy.premiumAmount,
                    laborCost = 0.0,
                    partsPreBought = false,
                    workshopName = policy.provider,
                    note = "เลขที่กรมธรรม์: ${policy.policyNumber}",
                    updatedAt = nowIso,
                )
                dao.upsertMaintenanceLog(submission.maintenanceLog)
                if (submission.outboxEvents.isNotEmpty()) {
                    dao.upsertHubOutboxBatch(submission.outboxEvents)
                }
            }

            transientFlow.value = transientFlow.value.copy(
                statusBanner = "บันทึกกรมธรรม์ \"${policy.title}\" พร้อมเงื่อนไขความคุ้มครองลงเครื่องแล้ว"
            )
            persistAndSyncMaintenance(state.activeYear)
        }
    }

    fun clearAllMaintenanceSchedules() {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val allIds = dao.getAllScheduleIds()
            CarHubAutomationPrefs.addDeletedEntityIds(getApplication(), allIds)
            dao.deleteAllMaintenanceSchedules()
            transientFlow.value = transientFlow.value.copy(
                statusBanner = "ล้างรายการซ่อมบำรุงเดิมทั้งหมดแล้ว (เริ่มเพิ่มเองได้เลย)"
            )
            persistAndSyncMaintenance(state.activeYear)
        }
    }

    fun setAutoCaptureTollNotifications(enabled: Boolean) {
        CarHubAutomationPrefs.setAutoCaptureTollNotificationsEnabled(getApplication(), enabled)
        transientFlow.value = transientFlow.value.copy(
            autoCaptureTollNotifications = enabled,
            statusBanner = if (enabled) {
                "เปิดดักจับแจ้งเตือน M-Pass / Easy Pass / M-Flow อัตโนมัติแล้ว"
            } else {
                "ปิดดักจับแจ้งเตือน M-Pass อัตโนมัติแล้ว"
            },
        )
    }

    fun logTollOrOther(
        category: TollOtherCategory,
        title: String,
        amount: Double,
        date: String,
        note: String,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            val nowIso = Instant.now().toString()
            val id = "toll_${UUID.randomUUID().toString().take(8)}"
            val refId = "car_toll_${state.activeYear}_$id"
            val cleanAmount = roundMoney(amount)

            dao.upsertTollOther(
                TollsOtherEntity(
                    id = id,
                    vehicleId = vehicle.id,
                    year = state.activeYear,
                    category = category,
                    title = title,
                    amount = cleanAmount,
                    date = date,
                    odometerKm = vehicle.currentOdoKm,
                    linkedTxRefId = refId,
                    note = note,
                    updatedAt = nowIso,
                )
            )
            val subCatLabel = if (category == TollOtherCategory.CAR_WASH) "ดูแลรถ/ล้างรถ" else "ค่าเดินทาง"
            dao.upsertHubOutbox(
                HubOutboxEntity(
                    externalRefId = refId,
                    sourceApp = "car_hub",
                    sourceYear = state.activeYear,
                    type = "expense",
                    subCategory = subCatLabel,
                    amount = cleanAmount,
                    date = date,
                    title = title,
                    note = "${category.labelTh}: $note",
                    linkedEntityId = id,
                    status = "pending_review",
                    updatedAt = nowIso,
                )
            )
            transientFlow.value = transientFlow.value.copy(statusBanner = "บันทึก $title (฿$cleanAmount) แล้ว")
            triggerBackgroundAutoPush(state.activeYear)
        }
    }

    fun saveManualParkingSpot(
        lat: Double,
        lng: Double,
        floorZonePillar: String,
        timerMinutes: Int,
        photoPath: String = "",
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            val nowIso = Instant.now().toString()
            val id = "park_${UUID.randomUUID().toString().take(8)}"
            val fences = dao.getActiveGeofences()
            val decision = ParkingAndGeofenceEngine.evaluateAutoSaveParking(
                id = id,
                vehicleId = vehicle.id,
                year = state.activeYear,
                lat = lat,
                lng = lng,
                geofences = fences,
                triggerSource = TriggerSource.MANUAL,
                savedAtIso = nowIso,
            )
            val expiresAt = if (timerMinutes > 0) System.currentTimeMillis() + (timerMinutes * 60_000L) else null
            dao.deactivateAllParkingSpots()
            dao.upsertParkingLog(
                decision.parkingLog.copy(
                    floorZonePillar = floorZonePillar.ifBlank { decision.parkingLog.floorZonePillar },
                    timerMinutes = timerMinutes,
                    timerExpiresAtMs = expiresAt,
                    localPhotoPath = photoPath,
                    isActive = true,
                )
            )
            // Unify Parking button with Home Arrival: enter awaiting-calibration state while
            // keeping GPS ODO tracking running until the user confirms calibration.
            val promptPlaceName = decision.matchedGeofence?.name ?: floorZonePillar.ifBlank { "จุดจอดรถ" }
            val liveDrive = LiveDriveBus.activeDrive.value
            HomeArrivalOdoPrompter.promptForHomeOdo(
                context = getApplication(),
                vehicleId = vehicle.id,
                homeGeofenceName = promptPlaceName,
                additionalActiveRawGpsKm = if (liveDrive.isRecording && liveDrive.vehicleId == vehicle.id) {
                    liveDrive.rawGpsKm
                } else {
                    0.0
                },
                postNotification = false,
                respectHomePromptPref = false,
            )
            transientFlow.value = transientFlow.value.copy(
                statusBanner = if (decision.matchedGeofence != null) {
                    "Parking saved inside ${decision.matchedGeofence.name} (notification suppressed)"
                } else {
                    "Parking spot saved ($floorZonePillar)"
                }
            )
        }
    }

    fun attachParkingPhotoOrDetails(parkingId: String, floorZonePillar: String, localPhotoPath: String, timerMinutes: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = uiState.value.parkingLogs.firstOrNull { it.id == parkingId } ?: return@launch
            val expiresAt = if (timerMinutes > 0) System.currentTimeMillis() + (timerMinutes * 60_000L) else existing.timerExpiresAtMs
            dao.upsertParkingLog(
                existing.copy(
                    floorZonePillar = floorZonePillar,
                    localPhotoPath = localPhotoPath.ifBlank { existing.localPhotoPath },
                    timerMinutes = timerMinutes,
                    timerExpiresAtMs = expiresAt,
                    updatedAt = Instant.now().toString(),
                )
            )
            transientFlow.value = transientFlow.value.copy(statusBanner = "Updated parking pillar & photo")
        }
    }

    fun pollObdSnapshot(scenario: MockObdAdapter.MockScenario? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            val usePhysical = scenario == null &&
                vehicle.obdConnectionType != ObdConnectionType.MOCK &&
                vehicle.obdAddress.isNotBlank()

            if (usePhysical) {
                val transport = ObdProtocolEngine.createTransport(
                    context = getApplication(),
                    profile = ObdConnectionProfile(
                        type = vehicle.obdConnectionType,
                        address = vehicle.obdAddress,
                    ),
                )
                try {
                    if (!transport.connect()) {
                        transientFlow.value = transientFlow.value.copy(
                            statusBanner = "เชื่อมต่อ OBD (${vehicle.obdConnectionType.name} • ${vehicle.obdAddress}) ไม่สำเร็จ — ตรวจสอบการเปิดเครื่องยนต์/Bluetooth/Wi-Fi",
                        )
                        return@launch
                    }
                    val snap = ObdProtocolEngine.pollSnapshot(
                        transport = transport,
                        gaugeTotalTicks = vehicle.gaugeTotalTicks,
                        gaugeAllowHalfTicks = vehicle.gaugeAllowHalfTicks,
                    )
                    persistPolledObdSnapshot(vehicle.id, state.activeYear, snap)
                } finally {
                    runCatching { transport.disconnect() }
                }
            } else {
                mockObdAdapter.scenario = scenario ?: MockObdAdapter.MockScenario.NORMAL_CRUISE
                mockObdAdapter.connect()
                val snap = ObdProtocolEngine.pollSnapshot(
                    transport = mockObdAdapter,
                    gaugeTotalTicks = vehicle.gaugeTotalTicks,
                    gaugeAllowHalfTicks = vehicle.gaugeAllowHalfTicks,
                )
                persistPolledObdSnapshot(vehicle.id, state.activeYear, snap)
            }
        }
    }

    private suspend fun persistPolledObdSnapshot(
        vehicleId: String,
        year: Int,
        snap: ObdLiveSnapshot,
    ) {
        val worst = snap.alerts.maxByOrNull { it.severity.ordinal }
        dao.insertObdTelemetry(
            ObdTelemetryEntity(
                id = "obd_${UUID.randomUUID().toString().take(8)}",
                vehicleId = vehicleId,
                year = year,
                timestamp = Instant.now().toString(),
                pidMask = snap.supportedPids.take(8).joinToString(","),
                rpm = snap.rpm,
                speedKmh = snap.speedKmh,
                coolantTempC = snap.coolantTempC,
                batteryVoltage = snap.batteryVoltage,
                fuelLevelPercent = snap.fuelLevelPercent,
                fuelTicks = snap.fuelTicks,
                engineLoadPercent = snap.engineLoadPercent,
                shortTermFuelTrim = snap.shortTermFuelTrim,
                longTermFuelTrim = snap.longTermFuelTrim,
                mafGramsPerSec = snap.mafGramsPerSec,
                obdOdometerKm = snap.obdOdometerKm,
                alertMessage = worst?.message,
                alertSeverity = worst?.severity ?: ObdAlertSeverity.INFO,
            )
        )
        transientFlow.value = transientFlow.value.copy(
            liveObdSnapshot = snap,
            statusBanner = worst?.message ?: "OBD polled (${snap.supportedPids.size} PIDs supported)",
        )
    }

    fun scanDtcCodes() {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            val nowIso = Instant.now().toString()
            val usePhysical = vehicle.obdConnectionType != ObdConnectionType.MOCK &&
                vehicle.obdAddress.isNotBlank()
            val (confirmedRaw, pendingRaw) = if (usePhysical) {
                val transport = ObdProtocolEngine.createTransport(
                    context = getApplication(),
                    profile = ObdConnectionProfile(
                        type = vehicle.obdConnectionType,
                        address = vehicle.obdAddress,
                    ),
                )
                try {
                    if (!transport.connect()) {
                        transientFlow.value = transientFlow.value.copy(
                            statusBanner = "สแกน DTC ไม่สำเร็จ — ไม่พบการเชื่อมต่อ OBD (${vehicle.obdAddress})",
                        )
                        return@launch
                    }
                    transport.sendCommand("03") to transport.sendCommand("07")
                } finally {
                    runCatching { transport.disconnect() }
                }
            } else {
                mockObdAdapter.connect()
                mockObdAdapter.sendCommand("03") to mockObdAdapter.sendCommand("07")
            }

            val confirmed = ObdProtocolEngine.parseDtcResponse("03", confirmedRaw)
            val pending = ObdProtocolEngine.parseDtcResponse("07", pendingRaw)
            val entities = (confirmed + pending).map { dtc ->
                DtcLogEntity(
                    id = "dtc_${vehicle.id}_${dtc.code}_${dtc.modeType}",
                    vehicleId = vehicle.id,
                    year = state.activeYear,
                    code = dtc.code,
                    modeType = dtc.modeType,
                    descriptionEn = dtc.descriptionEn,
                    descriptionTh = dtc.descriptionTh,
                    severity = dtc.severity,
                    detectedAt = nowIso,
                    isCleared = false,
                )
            }
            if (entities.isNotEmpty()) {
                dao.upsertDtcLogs(entities)
            }
            transientFlow.value = transientFlow.value.copy(
                statusBanner = "Scanned ${entities.size} DTC code(s)",
            )
        }
    }

    fun requestDtcClearToken() {
        val vehicleId = uiState.value.activeVehicle?.id ?: return
        val token = ObdProtocolEngine.requestClearToken(vehicleId)
        transientFlow.value = transientFlow.value.copy(pendingDtcClearToken = token)
    }

    fun cancelDtcClear() {
        transientFlow.value = transientFlow.value.copy(pendingDtcClearToken = null)
    }

    fun confirmClearDtc(enteredToken: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val token = transientFlow.value.pendingDtcClearToken ?: return@launch
            val vehicle = uiState.value.vehicles.firstOrNull { it.id == token.vehicleId } ?: uiState.value.activeVehicle
            val usePhysical = vehicle != null &&
                vehicle.obdConnectionType != ObdConnectionType.MOCK &&
                vehicle.obdAddress.isNotBlank()
            val ok = if (usePhysical) {
                val transport = ObdProtocolEngine.createTransport(
                    context = getApplication(),
                    profile = ObdConnectionProfile(
                        type = vehicle.obdConnectionType,
                        address = vehicle.obdAddress,
                    ),
                )
                try {
                    if (!transport.connect()) {
                        transientFlow.value = transientFlow.value.copy(
                            statusBanner = "ล้างโค้ด DTC ไม่สำเร็จ — ไม่พบการเชื่อมต่อ OBD (${vehicle.obdAddress})",
                        )
                        return@launch
                    }
                    ObdProtocolEngine.confirmClearDtc(transport, token, enteredToken.trim().uppercase())
                } finally {
                    runCatching { transport.disconnect() }
                }
            } else {
                ObdProtocolEngine.confirmClearDtc(mockObdAdapter, token, enteredToken.trim().uppercase())
            }
            if (ok) {
                dao.markVehicleDtcsCleared(token.vehicleId, Instant.now().toString())
                transientFlow.value = transientFlow.value.copy(
                    pendingDtcClearToken = null,
                    statusBanner = "Mode 04 DTCs cleared",
                )
            } else {
                transientFlow.value = transientFlow.value.copy(
                    statusBanner = "Invalid or expired DTC clear token",
                )
            }
        }
    }

    fun previewFuelioImport(csvContent: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = uiState.value
            val vehicle = state.activeVehicle ?: return@launch
            val result = FuelioImporter.importCsv(
                csvContent = csvContent,
                vehicleId = vehicle.id,
                activeYear = state.activeYear,
                existingSchedules = state.schedules,
            )
            transientFlow.value = transientFlow.value.copy(pendingFuelioImport = result)
        }
    }

    fun cancelFuelioImport() {
        transientFlow.value = transientFlow.value.copy(pendingFuelioImport = null)
    }

    fun applyPendingFuelioImport() {
        viewModelScope.launch(Dispatchers.IO) {
            val pending = transientFlow.value.pendingFuelioImport ?: return@launch
            dao.upsertFuelLogs(pending.activeFuelLogs + pending.archiveFuelLogs)
            dao.upsertMaintenanceLogs(pending.activeMaintenanceLogs + pending.archiveMaintenanceLogs)
            dao.upsertTollsOther(pending.activeTollsOther + pending.archiveTollsOther)
            dao.upsertSchedules(pending.updatedSchedules)
            transientFlow.value = transientFlow.value.copy(
                pendingFuelioImport = null,
                statusBanner = "Imported Fuelio: ${pending.activeFuelLogs.size} active + ${pending.archiveFuelLogs.size} archive fuel logs",
            )
        }
    }

    fun performYearlyRollover(targetYear: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentYear = activeYearFlow.value
            if (targetYear <= currentYear) return@launch
            val vehicles = dao.getVehiclesByYear(currentYear)
            val schedules = dao.getSchedulesByYear(currentYear)
            val trips = dao.getTripsByYear(currentYear)
            val pendingByVeh = trips.filter { !it.isReconciled }
                .groupBy { it.vehicleId }
                .mapValues { (_, list) -> list.sumOf { it.adjustedOdoKm } }

            val pkg = YearlyRolloverManager.buildRolloverPackage(
                fromYear = currentYear,
                toYear = targetYear,
                vehicles = vehicles,
                schedules = schedules,
                geofences = dao.getAllGeofences(),
                emergencyDocs = dao.getEmergencyDocs(),
                pendingTripsKmByVehicle = pendingByVeh,
                rolloverTimestampIso = Instant.now().toString(),
            )
            dao.upsertVehicles(pkg.carriedVehicles)
            dao.upsertSchedules(pkg.carriedSchedules)
            activeYearFlow.value = targetYear
            pkg.carriedVehicles.firstOrNull { it.isPrimary }?.let {
                transientFlow.value = transientFlow.value.copy(
                    selectedVehicleId = it.id,
                    statusBanner = "Rolled over ${pkg.sheetName}: carried ${pkg.carriedVehicles.size} vehicles & ${pkg.carriedSchedules.size} schedules",
                )
            }
        }
    }

    fun addVehicle(
        name: String,
        plateNumber: String,
        makeModel: String,
        fuelMode: VehicleFuelMode,
        odoKm: Double,
        tankCapacity: Double,
        gaugeTotalTicks: Int,
        btStereoName: String,
        btStereoMac: String,
        obdType: ObdConnectionType,
        obdAddress: String,
        gaugeAllowHalfTicks: Boolean = true,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val year = activeYearFlow.value
            val nowIso = Instant.now().toString()
            val id = "veh_${UUID.randomUUID().toString().take(8)}"
            val cleanOdo = roundMoney(odoKm.coerceAtLeast(0.0))
            val vehicle = VehicleEntity(
                id = id,
                year = year,
                name = name,
                plateNumber = plateNumber,
                makeModel = makeModel,
                fuelMode = fuelMode,
                initialOdoKm = cleanOdo,
                currentOdoKm = cleanOdo,
                lastConfirmedOdoKm = cleanOdo,
                tankCapacityLiters = roundMoney(tankCapacity),
                gaugeTotalTicks = gaugeTotalTicks.coerceIn(4, 20),
                gaugeAllowHalfTicks = gaugeAllowHalfTicks,
                btStereoName = btStereoName,
                btStereoMac = btStereoMac,
                obdConnectionType = obdType,
                obdAddress = obdAddress,
                isActive = true,
                isPrimary = uiState.value.vehicles.isEmpty(),
                updatedAt = nowIso,
            )
            dao.upsertVehicle(vehicle)
            transientFlow.value = transientFlow.value.copy(
                selectedVehicleId = id,
                statusBanner = "เพิ่มรถ $name แล้ว (สามารถเพิ่มรายการซ่อมบำรุงเองได้เลย)",
            )
            triggerBackgroundAutoPush(year)
        }
    }

    fun updateVehicle(
        existing: VehicleEntity,
        name: String,
        plateNumber: String,
        makeModel: String,
        fuelMode: VehicleFuelMode,
        initialOdoKm: Double,
        odoKm: Double,
        tankCapacity: Double,
        gaugeTotalTicks: Int,
        btStereoName: String,
        btStereoMac: String,
        obdType: ObdConnectionType,
        obdAddress: String,
        gaugeAllowHalfTicks: Boolean = existing.gaugeAllowHalfTicks,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val year = activeYearFlow.value
            val cleanInitialOdo = roundMoney(initialOdoKm.coerceAtLeast(0.0))
            val cleanOdo = roundMoney(maxOf(odoKm, cleanInitialOdo))
            val updated = existing.copy(
                name = name,
                plateNumber = plateNumber,
                makeModel = makeModel,
                fuelMode = fuelMode,
                initialOdoKm = cleanInitialOdo,
                currentOdoKm = cleanOdo,
                lastConfirmedOdoKm = cleanOdo,
                tankCapacityLiters = roundMoney(tankCapacity),
                gaugeTotalTicks = gaugeTotalTicks.coerceIn(4, 20),
                gaugeAllowHalfTicks = gaugeAllowHalfTicks,
                btStereoName = btStereoName,
                btStereoMac = btStereoMac,
                obdConnectionType = obdType,
                obdAddress = obdAddress,
                updatedAt = Instant.now().toString(),
            )
            persistManualVehicleOdo(
                previousConfirmedOdoKm = existing.lastConfirmedOdoKm,
                updatedVehicle = updated,
            )
            healLegacyInitialOdoSpikes(year)
            transientFlow.value = transientFlow.value.copy(
                selectedVehicleId = updated.id,
                statusBanner = "อัปเดตข้อมูลรถ $name แล้ว",
            )
            triggerBackgroundAutoPush(year)
        }
    }

    fun updateVehicleFuelGaugeConfig(totalTicks: Int, allowHalfTicks: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val vehicle = uiState.value.activeVehicle ?: return@launch
            val safeTicks = totalTicks.coerceIn(4, 20)
            val updated = vehicle.copy(
                gaugeTotalTicks = safeTicks,
                gaugeAllowHalfTicks = allowHalfTicks,
                updatedAt = Instant.now().toString(),
            )
            dao.upsertVehicle(updated)
            val modeLabel = if (allowHalfTicks) "รองรับขีดครึ่ง 0.5" else "เต็มขีดเท่านั้น"
            transientFlow.value = transientFlow.value.copy(
                statusBanner = "ตั้งค่าเกจน้ำมันเป็น $safeTicks ขีด ($modeLabel) แล้ว",
            )
            triggerBackgroundAutoPush(activeYearFlow.value)
        }
    }

    fun deleteVehicle(vehicleId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            CarHubAutomationPrefs.markDemoSeeded(getApplication())
            dao.deleteVehicleCascade(vehicleId)
            val remaining = dao.getVehiclesByYear(activeYearFlow.value)
            val nextId = remaining.firstOrNull { it.isPrimary }?.id ?: remaining.firstOrNull()?.id.orEmpty()
            transientFlow.value = transientFlow.value.copy(
                selectedVehicleId = nextId,
                statusBanner = "ลบข้อมูลรถแล้ว",
            )
        }
    }

    fun setPrimaryVehicle(vehicleId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val year = activeYearFlow.value
            val vehicles = dao.getVehiclesByYear(year)
            if (vehicles.none { it.id == vehicleId }) return@launch
            val nowIso = Instant.now().toString()
            val updated = vehicles.map { v ->
                v.copy(isPrimary = v.id == vehicleId, updatedAt = nowIso)
            }
            dao.upsertVehicles(updated)
            val targetName = updated.firstOrNull { it.id == vehicleId }?.name.orEmpty()
            transientFlow.value = transientFlow.value.copy(
                selectedVehicleId = vehicleId,
                statusBanner = "ตั้งรถหลักสำหรับ Android Auto เป็น $targetName แล้ว",
            )
        }
    }

    fun setAutoTripOnBluetooth(enabled: Boolean) {
        CarHubAutomationPrefs.setAutoTripOnBluetooth(getApplication(), enabled)
        transientFlow.value = transientFlow.value.copy(
            autoTripOnBluetooth = enabled,
            statusBanner = if (enabled) "เปิดจับระยะ GPS ทันทีเมื่อเชื่อม Bluetooth รถ" else "ปิดจับระยะอัตโนมัติผ่าน Bluetooth",
        )
    }

    fun setAutoTripOnAndroidAuto(enabled: Boolean) {
        CarHubAutomationPrefs.setAutoTripOnAndroidAuto(getApplication(), enabled)
        transientFlow.value = transientFlow.value.copy(
            autoTripOnAndroidAuto = enabled,
            statusBanner = if (enabled) "เปิดบันทึกทริปอัตโนมัติเมื่อต่อ Android Auto" else "ปิดบันทึกทริปอัตโนมัติเมื่อต่อ Android Auto",
        )
    }

    fun setAutoParkingOnAndroidAuto(enabled: Boolean) {
        CarHubAutomationPrefs.setAutoParkingOnAndroidAuto(getApplication(), enabled)
        transientFlow.value = transientFlow.value.copy(
            autoParkingOnAndroidAuto = enabled,
            statusBanner = if (enabled) "เปิดบันทึกที่จอดอัตโนมัติเมื่อถอด Android Auto" else "ปิดบันทึกที่จอดอัตโนมัติเมื่อถอด Android Auto",
        )
    }

    fun setHomeOdoPromptEnabled(enabled: Boolean) {
        CarHubAutomationPrefs.setHomeOdoPromptEnabled(getApplication(), enabled)
        transientFlow.value = transientFlow.value.copy(
            homeOdoPromptEnabled = enabled,
            statusBanner = if (enabled) "เปิดถามเลขไมล์ ODO & ปรับ Ratio เมื่อเข้าเขตบ้าน" else "ปิดถามเลขไมล์เมื่อเข้าเขตบ้าน",
        )
    }

    fun submitHomeArrivalOdo(newConfirmedOdoKm: Double) {
        viewModelScope.launch(Dispatchers.IO) {
            val prompt = LiveDriveBus.pendingHomeOdoPrompt.value
            val vId = prompt?.vehicleId ?: uiState.value.activeVehicle?.id ?: return@launch
            val outcome = HomeArrivalOdoPrompter.applyConfirmedHomeOdo(
                context = getApplication(),
                vehicleId = vId,
                newConfirmedOdoKm = newConfirmedOdoKm,
            )
            transientFlow.value = transientFlow.value.copy(
                lastCloudSyncTime = CarHubAutomationPrefs.getLastCloudSyncTime(getApplication()),
                statusBanner = outcome.message,
            )
        }
    }

    fun dismissHomeArrivalOdoPrompt() {
        CarHubAutomationPrefs.setPendingHomeOdoPrompt(getApplication(), null)
    }

    fun triggerManualHomeOdoPrompt() {
        viewModelScope.launch(Dispatchers.IO) {
            val vehicle = uiState.value.activeVehicle ?: return@launch
            val homeName = uiState.value.geofences
                .firstOrNull { it.labelType == GeofenceLabelType.HOME }?.name ?: "บ้าน"
            HomeArrivalOdoPrompter.promptForHomeOdo(
                context = getApplication(),
                vehicleId = vehicle.id,
                homeGeofenceName = homeName,
            )
        }
    }

    fun saveCloudSyncSettings(
        spreadsheetIdInput: String,
        gasUrlInput: String,
        autoSyncEnabled: Boolean,
    ) {
        val appCtx = getApplication<Application>()
        val cleanSheetId = CarHubCloudSyncClient.extractSpreadsheetId(spreadsheetIdInput)
        val cleanGas = gasUrlInput.trim()
        CarHubAutomationPrefs.setSpreadsheetId(appCtx, cleanSheetId)
        CarHubAutomationPrefs.setGasUrl(appCtx, cleanGas)
        CarHubAutomationPrefs.setAutoCloudSyncEnabled(appCtx, autoSyncEnabled)
        transientFlow.value = transientFlow.value.copy(
            cloudSpreadsheetId = cleanSheetId,
            cloudGasUrl = cleanGas,
            autoCloudSyncEnabled = autoSyncEnabled,
            statusBanner = "บันทึกการตั้งค่า Google Sheets & Apps Script แล้ว",
        )
        if (cleanSheetId.isNotBlank() || cleanGas.isNotBlank()) {
            syncCloudNow()
        }
    }

    fun syncCloudNow() {
        if (transientFlow.value.isCloudSyncing) return
        transientFlow.value = transientFlow.value.copy(isCloudSyncing = true)
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val outcome = CarHubCloudSyncClient.syncBidirectional(
                context = appCtx,
                dao = dao,
                year = activeYearFlow.value,
            )
            if (outcome.ok) db.flushWalCheckpoint()
            val witnessBundle = runCatching { CarHubWitnessSyncClient.syncViaGoogleDrive(appCtx) }.getOrNull()
            val vehicles = dao.getVehiclesByYear(activeYearFlow.value)
            val preferredId = vehicles.firstOrNull { it.isPrimary }?.id ?: vehicles.firstOrNull()?.id.orEmpty()
            transientFlow.value = transientFlow.value.copy(
                isCloudSyncing = false,
                selectedVehicleId = if (SeedFixtures.isDemoId(transientFlow.value.selectedVehicleId) && preferredId.isNotBlank()) {
                    preferredId
                } else {
                    transientFlow.value.selectedVehicleId
                },
                cloudSpreadsheetId = CarHubAutomationPrefs.getSpreadsheetId(appCtx),
                cloudGasUrl = CarHubAutomationPrefs.getGasUrl(appCtx),
                lastCloudSyncTime = CarHubAutomationPrefs.getLastCloudSyncTime(appCtx),
                googleSignedIn = CarHubAutomationPrefs.isGoogleSignedIn(appCtx),
                googleAccountEmail = CarHubAutomationPrefs.getGoogleAccountEmail(appCtx),
                googleAccountName = CarHubAutomationPrefs.getGoogleAccountName(appCtx),
                witnessCases = witnessBundle?.cases ?: transientFlow.value.witnessCases,
                witnessHeadHash = witnessBundle?.headBlockHash ?: transientFlow.value.witnessHeadHash,
                witnessBlockCount = witnessBundle?.blocks?.size ?: transientFlow.value.witnessBlockCount,
                statusBanner = outcome.message,
            )
        }
    }

    fun setGoogleAuthBusy(busy: Boolean) {
        transientFlow.value = transientFlow.value.copy(isGoogleAuthBusy = busy)
    }

    fun reportGoogleAuthError(message: String) {
        transientFlow.value = transientFlow.value.copy(
            isGoogleAuthBusy = false,
            statusBanner = message,
        )
    }

    fun completeGoogleSignIn(accessToken: String) {
        val cleanToken = accessToken.trim()
        if (cleanToken.isBlank()) {
            reportGoogleAuthError("ไม่พบ Access Token จากบัญชี Google")
            return
        }
        transientFlow.value = transientFlow.value.copy(isGoogleAuthBusy = true, isCloudSyncing = true)
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val profile = CarHubGoogleAuthManager.fetchUserProfile(cleanToken)
            val email = profile?.email?.ifBlank { CarHubAutomationPrefs.getGoogleAccountEmail(appCtx) }.orEmpty()
            val name = profile?.name?.ifBlank { email }.orEmpty()
            CarHubAutomationPrefs.saveGoogleAuth(
                context = appCtx,
                email = email,
                name = name,
                accessToken = cleanToken,
                expiresAtEpochMs = CarHubGoogleAuthManager.defaultTokenExpiryEpochMs(),
            )
            val outcome = CarHubCloudSyncClient.restoreAndSyncWithGoogleToken(
                context = appCtx,
                dao = dao,
                year = activeYearFlow.value,
                accessToken = cleanToken,
            )
            if (outcome.ok) db.flushWalCheckpoint()
            val witnessBundle = runCatching {
                CarHubWitnessSyncClient.syncViaGoogleDrive(appCtx, explicitToken = cleanToken)
            }.getOrNull()
            val vehicles = dao.getVehiclesByYear(activeYearFlow.value)
            val preferredId = vehicles.firstOrNull { it.isPrimary }?.id ?: vehicles.firstOrNull()?.id.orEmpty()
            transientFlow.value = transientFlow.value.copy(
                isGoogleAuthBusy = false,
                isCloudSyncing = false,
                googleSignedIn = CarHubAutomationPrefs.isGoogleSignedIn(appCtx),
                googleAccountEmail = CarHubAutomationPrefs.getGoogleAccountEmail(appCtx),
                googleAccountName = CarHubAutomationPrefs.getGoogleAccountName(appCtx),
                selectedVehicleId = if (preferredId.isNotBlank() &&
                    (transientFlow.value.selectedVehicleId.isBlank() || SeedFixtures.isDemoId(transientFlow.value.selectedVehicleId))
                ) {
                    preferredId
                } else {
                    transientFlow.value.selectedVehicleId
                },
                cloudSpreadsheetId = CarHubAutomationPrefs.getSpreadsheetId(appCtx),
                cloudGasUrl = CarHubAutomationPrefs.getGasUrl(appCtx),
                autoCloudSyncEnabled = CarHubAutomationPrefs.isAutoCloudSyncEnabled(appCtx),
                lastCloudSyncTime = CarHubAutomationPrefs.getLastCloudSyncTime(appCtx),
                witnessCases = witnessBundle?.cases ?: transientFlow.value.witnessCases,
                witnessHeadHash = witnessBundle?.headBlockHash ?: transientFlow.value.witnessHeadHash,
                witnessBlockCount = witnessBundle?.blocks?.size ?: transientFlow.value.witnessBlockCount,
                statusBanner = outcome.message,
            )
        }
    }

    fun signOutGoogle() {
        transientFlow.value = transientFlow.value.copy(isGoogleAuthBusy = true)
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            CarHubGoogleAuthManager.signOut(appCtx)
            transientFlow.value = transientFlow.value.copy(
                isGoogleAuthBusy = false,
                googleSignedIn = false,
                googleAccountEmail = "",
                googleAccountName = "",
                statusBanner = "ออกจากระบบบัญชี Google แล้ว (ยังใช้ Apps Script URL แบบเดิมได้)",
            )
        }
    }

    fun updateVehicleCarBluetooth(
        vehicleId: String,
        btName: String,
        btMac: String,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val year = activeYearFlow.value
            val target = dao.getVehiclesByYear(year).firstOrNull { it.id == vehicleId } ?: return@launch
            val cleanName = btName.trim()
            val cleanMac = btMac.trim()
            dao.upsertVehicle(
                target.copy(
                    btStereoName = cleanName,
                    btStereoMac = cleanMac,
                    updatedAt = Instant.now().toString(),
                )
            )
            val banner = if (cleanName.isNotBlank() || cleanMac.isNotBlank()) {
                val label = cleanName.ifBlank { cleanMac }
                "ตั้งค่า Bluetooth รถ \"${target.name}\" เป็น $label (${cleanMac.ifBlank { "-" }}) สำหรับ Auto-Start แล้ว"
            } else {
                "ล้างการผูก Bluetooth ของ \"${target.name}\" แล้ว — Bluetooth อื่นจะไม่เริ่มจับระยะ"
            }
            transientFlow.value = transientFlow.value.copy(statusBanner = banner)
            triggerBackgroundAutoPush(year)
        }
    }

    fun toggleThemeMode() {
        val next = when (transientFlow.value.themeMode) {
            "dark" -> "light"
            "light" -> "dark"
            else -> "dark"
        }
        CarHubAutomationPrefs.setThemeMode(getApplication(), next)
        transientFlow.value = transientFlow.value.copy(themeMode = next)
    }

    fun setHeadUnitDisplayMode(mode: HeadUnitDisplayMode) {
        CarHubAutomationPrefs.setHeadUnitDisplayMode(getApplication(), mode)
        transientFlow.value = transientFlow.value.copy(
            headUnitDisplayMode = mode,
            statusBanner = when (mode) {
                HeadUnitDisplayMode.AUTO -> "ตั้งค่าการแสดงผล: อัตโนมัติ (Auto)"
                HeadUnitDisplayMode.HEAD_UNIT -> "ตั้งค่าการแสดงผล: จอแอนดรอยด์ในรถ (2000×1200 Cockpit)"
                HeadUnitDisplayMode.PHONE -> "ตั้งค่าการแสดงผล: มือถือ (Phone)"
            },
        )
    }

    fun cycleHeadUnitDisplayMode() {
        val next = when (transientFlow.value.headUnitDisplayMode) {
            HeadUnitDisplayMode.AUTO -> HeadUnitDisplayMode.HEAD_UNIT
            HeadUnitDisplayMode.HEAD_UNIT -> HeadUnitDisplayMode.PHONE
            HeadUnitDisplayMode.PHONE -> HeadUnitDisplayMode.AUTO
        }
        setHeadUnitDisplayMode(next)
    }

    fun setHeadUnitRailSide(side: HeadUnitRailSide) {
        CarHubAutomationPrefs.setHeadUnitRailSide(getApplication(), side)
        transientFlow.value = transientFlow.value.copy(
            headUnitRailSide = side,
            statusBanner = if (side == HeadUnitRailSide.LEFT) {
                "ย้ายแถบเมนูจอรถไปฝั่งซ้ายแล้ว"
            } else {
                "ย้ายแถบเมนูจอรถไปฝั่งขวา (ใกล้คนขับ) แล้ว"
            },
        )
    }

    fun setAvoidRightEdgeOverlays(enabled: Boolean) {
        CarHubAutomationPrefs.setAvoidRightEdgeOverlays(getApplication(), enabled)
        transientFlow.value = transientFlow.value.copy(
            avoidRightEdgeOverlays = enabled,
            statusBanner = if (enabled) "เว้นระยะขอบขวาหลบปุ่มลอย 360° / แถบลัดของจอรถ" else "ปิดการเว้นระยะขอบขวา",
        )
    }

    fun setKeepScreenOnInCar(enabled: Boolean) {
        CarHubAutomationPrefs.setKeepScreenOnInCar(getApplication(), enabled)
        transientFlow.value = transientFlow.value.copy(
            keepScreenOnInCar = enabled,
            statusBanner = if (enabled) "เปิดหน้าจอค้างไว้ตลอดเมื่อใช้ในรถ" else "อนุญาตให้หน้าจอดับตามระบบ",
        )
    }

    fun setAutoTripOnHeadUnitBoot(enabled: Boolean) {
        CarHubAutomationPrefs.setAutoTripOnHeadUnitBoot(getApplication(), enabled)
        transientFlow.value = transientFlow.value.copy(
            autoTripOnHeadUnitBoot = enabled,
            statusBanner = if (enabled) {
                "เปิดจับทริป GPS อัตโนมัติเมื่อสตาร์ทรถบนจอแอนดรอยด์"
            } else {
                "ปิดจับทริปอัตโนมัติเมื่อเปิดจอรถ"
            },
        )
    }

    fun ensureHeadUnitAutoTripStarted() {
        val appCtx = getApplication<Application>()
        if (!CarHubAutomationPrefs.isAutoTripOnHeadUnitBoot(appCtx)) return
        if (LiveDriveBus.activeDrive.value.isRecording) return
        val hasLocation = ContextCompat.checkSelfPermission(
            appCtx,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            appCtx,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasLocation) return
        val vehicleId = uiState.value.activeVehicle?.id ?: return
        DriveTriggerLauncher.startTripForTrigger(
            context = appCtx,
            vehicleId = vehicleId,
            triggerSource = TriggerSource.HEAD_UNIT,
        )
    }

    fun ensureConnectedBluetoothTripStarted() {
        val appCtx = getApplication<Application>()
        if (!CarHubAutomationPrefs.isAutoTripOnBluetooth(appCtx)) return
        if (LiveDriveBus.activeDrive.value.isRecording) return
        val hasLocation = ContextCompat.checkSelfPermission(
            appCtx,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            appCtx,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasLocation || !com.carhub.app.service.CarBluetoothStateMonitor.hasBluetoothConnectPermission(appCtx)) return
        val vehicles = uiState.value.vehicles
        val (matchedVehicle, trigger) = com.carhub.app.service.CarBluetoothStateMonitor.findConnectedVehicle(
            appCtx,
            vehicles,
        ) ?: return
        DriveTriggerLauncher.startTripForTrigger(
            context = appCtx,
            vehicleId = matchedVehicle.id,
            triggerSource = trigger,
        )
    }

    private suspend fun persistAndSyncMaintenance(year: Int) {
        db.flushWalCheckpoint()
        CarHubCloudSyncWorker.enqueueOnNetwork(getApplication(), year)
        triggerPmAlertCheckForYear(year)
        triggerBackgroundAutoPush(year)
    }

    private fun triggerBackgroundAutoPush(year: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            CarHubCloudSyncClient.autoPushIfConfigured(appCtx, dao, year)
            transientFlow.value = transientFlow.value.copy(
                cloudSpreadsheetId = CarHubAutomationPrefs.getSpreadsheetId(appCtx),
                lastCloudSyncTime = CarHubAutomationPrefs.getLastCloudSyncTime(appCtx),
            )
        }
    }

    fun startManualDriveTrip() {
        val appCtx = getApplication<Application>()
        val vehicle = uiState.value.activeVehicle
        if (vehicle == null) {
            transientFlow.value = transientFlow.value.copy(statusBanner = "กรุณาเพิ่มรถยนต์ในแท็บ Setup ก่อน")
            return
        }
        if (!hasLocationPermission(appCtx)) {
            transientFlow.value = transientFlow.value.copy(statusBanner = "กรุณาอนุญาตสิทธิ์ตำแหน่ง (GPS) ก่อนเริ่มจับทริป")
            return
        }
        val started = DriveTriggerLauncher.startTripForTrigger(
            context = appCtx,
            vehicleId = vehicle.id,
            triggerSource = TriggerSource.MANUAL,
        )
        transientFlow.value = transientFlow.value.copy(
            statusBanner = if (started) {
                "เริ่มบันทึกทริป GPS สำหรับ ${vehicle.name}"
            } else {
                "ไม่สามารถเริ่ม Service จับทริป GPS ได้ — ตรวจสอบสิทธิ์ตำแหน่งและการทำงานเบื้องหลัง"
            },
        )
    }

    fun stopActiveDriveTrip(saveParking: Boolean = true) {
        val active = LiveDriveBus.activeDrive.value
        val vId = active.vehicleId.ifBlank { uiState.value.activeVehicle?.id.orEmpty() }
        DriveTriggerLauncher.endTripForTrigger(
            context = getApplication(),
            vehicleId = vId,
            triggerSource = TriggerSource.MANUAL,
            saveParking = saveParking,
            forceEnd = true,
        )
        transientFlow.value = transientFlow.value.copy(statusBanner = "จบทริปและบันทึกข้อมูลเรียบร้อย")
    }

    fun addGeofence(
        name: String,
        type: GeofenceLabelType,
        lat: Double,
        lng: Double,
        radiusMeters: Double,
        suppressParkingNotification: Boolean = true,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.upsertGeofence(
                GeofenceEntity(
                    id = "geo_${UUID.randomUUID().toString().take(8)}",
                    name = name,
                    labelType = type,
                    lat = lat,
                    lng = lng,
                    radiusMeters = radiusMeters,
                    suppressParkingNotification = suppressParkingNotification,
                    isActive = true,
                    updatedAt = Instant.now().toString(),
                )
            )
            transientFlow.value = transientFlow.value.copy(statusBanner = "Saved geofence $name")
        }
    }

    fun updateGeofence(
        existing: GeofenceEntity,
        name: String,
        type: GeofenceLabelType,
        lat: Double,
        lng: Double,
        radiusMeters: Double,
        suppressParkingNotification: Boolean,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.upsertGeofence(
                existing.copy(
                    name = name,
                    labelType = type,
                    lat = lat,
                    lng = lng,
                    radiusMeters = radiusMeters,
                    suppressParkingNotification = suppressParkingNotification,
                    updatedAt = Instant.now().toString(),
                )
            )
            transientFlow.value = transientFlow.value.copy(statusBanner = "อัปเดต Geofence $name แล้ว")
        }
    }

    fun deleteGeofence(geofenceId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            CarHubAutomationPrefs.addDeletedEntityIds(getApplication(), listOf(geofenceId))
            dao.deleteGeofenceById(geofenceId)
            transientFlow.value = transientFlow.value.copy(statusBanner = "ลบ Geofence แล้ว")
            triggerBackgroundAutoPush(activeYearFlow.value)
        }
    }

    /**
     * Creates or updates a FREQUENT place (never suppresses parking alerts, never clips OSM GPX).
     * Returns the place id synchronously so the caller can chain an OSM contribution.
     */
    fun saveFrequentPlace(
        existingId: String?,
        name: String,
        lat: Double,
        lng: Double,
        categoryKey: String,
        note: String,
        candidateKey: String? = null,
    ): String {
        val id = existingId ?: "geo_place_${UUID.randomUUID().toString().take(8)}"
        viewModelScope.launch(Dispatchers.IO) {
            val existing = existingId?.let { eid -> dao.getAllGeofences().firstOrNull { it.id == eid } }
            val nowIso = Instant.now().toString()
            dao.upsertGeofence(
                (existing ?: GeofenceEntity(
                    id = id,
                    name = name,
                    labelType = GeofenceLabelType.FREQUENT,
                    lat = lat,
                    lng = lng,
                    radiusMeters = FrequentPlacesEngine.DEFAULT_PLACE_RADIUS_M,
                    suppressParkingNotification = false,
                    updatedAt = nowIso,
                )).copy(
                    name = name.trim().ifBlank { "สถานที่ไปบ่อย" },
                    labelType = GeofenceLabelType.FREQUENT,
                    lat = lat,
                    lng = lng,
                    suppressParkingNotification = false,
                    isActive = true,
                    placeCategory = categoryKey,
                    placeNote = note.trim(),
                    updatedAt = nowIso,
                )
            )
            if (!candidateKey.isNullOrBlank()) {
                CarHubAutomationPrefs.addDismissedPlaceCandidateKey(getApplication(), candidateKey)
                transientFlow.value = transientFlow.value.copy(
                    dismissedPlaceKeys = transientFlow.value.dismissedPlaceKeys + candidateKey,
                )
            }
            transientFlow.value = transientFlow.value.copy(statusBanner = "บันทึกสถานที่ไปบ่อย \"${name.trim()}\" แล้ว")
            triggerBackgroundAutoPush(activeYearFlow.value)
        }
        return id
    }

    fun markPlaceOsmSubmitted(placeId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = dao.getAllGeofences().firstOrNull { it.id == placeId } ?: return@launch
            val nowIso = Instant.now().toString()
            dao.upsertGeofence(existing.copy(osmSubmittedAt = nowIso, updatedAt = nowIso))
            triggerBackgroundAutoPush(activeYearFlow.value)
        }
    }

    fun dismissPlaceCandidate(candidateKey: String) {
        CarHubAutomationPrefs.addDismissedPlaceCandidateKey(getApplication(), candidateKey)
        transientFlow.value = transientFlow.value.copy(
            dismissedPlaceKeys = transientFlow.value.dismissedPlaceKeys + candidateKey,
        )
    }

    fun deleteEmergencyDoc(docId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            CarHubAutomationPrefs.addDeletedEntityIds(getApplication(), listOf(docId))
            dao.deleteEmergencyDocById(docId)
            transientFlow.value = transientFlow.value.copy(statusBanner = "ลบเอกสารฉุกเฉินแล้ว")
            triggerBackgroundAutoPush(activeYearFlow.value)
        }
    }

    fun deleteMaintenanceSchedule(scheduleId: String, title: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            CarHubAutomationPrefs.addDeletedEntityIds(getApplication(), listOf(scheduleId))
            dao.deleteScheduleById(scheduleId)
            val label = title.ifBlank { "รายการ" }
            transientFlow.value = transientFlow.value.copy(statusBanner = "ลบ \"$label\" ออกจากการแจ้งเตือนแล้ว")
            persistAndSyncMaintenance(activeYearFlow.value)
        }
    }

    fun deleteMaintenanceLog(logId: String, title: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            CarHubAutomationPrefs.addDeletedEntityIds(getApplication(), listOf(logId))
            dao.deleteOutboxByEntityId(logId)
            dao.deleteMaintenanceLogById(logId)
            val label = title.ifBlank { "รายการ" }
            transientFlow.value = transientFlow.value.copy(statusBanner = "ลบประวัติ \"$label\" แล้ว")
            persistAndSyncMaintenance(activeYearFlow.value)
        }
    }

    fun clearAllDemoData() {
        viewModelScope.launch(Dispatchers.IO) {
            CarHubAutomationPrefs.markDemoSeeded(getApplication())
            dao.clearAllDemoData()
            val remaining = dao.getVehiclesByYear(activeYearFlow.value)
            val nextId = remaining.firstOrNull { it.isPrimary }?.id ?: remaining.firstOrNull()?.id.orEmpty()
            transientFlow.value = transientFlow.value.copy(
                selectedVehicleId = nextId,
                statusBanner = "ลบข้อมูล Demo ทั้งหมดเรียบร้อยแล้ว",
            )
        }
    }

    fun addEmergencyDoc(
        docType: EmergencyDocType,
        title: String,
        docNumber: String,
        provider: String,
        hotlinePhone: String,
        expiryDate: String,
        note: String = "",
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val vehicleId = uiState.value.activeVehicle?.id ?: ""
            dao.upsertEmergencyDoc(
                EmergencyDocEntity(
                    id = "doc_${UUID.randomUUID().toString().take(8)}",
                    vehicleId = vehicleId,
                    docType = docType,
                    title = title,
                    documentNumber = docNumber,
                    provider = provider,
                    hotlinePhone = hotlinePhone,
                    expiryDate = expiryDate,
                    note = note,
                    isPinnedOffline = true,
                    updatedAt = Instant.now().toString(),
                )
            )
            transientFlow.value = transientFlow.value.copy(statusBanner = "บันทึกเอกสารฉุกเฉิน: $title แล้ว")
            triggerBackgroundAutoPush(activeYearFlow.value)
        }
    }

    fun exportDriveSyncJson() {
        viewModelScope.launch(Dispatchers.IO) {
            val year = activeYearFlow.value
            val workbook = CarHubDriveSyncSerializer.buildWorkbook(
                dao = dao,
                year = year,
                todayIso = LocalDate.now().toString(),
            )
            val json = CarHubDriveSyncSerializer.toJson(workbook)
            transientFlow.value = transientFlow.value.copy(
                lastDriveExportJson = json,
                statusBanner = "Built 12-tab ${workbook.sheetName} workbook (${json.length} chars)",
            )
        }
    }

    fun setDvrFolderTreeUri(uriString: String) {
        val appCtx = getApplication<Application>()
        CarHubAutomationPrefs.setDvrFolderTreeUri(appCtx, uriString)
        transientFlow.value = transientFlow.value.copy(
            dvrFolderUri = uriString,
            statusBanner = "ผูกโฟลเดอร์กล้อง 360° DVR แล้ว — กดล็อก 1584 บนจอรถได้ทันที",
        )
    }

    private fun publishWitnessLedger(bundle: com.carhub.app.domain.WitnessLedgerBundle, banner: String? = null) {
        transientFlow.value = transientFlow.value.copy(
            witnessCases = bundle.cases,
            witnessHeadHash = bundle.headBlockHash,
            witnessBlockCount = bundle.blocks.size,
            localLanIps = CarHubWitnessSyncClient.getLocalLanIpAddresses(),
            statusBanner = banner ?: transientFlow.value.statusBanner,
        )
    }

    fun captureTrafficWitnessNow(
        lat: Double?,
        lng: Double?,
        speedKmh: Double,
        headingDeg: Float?,
        violationType: WitnessViolationType = WitnessViolationType.BLACK_SMOKE,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val nowMs = System.currentTimeMillis()
            val caseId = "wit_${UUID.randomUUID().toString().take(8)}"
            val safeLat = lat ?: 0.0
            val safeLng = lng ?: 0.0
            val initial = WitnessCase(
                id = caseId,
                capturedAtEpochMs = nowMs,
                capturedAtIso = Instant.ofEpochMilli(nowMs).toString(),
                lat = safeLat,
                lng = safeLng,
                speedKmh = speedKmh,
                headingDeg = headingDeg,
                violationType = violationType,
                status = WitnessCaseStatus.CAPTURED_ON_CAR,
                updatedAtEpochMs = nowMs,
            )
            var bundle = WitnessAndDvrEngine.appendBlockAndSave(appCtx, initial, WitnessBlockOp.GENESIS_CAPTURE)
            publishWitnessLedger(bundle, "⛓️🚨 ล็อกเวลา & พิกัดเข้า Hash-Chain แล้ว กำลังดึงคลิป 360° DVR...")

            val resolvedAddr = if (safeLat != 0.0 || safeLng != 0.0) {
                CarHubWitnessSyncClient.reverseGeocodeRoadAddress(safeLat, safeLng)
            } else {
                ""
            }

            var currentCase = bundle.cases.firstOrNull { it.id == caseId } ?: initial
            if (resolvedAddr.isNotBlank() && resolvedAddr != currentCase.roadAddress) {
                currentCase = currentCase.copy(roadAddress = resolvedAddr, updatedAtEpochMs = System.currentTimeMillis())
                bundle = WitnessAndDvrEngine.appendBlockAndSave(appCtx, currentCase, WitnessBlockOp.UPDATE_DETAILS)
                publishWitnessLedger(bundle)
            }

            val dvrUriStr = CarHubAutomationPrefs.getDvrFolderTreeUri(appCtx)
            if (dvrUriStr.isNotBlank()) {
                val treeUri = Uri.parse(dvrUriStr)
                var match = WitnessAndDvrEngine.findBestMatchingDvrSegment(
                    WitnessAndDvrEngine.scanDvrTreeCandidates(appCtx, treeUri),
                    nowMs,
                )
                if (match == null) {
                    // Wait once for active 1-min DVR loop segment to finalize on storage
                    delay(20_000L)
                    match = WitnessAndDvrEngine.findBestMatchingDvrSegment(
                        WitnessAndDvrEngine.scanDvrTreeCandidates(appCtx, treeUri),
                        nowMs,
                    )
                }
                if (match != null) {
                    val media = WitnessAndDvrEngine.extractContentAddressedEvidence(
                        context = appCtx,
                        mediaUri = Uri.parse(match.first.uriString),
                        seekOffsetMs = match.second,
                    )
                    if (media.imageSha256.isNotBlank() || media.videoSha256.isNotBlank()) {
                        currentCase = (bundle.cases.firstOrNull { it.id == caseId } ?: currentCase).copy(
                            imageSha256 = media.imageSha256,
                            videoSha256 = media.videoSha256,
                            localImagePath = media.imagePath,
                            localVideoPath = media.videoPath,
                            status = WitnessCaseStatus.SYNCED_READY,
                            updatedAtEpochMs = System.currentTimeMillis(),
                        )
                        bundle = WitnessAndDvrEngine.appendBlockAndSave(appCtx, currentCase, WitnessBlockOp.ATTACH_MEDIA)
                        publishWitnessLedger(bundle, "⛓️ ตัดคลิป 20 วิ + คำนวณ SHA-256 สำเร็จ! กำลังซิงค์เข้ามือถือ...")
                    }
                }
            }

            val synced = runCatching { CarHubWitnessSyncClient.syncViaGoogleDrive(appCtx) }.getOrDefault(bundle)
            publishWitnessLedger(synced)
        }
    }

    fun importManualWitnessMedia(uri: Uri, lat: Double?, lng: Double?) {
        transientFlow.value = transientFlow.value.copy(isWitnessSyncing = true)
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val nowMs = System.currentTimeMillis()
            val caseId = "wit_${UUID.randomUUID().toString().take(8)}"
            val safeLat = lat ?: 0.0
            val safeLng = lng ?: 0.0
            val addr = if (safeLat != 0.0 || safeLng != 0.0) {
                CarHubWitnessSyncClient.reverseGeocodeRoadAddress(safeLat, safeLng)
            } else {
                ""
            }
            val media = WitnessAndDvrEngine.extractContentAddressedEvidence(appCtx, uri, 0L)
            val newCase = WitnessCase(
                id = caseId,
                capturedAtEpochMs = nowMs,
                capturedAtIso = Instant.ofEpochMilli(nowMs).toString(),
                lat = safeLat,
                lng = safeLng,
                speedKmh = 0.0,
                headingDeg = null,
                roadAddress = addr,
                imageSha256 = media.imageSha256,
                videoSha256 = media.videoSha256,
                localImagePath = media.imagePath,
                localVideoPath = media.videoPath,
                status = WitnessCaseStatus.SYNCED_READY,
                updatedAtEpochMs = nowMs,
            )
            var bundle = WitnessAndDvrEngine.appendBlockAndSave(appCtx, newCase, WitnessBlockOp.GENESIS_CAPTURE)
            bundle = runCatching { CarHubWitnessSyncClient.syncViaGoogleDrive(appCtx) }.getOrDefault(bundle)
            transientFlow.value = transientFlow.value.copy(isWitnessSyncing = false)
            publishWitnessLedger(bundle, "⛓️ บันทึกหลักฐาน & SHA-256 ลง Hash-Chain แล้ว")
        }
    }

    fun rematchDvrForWitnessCase(caseId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val dvrUriStr = CarHubAutomationPrefs.getDvrFolderTreeUri(appCtx)
            if (dvrUriStr.isBlank()) {
                transientFlow.value = transientFlow.value.copy(statusBanner = "กรุณาเลือกโฟลเดอร์ DVR กล้อง 360° ก่อน")
                return@launch
            }
            val ledger = WitnessAndDvrEngine.loadLedger(appCtx)
            val target = ledger.cases.firstOrNull { it.id == caseId } ?: return@launch
            val match = WitnessAndDvrEngine.findBestMatchingDvrSegment(
                WitnessAndDvrEngine.scanDvrTreeCandidates(appCtx, Uri.parse(dvrUriStr)),
                target.capturedAtEpochMs,
            )
            if (match == null) {
                transientFlow.value = transientFlow.value.copy(statusBanner = "ยังไม่พบไฟล์ DVR ที่เวลาตรงกับเหตุการณ์นี้")
                return@launch
            }
            val media = WitnessAndDvrEngine.extractContentAddressedEvidence(appCtx, Uri.parse(match.first.uriString), match.second)
            val updated = target.copy(
                imageSha256 = media.imageSha256,
                videoSha256 = media.videoSha256,
                localImagePath = media.imagePath,
                localVideoPath = media.videoPath,
                status = WitnessCaseStatus.SYNCED_READY,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
            var next = WitnessAndDvrEngine.appendBlockAndSave(appCtx, updated, WitnessBlockOp.ATTACH_MEDIA)
            next = runCatching { CarHubWitnessSyncClient.syncViaGoogleDrive(appCtx) }.getOrDefault(next)
            publishWitnessLedger(next, "⛓️ ดึงคลิป DVR 360° และผูก SHA-256 เข้ากับเหตุการณ์แล้ว")
        }
    }

    fun updateWitnessCase(updated: WitnessCase, op: WitnessBlockOp = WitnessBlockOp.UPDATE_DETAILS) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            var next = WitnessAndDvrEngine.appendBlockAndSave(
                appCtx,
                updated.copy(updatedAtEpochMs = System.currentTimeMillis()),
                op,
            )
            next = runCatching { CarHubWitnessSyncClient.syncViaGoogleDrive(appCtx) }.getOrDefault(next)
            publishWitnessLedger(next)
        }
    }

    fun deleteWitnessCase(caseId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val existing = WitnessAndDvrEngine.loadLedger(appCtx).cases.firstOrNull { it.id == caseId } ?: return@launch
            var next = WitnessAndDvrEngine.appendBlockAndSave(appCtx, existing, WitnessBlockOp.DELETE_CASE)
            next = runCatching { CarHubWitnessSyncClient.syncViaGoogleDrive(appCtx) }.getOrDefault(next)
            publishWitnessLedger(next, "ลบรายการหลักฐานแล้ว")
        }
    }

    fun syncWitnessViaDriveNow() {
        if (transientFlow.value.isWitnessSyncing) return
        transientFlow.value = transientFlow.value.copy(isWitnessSyncing = true)
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val next = CarHubWitnessSyncClient.syncViaGoogleDrive(appCtx)
            transientFlow.value = transientFlow.value.copy(isWitnessSyncing = false)
            publishWitnessLedger(next, "☁️⛓️ ซิงค์ Hash-Chain หลักฐานผ่าน Drive สำเร็จ (${next.cases.size} เคส)")
        }
    }

    fun syncWitnessViaLan(peerHost: String) {
        if (transientFlow.value.isWitnessSyncing) return
        transientFlow.value = transientFlow.value.copy(isWitnessSyncing = true)
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val res = CarHubWitnessSyncClient.syncFromLanPeer(appCtx, peerHost)
            transientFlow.value = transientFlow.value.copy(
                isWitnessSyncing = false,
                headUnitLanHost = CarHubAutomationPrefs.getHeadUnitLanHost(appCtx),
            )
            res.onSuccess { bundle ->
                publishWitnessLedger(bundle, "⚡⛓️ ซิงค์ Hash-Chain ผ่าน Wi-Fi รถสำเร็จ (${bundle.cases.size} เคส • SHA-256 ✓)")
            }.onFailure { err ->
                transientFlow.value = transientFlow.value.copy(statusBanner = err.message ?: "เชื่อมต่อ Wi-Fi จอรถไม่สำเร็จ")
            }
        }
    }

    fun downloadWitnessVideo(caseId: String) {
        if (transientFlow.value.isWitnessSyncing) return
        transientFlow.value = transientFlow.value.copy(isWitnessSyncing = true)
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val target = WitnessAndDvrEngine.loadLedger(appCtx).cases.firstOrNull { it.id == caseId }
            if (target == null) {
                transientFlow.value = transientFlow.value.copy(isWitnessSyncing = false)
                return@launch
            }
            val res = CarHubWitnessSyncClient.downloadVideoBlobVerified(
                context = appCtx,
                case = target,
                lanHostHint = CarHubAutomationPrefs.getHeadUnitLanHost(appCtx),
            )
            val refreshed = WitnessAndDvrEngine.loadLedger(appCtx)
            transientFlow.value = transientFlow.value.copy(isWitnessSyncing = false)
            res.onSuccess {
                publishWitnessLedger(refreshed, "ดาวน์โหลดคลิป MP4 และตรวจ SHA-256 ผ่าน ✓")
            }.onFailure { err ->
                transientFlow.value = transientFlow.value.copy(statusBanner = err.message ?: "ดึงคลิป MP4 ไม่สำเร็จ")
            }
        }
    }
}

private data class YearBundleA(
    val year: Int,
    val vehicles: List<VehicleEntity>,
    val fuelLogs: List<FuelLogEntity>,
    val trips: List<TripLogEntity>,
    val schedules: List<MaintenanceScheduleEntity>,
    val maintLogs: List<MaintenanceLogEntity>,
)

private data class YearBundleB(
    val obd: List<ObdTelemetryEntity>,
    val dtc: List<DtcLogEntity>,
    val parking: List<ParkingLogEntity>,
    val tolls: List<TollsOtherEntity>,
    val outbox: List<HubOutboxEntity>,
)
