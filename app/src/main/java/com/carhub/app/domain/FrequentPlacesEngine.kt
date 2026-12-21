package com.carhub.app.domain

import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.ParkingLogEntity
import com.carhub.app.data.model.GeofenceLabelType
import java.util.Locale

data class PlaceCategory(
    val key: String,
    val labelTh: String,
    val osmTags: Map<String, String>,
)

/** A repeatedly visited spot (from parking history) that is not yet a saved place. */
data class PlaceCandidate(
    val key: String,
    val lat: Double,
    val lng: Double,
    val visitCount: Int,
    val lastVisitIso: String,
)

/**
 * Local-first "frequent places" detection:
 * clusters real parking spots (excluding Home/Work-suppressed ones) and suggests places visited
 * at least [DEFAULT_MIN_VISITS] times so the driver can confirm, name, and navigate to them.
 */
object FrequentPlacesEngine {
    const val DEFAULT_MIN_VISITS = 3
    const val DEFAULT_CLUSTER_RADIUS_M = 150.0
    const val DEFAULT_PLACE_RADIUS_M = 150.0

    val PLACE_CATEGORIES: List<PlaceCategory> = listOf(
        PlaceCategory("restaurant", "ร้านอาหาร", mapOf("amenity" to "restaurant")),
        PlaceCategory("cafe", "คาเฟ่", mapOf("amenity" to "cafe")),
        PlaceCategory("fuel", "ปั๊มน้ำมัน", mapOf("amenity" to "fuel")),
        PlaceCategory("parking", "ที่จอดรถ", mapOf("amenity" to "parking")),
        PlaceCategory("convenience", "ร้านสะดวกซื้อ", mapOf("shop" to "convenience")),
        PlaceCategory("mall", "ห้าง", mapOf("shop" to "mall")),
        PlaceCategory("marketplace", "ตลาด", mapOf("amenity" to "marketplace")),
        PlaceCategory("car_repair", "อู่ซ่อมรถ", mapOf("shop" to "car_repair")),
        PlaceCategory("car_wash", "ล้างรถ", mapOf("amenity" to "car_wash")),
        PlaceCategory("hospital", "โรงพยาบาล", mapOf("amenity" to "hospital")),
        PlaceCategory("school", "โรงเรียน", mapOf("amenity" to "school")),
        PlaceCategory("temple", "วัด", mapOf("amenity" to "place_of_worship", "religion" to "buddhist")),
        PlaceCategory("office", "ออฟฟิศ", mapOf("office" to "company")),
        PlaceCategory("other", "อื่น ๆ", emptyMap()),
    )

    fun categoryByKey(key: String): PlaceCategory? = PLACE_CATEGORIES.firstOrNull { it.key == key }

    fun categoryLabel(key: String): String = categoryByKey(key)?.labelTh ?: "ไม่ระบุประเภท"

    /** Stable key (≈110 m grid) so a dismissed suggestion stays dismissed across app restarts. */
    fun candidateKey(lat: Double, lng: Double): String =
        String.format(Locale.US, "%.3f,%.3f", lat, lng)

    fun detectCandidates(
        parkingLogs: List<ParkingLogEntity>,
        places: List<GeofenceEntity>,
        dismissedKeys: Set<String> = emptySet(),
        minVisits: Int = DEFAULT_MIN_VISITS,
        clusterRadiusM: Double = DEFAULT_CLUSTER_RADIUS_M,
    ): List<PlaceCandidate> {
        val spots = parkingLogs
            .filter { !it.suppressedByGeofence && isValidCoordinate(it.lat, it.lng) }
            .sortedBy { it.savedAt }
        if (spots.isEmpty()) return emptyList()

        val clusters = mutableListOf<MutableList<ParkingLogEntity>>()
        val centroids = mutableListOf<Pair<Double, Double>>()
        spots.forEach { spot ->
            val idx = centroids.indexOfFirst { (cLat, cLng) ->
                ParkingAndGeofenceEngine.distanceMeters(spot.lat, spot.lng, cLat, cLng) <= clusterRadiusM
            }
            if (idx >= 0) {
                val members = clusters[idx].apply { add(spot) }
                centroids[idx] = members.sumOf { it.lat } / members.size to members.sumOf { it.lng } / members.size
            } else {
                clusters += mutableListOf(spot)
                centroids += spot.lat to spot.lng
            }
        }

        val activeFences = places.filter { it.isActive }
        return clusters.indices
            .asSequence()
            .filter { clusters[it].size >= minVisits }
            .map { i ->
                val (cLat, cLng) = centroids[i]
                PlaceCandidate(
                    key = candidateKey(cLat, cLng),
                    lat = cLat,
                    lng = cLng,
                    visitCount = clusters[i].size,
                    lastVisitIso = clusters[i].maxOf { it.savedAt },
                )
            }
            .filter { it.key !in dismissedKeys }
            .filter { c ->
                activeFences.none { fence ->
                    ParkingAndGeofenceEngine.distanceMeters(c.lat, c.lng, fence.lat, fence.lng) <= fence.radiusMeters + 50.0
                }
            }
            .sortedWith(compareByDescending<PlaceCandidate> { it.visitCount }.thenByDescending { it.lastVisitIso })
            .toList()
    }

    fun visitCountFor(place: GeofenceEntity, parkingLogs: List<ParkingLogEntity>): Int =
        parkingLogs.count { spot ->
            !spot.suppressedByGeofence &&
                ParkingAndGeofenceEngine.distanceMeters(spot.lat, spot.lng, place.lat, place.lng) <= place.radiusMeters
        }

    /** Saved FREQUENT places ordered by real visit count (most visited first), then name. */
    fun rankPlaces(places: List<GeofenceEntity>, parkingLogs: List<ParkingLogEntity>): List<Pair<GeofenceEntity, Int>> =
        places
            .filter { it.labelType == GeofenceLabelType.FREQUENT && it.isActive }
            .map { it to visitCountFor(it, parkingLogs) }
            .sortedWith(compareByDescending<Pair<GeofenceEntity, Int>> { it.second }.thenBy { it.first.name })

    private fun isValidCoordinate(lat: Double, lng: Double): Boolean =
        lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0)
}
