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

enum class VisitedPlaceKind {
    HOME,
    WORK,
    CUSTOM,
    FREQUENT,
    PARKING_HISTORY,
    AUTO_CANDIDATE,
}

data class VisitedPlaceMatch(
    val id: String,
    val name: String,
    val subtitle: String,
    val lat: Double,
    val lng: Double,
    val kind: VisitedPlaceKind,
    val visitCount: Int,
    val matchScore: Int,
    val sourceGeofence: GeofenceEntity? = null,
    val candidateKey: String? = null,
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

    private val HOME_SYNONYMS = listOf("บ้าน", "กลับบ้าน", "home", "house", "ที่พัก", "คอนโด")
    private val WORK_SYNONYMS = listOf("ที่ทำงาน", "ทำงาน", "ออฟฟิศ", "บริษัท", "work", "office")
    private val CUSTOM_SYNONYMS = listOf("สถานที่ของฉัน", "ปักหมุด", "custom")
    private val GENERIC_PARKING_LABELS = setOf(
        "จุดจอด gps",
        "จุดจอด (พิกัดล่าสุด)",
        "จุดจอดรถ",
        "จุดจอดรถล่าสุด",
        "พิกัด gps ล่าสุด",
    )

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

    /** Counts all valid parking logs inside [place], including suppressed Home/Work visits. */
    fun totalVisitCountFor(place: GeofenceEntity, parkingLogs: List<ParkingLogEntity>): Int =
        parkingLogs.count { spot ->
            isValidCoordinate(spot.lat, spot.lng) &&
                ParkingAndGeofenceEngine.distanceMeters(spot.lat, spot.lng, place.lat, place.lng) <= place.radiusMeters
        }

    private fun tierOrder(labelType: GeofenceLabelType): Int = when (labelType) {
        GeofenceLabelType.HOME -> 0
        GeofenceLabelType.WORK -> 1
        GeofenceLabelType.CUSTOM -> 2
        GeofenceLabelType.FREQUENT -> 3
    }

    /** All active saved places ordered HOME -> WORK -> CUSTOM -> FREQUENT (then visits desc, name asc). */
    fun rankAllSavedPlaces(
        places: List<GeofenceEntity>,
        parkingLogs: List<ParkingLogEntity>,
    ): List<Pair<GeofenceEntity, Int>> =
        places
            .filter { it.isActive && isValidCoordinate(it.lat, it.lng) }
            .map { it to totalVisitCountFor(it, parkingLogs) }
            .sortedWith(
                compareBy<Pair<GeofenceEntity, Int>> { tierOrder(it.first.labelType) }
                    .thenByDescending { it.second }
                    .thenBy { it.first.name }
            )

    private fun labelTypePrefixAndLabel(labelType: GeofenceLabelType, placeCategory: String): String = when (labelType) {
        GeofenceLabelType.HOME -> "บ้าน"
        GeofenceLabelType.WORK -> "ที่ทำงาน"
        GeofenceLabelType.CUSTOM -> "สถานที่ที่บันทึก"
        GeofenceLabelType.FREQUENT -> categoryLabel(placeCategory)
    }

    private fun synonymsFor(labelType: GeofenceLabelType): List<String> = when (labelType) {
        GeofenceLabelType.HOME -> HOME_SYNONYMS
        GeofenceLabelType.WORK -> WORK_SYNONYMS
        GeofenceLabelType.CUSTOM -> CUSTOM_SYNONYMS
        GeofenceLabelType.FREQUENT -> emptyList()
    }

    private fun tierBonus(labelType: GeofenceLabelType): Int = when (labelType) {
        GeofenceLabelType.HOME -> 20
        GeofenceLabelType.WORK -> 15
        GeofenceLabelType.CUSTOM -> 10
        GeofenceLabelType.FREQUENT -> 5
    }

    private fun kindFor(labelType: GeofenceLabelType): VisitedPlaceKind = when (labelType) {
        GeofenceLabelType.HOME -> VisitedPlaceKind.HOME
        GeofenceLabelType.WORK -> VisitedPlaceKind.WORK
        GeofenceLabelType.CUSTOM -> VisitedPlaceKind.CUSTOM
        GeofenceLabelType.FREQUENT -> VisitedPlaceKind.FREQUENT
    }

    /**
     * Searches saved geofences (Home, Work, Custom, Frequent) and meaningful past parking labels
     * so previously visited places always appear ahead of remote OpenStreetMap search results.
     */
    fun searchVisitedPlaces(
        query: String,
        geofences: List<GeofenceEntity>,
        parkingLogs: List<ParkingLogEntity>,
        @Suppress("UNUSED_PARAMETER") placeCandidates: List<PlaceCandidate> = emptyList(),
    ): List<VisitedPlaceMatch> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) return emptyList()

        val matches = mutableListOf<VisitedPlaceMatch>()
        val matchedGeofences = mutableListOf<GeofenceEntity>()

        geofences
            .filter { it.isActive && isValidCoordinate(it.lat, it.lng) }
            .forEach { place ->
                val nameLow = place.name.trim().lowercase(Locale.ROOT)
                val noteLow = place.placeNote.trim().lowercase(Locale.ROOT)
                val catKeyLow = place.placeCategory.trim().lowercase(Locale.ROOT)
                val catLabelLow = categoryLabel(place.placeCategory).lowercase(Locale.ROOT)
                val synonyms = synonymsFor(place.labelType)

                val baseScore = when {
                    nameLow == q || synonyms.any { it == q } -> 100
                    nameLow.startsWith(q) || synonyms.any { it.startsWith(q) } -> 80
                    nameLow.contains(q) || synonyms.any { it.contains(q) } -> 60
                    noteLow.contains(q) || catKeyLow.contains(q) || (place.placeCategory.isNotBlank() && catLabelLow.contains(q)) -> 45
                    else -> 0
                }

                if (baseScore > 0) {
                    val visits = totalVisitCountFor(place, parkingLogs)
                    val subtitleParts = buildList {
                        add(labelTypePrefixAndLabel(place.labelType, place.placeCategory))
                        if (visits > 0) add("เคยไป $visits ครั้ง")
                        if (place.placeNote.isNotBlank()) add(place.placeNote)
                    }
                    matches += VisitedPlaceMatch(
                        id = "gf_${place.id}",
                        name = place.name,
                        subtitle = subtitleParts.joinToString(" • "),
                        lat = place.lat,
                        lng = place.lng,
                        kind = kindFor(place.labelType),
                        visitCount = visits,
                        matchScore = baseScore + tierBonus(place.labelType) + minOf(visits, 20),
                        sourceGeofence = place,
                    )
                    matchedGeofences += place
                }
            }

        // Group meaningful past parking spots matching query and deduplicate near already-matched geofences
        val namedSpots = parkingLogs.filter { spot ->
            val labelLow = spot.floorZonePillar.trim().lowercase(Locale.ROOT)
            labelLow.isNotBlank() &&
                labelLow !in GENERIC_PARKING_LABELS &&
                isValidCoordinate(spot.lat, spot.lng) &&
                labelLow.contains(q) &&
                matchedGeofences.none { gf ->
                    ParkingAndGeofenceEngine.distanceMeters(spot.lat, spot.lng, gf.lat, gf.lng) <= maxOf(gf.radiusMeters, 150.0)
                }
        }

        val clusters = mutableListOf<MutableList<ParkingLogEntity>>()
        val centroids = mutableListOf<Pair<Double, Double>>()
        namedSpots.sortedByDescending { it.savedAt }.forEach { spot ->
            val idx = centroids.indexOfFirst { (cLat, cLng) ->
                ParkingAndGeofenceEngine.distanceMeters(spot.lat, spot.lng, cLat, cLng) <= DEFAULT_CLUSTER_RADIUS_M
            }
            if (idx >= 0) {
                val members = clusters[idx].apply { add(spot) }
                centroids[idx] = members.sumOf { it.lat } / members.size to members.sumOf { it.lng } / members.size
            } else {
                clusters += mutableListOf(spot)
                centroids += spot.lat to spot.lng
            }
        }

        clusters.forEachIndexed { idx, members ->
            val (cLat, cLng) = centroids[idx]
            val representative = members.maxByOrNull { it.savedAt } ?: return@forEachIndexed
            val label = representative.floorZonePillar.trim()
            val labelLow = label.lowercase(Locale.ROOT)
            val baseScore = when {
                labelLow == q -> 70
                labelLow.startsWith(q) -> 55
                else -> 40
            }
            val count = members.size
            val lastDate = representative.savedAt.take(10)
            matches += VisitedPlaceMatch(
                id = "pk_${candidateKey(cLat, cLng)}_${labelLow.hashCode()}",
                name = label,
                subtitle = "เคยจอด $count ครั้ง • ล่าสุด $lastDate",
                lat = cLat,
                lng = cLng,
                kind = VisitedPlaceKind.PARKING_HISTORY,
                visitCount = count,
                matchScore = baseScore + minOf(count, 15),
                candidateKey = candidateKey(cLat, cLng),
            )
        }

        return matches.sortedWith(
            compareByDescending<VisitedPlaceMatch> { it.matchScore }
                .thenByDescending { it.visitCount }
                .thenBy { it.name }
        )
    }

    /** Returns true if a remote map search coordinate duplicates any local visited/saved match. */
    fun isNearAnyVisitedMatch(
        lat: Double,
        lng: Double,
        localMatches: List<VisitedPlaceMatch>,
        radiusM: Double = 150.0,
    ): Boolean = localMatches.any { m ->
        ParkingAndGeofenceEngine.distanceMeters(lat, lng, m.lat, m.lng) <= radiusM
    }

    private fun isValidCoordinate(lat: Double, lng: Double): Boolean =
        lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0)
}
