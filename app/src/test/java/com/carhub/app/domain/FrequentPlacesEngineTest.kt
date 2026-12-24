package com.carhub.app.domain

import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.ParkingLogEntity
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.TriggerSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrequentPlacesEngineTest {

    private fun park(id: String, lat: Double, lng: Double, savedAt: String, suppressed: Boolean = false) = ParkingLogEntity(
        id = id,
        vehicleId = "v1",
        year = 2026,
        lat = lat,
        lng = lng,
        suppressedByGeofence = suppressed,
        savedAt = savedAt,
        updatedAt = savedAt,
        triggerSource = TriggerSource.MANUAL,
    )

    @Test
    fun `detectCandidates clusters repeated spots and excludes suppressed, saved, and dismissed`() {
        val logs = listOf(
            // Cluster A: 4 visits (valid candidate)
            park("a1", 13.7600, 100.5300, "2026-12-01T10:00:00Z"),
            park("a2", 13.7602, 100.5301, "2026-12-02T10:00:00Z"),
            park("a3", 13.7601, 100.5302, "2026-12-03T10:00:00Z"),
            park("a4", 13.7599, 100.5299, "2026-12-04T10:00:00Z"),
            // Cluster B: only 2 visits (below minVisits = 3)
            park("b1", 13.7700, 100.5400, "2026-12-01T10:00:00Z"),
            park("b2", 13.7701, 100.5401, "2026-12-02T10:00:00Z"),
            // Cluster C: suppressed by Home geofence (ignored)
            park("c1", 13.7800, 100.5500, "2026-12-01T10:00:00Z", suppressed = true),
            park("c2", 13.7800, 100.5500, "2026-12-02T10:00:00Z", suppressed = true),
            park("c3", 13.7800, 100.5500, "2026-12-03T10:00:00Z", suppressed = true),
            // Cluster D: already inside a saved FREQUENT place (excluded)
            park("d1", 13.7900, 100.5600, "2026-12-01T10:00:00Z"),
            park("d2", 13.7901, 100.5600, "2026-12-02T10:00:00Z"),
            park("d3", 13.7902, 100.5600, "2026-12-03T10:00:00Z"),
        )
        val savedPlace = GeofenceEntity(
            id = "p1",
            name = "Cafe",
            labelType = GeofenceLabelType.FREQUENT,
            lat = 13.7901,
            lng = 100.5600,
            radiusMeters = 150.0,
            suppressParkingNotification = false,
            updatedAt = "2026-12-01T00:00:00Z",
        )

        val candidates = FrequentPlacesEngine.detectCandidates(logs, listOf(savedPlace))
        assertEquals(1, candidates.size)
        assertEquals(4, candidates[0].visitCount)

        val afterDismiss = FrequentPlacesEngine.detectCandidates(logs, listOf(savedPlace), dismissedKeys = setOf(candidates[0].key))
        assertTrue(afterDismiss.isEmpty())

        val ranked = FrequentPlacesEngine.rankPlaces(listOf(savedPlace), logs)
        assertEquals(1, ranked.size)
        assertEquals(3, ranked[0].second)
    }

    @Test
    fun `OSM place tags and GPX privacy clipping treat FREQUENT as public`() {
        val tags = OsmRoadContributorEngine.buildPlaceOsmTags("  ร้านกาแฟ   เดโม ", "cafe", "ทางเข้าด้านข้าง")
        assertEquals("ร้านกาแฟ เดโม", tags["name"])
        assertEquals("cafe", tags["amenity"])
        assertEquals("ทางเข้าด้านข้าง", tags["description"])

        val url = OsmRoadContributorEngine.buildOsmEditorUrl(13.7563, 100.5018)
        assertTrue(url.startsWith("https://www.openstreetmap.org/edit?editor=id&"))
        assertTrue(url.contains("lat=13.756300&lon=100.501800"))

        val home = GeofenceEntity("h1", "Home", GeofenceLabelType.HOME, 13.7000, 100.5000, 150.0, true, true, "")
        val freq = GeofenceEntity("f1", "Market", GeofenceLabelType.FREQUENT, 13.7500, 100.5500, 150.0, false, true, "")
        val pts = listOf(
            GpxTrackPoint(13.7000, 100.5000, 0.0, 0f, "2026-12-01T08:00:00Z"),
            GpxTrackPoint(13.7500, 100.5500, 20.0, 90f, "2026-12-01T08:20:00Z"),
        )
        val clipped = OsmRoadContributorEngine.clipTrackPointsOutsidePrivateGeofences(pts, listOf(home, freq))
        assertEquals(1, clipped.size)
        assertEquals(13.7500, clipped[0].lat, 0.0001)
    }

    @Test
    fun `searchVisitedPlaces prioritizes Home, Work, Frequent, and deduplicated parking history`() {
        val home = GeofenceEntity("h1", "บ้านสุขุมวิท", GeofenceLabelType.HOME, 13.7000, 100.5000, 150.0, true, true, "2026-12-01T00:00:00Z")
        val work = GeofenceEntity("w1", "ออฟฟิศอโศก", GeofenceLabelType.WORK, 13.7380, 100.5600, 150.0, true, true, "2026-12-01T00:00:00Z")
        val custom = GeofenceEntity("c1", "บ้านคุณแม่", GeofenceLabelType.CUSTOM, 13.8000, 100.6000, 150.0, false, true, "2026-12-01T00:00:00Z")
        val freq = GeofenceEntity("f1", "ร้านกาแฟประจำ", GeofenceLabelType.FREQUENT, 13.7500, 100.5500, 150.0, false, true, "2026-12-01T00:00:00Z", placeCategory = "cafe")

        val logs = listOf(
            park("hp1", 13.7001, 100.5001, "2026-12-10T20:00:00Z", suppressed = true).copy(floorZonePillar = "บ้านสุขุมวิท"),
            park("hp2", 13.7002, 100.5000, "2026-12-11T20:00:00Z", suppressed = true),
            park("pk1", 13.7650, 100.5380, "2026-12-08T12:00:00Z").copy(floorZonePillar = "เซ็นทรัลพระราม 9 ชั้น B2"),
            park("pk2", 13.7651, 100.5381, "2026-12-12T12:30:00Z").copy(floorZonePillar = "เซ็นทรัลพระราม 9 ชั้น B2"),
        )
        val allPlaces = listOf(freq, custom, work, home)

        // Thai & English synonym matching puts HOME first
        val homeThai = FrequentPlacesEngine.searchVisitedPlaces("บ้าน", allPlaces, logs)
        assertEquals("h1", homeThai.first().sourceGeofence?.id)
        assertEquals(VisitedPlaceKind.HOME, homeThai.first().kind)
        // Parking log hp1 inside home geofence must be deduplicated out of PARKING_HISTORY
        assertTrue(homeThai.none { it.kind == VisitedPlaceKind.PARKING_HISTORY })

        val homeEn = FrequentPlacesEngine.searchVisitedPlaces("home", allPlaces, logs)
        assertEquals("h1", homeEn.first().sourceGeofence?.id)
        assertEquals(2, homeEn.first().visitCount)

        // Work synonyms
        val workRes = FrequentPlacesEngine.searchVisitedPlaces("work", allPlaces, logs)
        assertEquals("w1", workRes.first().sourceGeofence?.id)
        val officeRes = FrequentPlacesEngine.searchVisitedPlaces("ออฟฟิศ", allPlaces, logs)
        assertEquals("w1", officeRes.first().sourceGeofence?.id)

        // Named parking history grouped with visit count
        val mallRes = FrequentPlacesEngine.searchVisitedPlaces("เซ็นทรัล", allPlaces, logs)
        assertEquals(1, mallRes.size)
        assertEquals(VisitedPlaceKind.PARKING_HISTORY, mallRes.first().kind)
        assertEquals(2, mallRes.first().visitCount)
        assertTrue(FrequentPlacesEngine.isNearAnyVisitedMatch(13.7652, 100.5382, mallRes))

        // rankAllSavedPlaces orders HOME -> WORK -> CUSTOM -> FREQUENT
        val ordered = FrequentPlacesEngine.rankAllSavedPlaces(allPlaces, logs).map { it.first.id }
        assertEquals(listOf("h1", "w1", "c1", "f1"), ordered)
    }
}
