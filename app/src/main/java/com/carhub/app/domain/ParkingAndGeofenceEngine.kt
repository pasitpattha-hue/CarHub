package com.carhub.app.domain

import com.carhub.app.data.local.EmergencyDocEntity
import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.MaintenanceScheduleEntity
import com.carhub.app.data.local.ParkingLogEntity
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.roundMoney
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class ParkingSaveDecision(
    val shouldNotifyUser: Boolean,
    val matchedGeofence: GeofenceEntity?,
    val parkingLog: ParkingLogEntity,
    val walkingNavigationUri: String,
)

object ParkingAndGeofenceEngine {
    private const val EARTH_RADIUS_METERS = 6_371_000.0

    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS_METERS * c
    }

    fun findSuppressingGeofence(
        lat: Double,
        lng: Double,
        geofences: List<GeofenceEntity>,
    ): GeofenceEntity? {
        return geofences.firstOrNull { fence ->
            fence.isActive &&
                fence.suppressParkingNotification &&
                distanceMeters(lat, lng, fence.lat, fence.lng) <= fence.radiusMeters
        }
    }

    fun findMatchingHomeGeofence(
        lat: Double,
        lng: Double,
        geofences: List<GeofenceEntity>,
    ): GeofenceEntity? {
        return geofences.firstOrNull { fence ->
            fence.isActive &&
                fence.labelType == com.carhub.app.data.model.GeofenceLabelType.HOME &&
                distanceMeters(lat, lng, fence.lat, fence.lng) <= fence.radiusMeters
        }
    }

    fun buildGoogleMapsWalkingUri(lat: Double, lng: Double): String =
        "https://www.google.com/maps/dir/?api=1&destination=$lat,$lng&travelmode=walking"

    fun evaluateAutoSaveParking(
        id: String,
        vehicleId: String,
        year: Int,
        lat: Double,
        lng: Double,
        geofences: List<GeofenceEntity>,
        triggerSource: TriggerSource,
        savedAtIso: String,
    ): ParkingSaveDecision {
        val matched = findSuppressingGeofence(lat, lng, geofences)
        val suppressed = matched != null
        val log = ParkingLogEntity(
            id = id,
            vehicleId = vehicleId,
            year = year,
            lat = lat,
            lng = lng,
            floorZonePillar = matched?.let { "Inside ${it.name}" } ?: "",
            triggerSource = triggerSource,
            suppressedByGeofence = suppressed,
            isActive = !suppressed,
            savedAt = savedAtIso,
            updatedAt = savedAtIso,
        )
        return ParkingSaveDecision(
            shouldNotifyUser = !suppressed,
            matchedGeofence = matched,
            parkingLog = log,
            walkingNavigationUri = buildGoogleMapsWalkingUri(lat, lng),
        )
    }
}

data class YearlyRolloverPackage(
    val fromYear: Int,
    val toYear: Int,
    val sheetName: String, // e.g. "2027_CarHub"
    val carriedVehicles: List<VehicleEntity>,
    val carriedSchedules: List<MaintenanceScheduleEntity>,
    val carriedGeofences: List<GeofenceEntity>,
    val carriedEmergencyDocs: List<EmergencyDocEntity>,
)

object YearlyRolloverManager {

    /**
     * Rolls over active Vehicles (latest ODO, tank capacity, gaugeTotalTicks, BT/OBD binding),
     * active MaintenanceSchedules, Geofences, and EmergencyDocs into `toYear` (YYYY_CarHub),
     * starting fresh logs for Fuel/Trips/OBD/DTC/MaintenanceLogs/Parking/Tolls/HubOutbox.
     */
    fun buildRolloverPackage(
        fromYear: Int,
        toYear: Int,
        vehicles: List<VehicleEntity>,
        schedules: List<MaintenanceScheduleEntity>,
        geofences: List<GeofenceEntity>,
        emergencyDocs: List<EmergencyDocEntity>,
        pendingTripsKmByVehicle: Map<String, Double> = emptyMap(),
        rolloverTimestampIso: String,
    ): YearlyRolloverPackage {
        require(toYear > fromYear) { "Target rollover year ($toYear) must be greater than source year ($fromYear)." }

        val carriedVehicles = vehicles.filter { it.isActive }.map { v ->
            val pendingKm = pendingTripsKmByVehicle[v.id] ?: 0.0
            val latestOdo = roundMoney(maxOf(v.currentOdoKm, v.lastConfirmedOdoKm + pendingKm))
            v.copy(
                id = "${v.id}_y$toYear",
                year = toYear,
                initialOdoKm = latestOdo,
                currentOdoKm = latestOdo,
                lastConfirmedOdoKm = latestOdo,
                updatedAt = rolloverTimestampIso,
            )
        }

        val idMap = vehicles.associate { it.id to "${it.id}_y$toYear" }

        val carriedSchedules = schedules.filter { it.isActive }.map { s ->
            val newVehicleId = idMap[s.vehicleId] ?: s.vehicleId
            s.copy(
                id = "${newVehicleId}_${s.itemKey}",
                vehicleId = newVehicleId,
                year = toYear,
                updatedAt = rolloverTimestampIso,
            )
        }

        return YearlyRolloverPackage(
            fromYear = fromYear,
            toYear = toYear,
            sheetName = "${toYear}_CarHub",
            carriedVehicles = carriedVehicles,
            carriedSchedules = carriedSchedules,
            carriedGeofences = geofences,
            carriedEmergencyDocs = emergencyDocs,
        )
    }
}
