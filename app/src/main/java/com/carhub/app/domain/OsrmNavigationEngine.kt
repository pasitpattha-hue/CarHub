package com.carhub.app.domain

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sqrt

data class NavPoint(val lat: Double, val lng: Double)

data class NavStep(
    val type: String,
    val modifier: String,
    val roadName: String,
    val distanceM: Double,
    val lat: Double,
    val lng: Double,
    val roundaboutExit: Int? = null,
    /** Distance from route start to this maneuver along the route geometry. */
    val alongRouteM: Double = 0.0,
)

data class NavRoute(
    val points: List<NavPoint>,
    val distanceM: Double,
    val durationS: Double,
    val steps: List<NavStep>,
    /** Cumulative distance (m) from the first point to each point. Same size as [points]. */
    val cumulativeM: List<Double>,
)

data class NavProgress(
    val alongRouteM: Double,
    val offRouteM: Double,
    val remainingM: Double,
    val remainingS: Double,
    val nextStep: NavStep?,
    val distanceToNextStepM: Double,
    val arrived: Boolean,
)

/**
 * Pure OSRM (Open Source Routing Machine) helpers — no API key needed.
 * Network calls live in [com.carhub.app.service.CarHubNavigator]; everything here is unit-testable.
 */
object OsrmNavigationEngine {
    const val OSRM_BASE_URL = "https://router.project-osrm.org"
    const val ARRIVAL_RADIUS_M = 35.0
    const val OFF_ROUTE_THRESHOLD_M = 70.0

    fun buildRouteUrl(fromLat: Double, fromLng: Double, toLat: Double, toLng: Double): String =
        String.format(
            Locale.US,
            "%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson&steps=true",
            OSRM_BASE_URL,
            fromLng,
            fromLat,
            toLng,
            toLat,
        )

    fun parseRoute(json: String): NavRoute? = runCatching {
        val root = JSONObject(json)
        if (root.optString("code") != "Ok") return null
        val route = root.optJSONArray("routes")?.optJSONObject(0) ?: return null
        val coords = route.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return null
        val points = buildList {
            for (i in 0 until coords.length()) {
                val pair = coords.optJSONArray(i) ?: continue
                add(NavPoint(lat = pair.optDouble(1), lng = pair.optDouble(0)))
            }
        }.filter { it.lat.isFinite() && it.lng.isFinite() }
        if (points.size < 2) return null

        val cumulative = ArrayList<Double>(points.size).apply { add(0.0) }
        for (i in 1 until points.size) {
            cumulative.add(
                cumulative[i - 1] + ParkingAndGeofenceEngine.distanceMeters(
                    points[i - 1].lat,
                    points[i - 1].lng,
                    points[i].lat,
                    points[i].lng,
                )
            )
        }

        val steps = buildList {
            val legs = route.optJSONArray("legs")
            for (l in 0 until (legs?.length() ?: 0)) {
                val legSteps = legs!!.optJSONObject(l)?.optJSONArray("steps") ?: continue
                for (s in 0 until legSteps.length()) {
                    val st = legSteps.optJSONObject(s) ?: continue
                    val man = st.optJSONObject("maneuver") ?: continue
                    val loc = man.optJSONArray("location") ?: continue
                    val lat = loc.optDouble(1)
                    val lng = loc.optDouble(0)
                    val nearestIdx = nearestPointIndex(points, lat, lng)
                    add(
                        NavStep(
                            type = man.optString("type"),
                            modifier = man.optString("modifier"),
                            roadName = st.optString("name").trim(),
                            distanceM = st.optDouble("distance", 0.0),
                            lat = lat,
                            lng = lng,
                            roundaboutExit = if (man.has("exit")) man.optInt("exit") else null,
                            alongRouteM = cumulative[nearestIdx],
                        )
                    )
                }
            }
        }

        NavRoute(
            points = points,
            distanceM = route.optDouble("distance", cumulative.last()),
            durationS = route.optDouble("duration", 0.0),
            steps = steps,
            cumulativeM = cumulative,
        )
    }.getOrNull()

    private fun nearestPointIndex(points: List<NavPoint>, lat: Double, lng: Double): Int {
        var best = 0
        var bestD = Double.MAX_VALUE
        points.forEachIndexed { i, p ->
            val d = ParkingAndGeofenceEngine.distanceMeters(lat, lng, p.lat, p.lng)
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return best
    }

    /** Projects the car onto the nearest route segment and derives remaining distance/time + next maneuver. */
    fun computeProgress(route: NavRoute, lat: Double, lng: Double): NavProgress {
        val pts = route.points
        var bestOff = Double.MAX_VALUE
        var bestAlong = 0.0
        val mPerDegLat = 111_320.0
        val mPerDegLng = 111_320.0 * cos(Math.toRadians(lat))
        for (i in 0 until pts.size - 1) {
            val ax = (pts[i].lng - lng) * mPerDegLng
            val ay = (pts[i].lat - lat) * mPerDegLat
            val bx = (pts[i + 1].lng - lng) * mPerDegLng
            val by = (pts[i + 1].lat - lat) * mPerDegLat
            val dx = bx - ax
            val dy = by - ay
            val segLen2 = dx * dx + dy * dy
            val t = if (segLen2 <= 0.0) 0.0 else (-(ax * dx + ay * dy) / segLen2).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            val off = sqrt(px * px + py * py)
            if (off < bestOff) {
                bestOff = off
                val segLenM = route.cumulativeM[i + 1] - route.cumulativeM[i]
                bestAlong = route.cumulativeM[i] + t * segLenM
            }
        }
        val totalM = route.cumulativeM.last()
        val remainingM = (totalM - bestAlong).coerceAtLeast(0.0)
        val last = pts.last()
        val toDestM = ParkingAndGeofenceEngine.distanceMeters(lat, lng, last.lat, last.lng)
        val remainingS = if (totalM > 0.0) route.durationS * (remainingM / totalM) else 0.0
        val next = route.steps.firstOrNull { it.type != "depart" && it.alongRouteM > bestAlong + 5.0 }
            ?: route.steps.lastOrNull()
        return NavProgress(
            alongRouteM = bestAlong,
            offRouteM = bestOff,
            remainingM = remainingM,
            remainingS = remainingS,
            nextStep = next,
            distanceToNextStepM = next?.let { (it.alongRouteM - bestAlong).coerceAtLeast(0.0) } ?: remainingM,
            arrived = toDestM <= ARRIVAL_RADIUS_M || remainingM <= ARRIVAL_RADIUS_M,
        )
    }

    fun thaiInstruction(step: NavStep?): String {
        if (step == null) return "ตรงไป"
        val turn = when (step.modifier) {
            "left" -> "เลี้ยวซ้าย"
            "right" -> "เลี้ยวขวา"
            "slight left" -> "เบี่ยงซ้าย"
            "slight right" -> "เบี่ยงขวา"
            "sharp left" -> "เลี้ยวซ้ายหักศอก"
            "sharp right" -> "เลี้ยวขวาหักศอก"
            "uturn" -> "กลับรถ"
            else -> "ตรงไป"
        }
        val side = when {
            step.modifier.contains("left") -> "ชิดซ้าย"
            step.modifier.contains("right") -> "ชิดขวา"
            else -> "ตรงไป"
        }
        val action = when (step.type) {
            "arrive" -> return "ถึงจุดหมาย"
            "depart" -> "ออกเดินทาง"
            "roundabout", "rotary" -> step.roundaboutExit?.let { "เข้าวงเวียน ออกทางที่ $it" } ?: "เข้าวงเวียน"
            "exit roundabout", "exit rotary" -> "ออกจากวงเวียน"
            "on ramp" -> "ขึ้นทางลาด $side"
            "off ramp" -> "ออกทางลาด $side"
            "fork" -> "ทางแยก $side"
            "merge" -> "รวมเลน $side"
            "continue", "new name", "notification" -> if (step.modifier == "uturn") "กลับรถ" else turn
            else -> turn
        }
        return if (step.roadName.isNotBlank()) "$action เข้าสู่ ${step.roadName}" else action
    }

    fun formatDistanceTh(meters: Double): String =
        if (meters >= 1000.0) String.format(Locale.US, "%.1f กม.", meters / 1000.0)
        else "${(kotlin.math.round(meters / 10.0) * 10).toInt()} ม."

    fun formatEta(remainingS: Double, nowEpochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(nowEpochMs + (remainingS * 1000).toLong())
            .atZone(zone)
            .format(DateTimeFormatter.ofPattern("HH:mm"))

    fun formatDurationTh(seconds: Double): String {
        val mins = kotlin.math.ceil(seconds / 60.0).toInt().coerceAtLeast(1)
        return if (mins >= 60) "${mins / 60} ชม. ${mins % 60} นาที" else "$mins นาที"
    }
}
