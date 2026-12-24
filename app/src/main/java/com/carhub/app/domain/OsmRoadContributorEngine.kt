package com.carhub.app.domain

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.ParkingLogEntity
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.ui.components.buildPreferredBrowserUrlIntent
import java.io.File

data class GpxTrackPoint(
    val lat: Double,
    val lng: Double,
    val speedKmh: Double,
    val headingDeg: Float?,
    val timeIso: String,
)

/**
 * Local-First OpenStreetMap (OSM) Daily Contributor:
 * - Captures continuous GPX breadcrumbs during trips and automatically clips any points inside
 *   private Home (min 200m buffer) & Work Geofences before export/share.
 * - Infers standard OSM parking tags (`amenity=parking`, `parking=multi-storey|underground|surface`,
 *   `fee=yes|no`) from logged parking spots so drivers can contribute real entrances & lots to OSM.
 */
object OsmRoadContributorEngine {

    private const val GPX_DIR = "osm_gpx"

    fun clipTrackPointsOutsidePrivateGeofences(
        points: List<GpxTrackPoint>,
        geofences: List<GeofenceEntity>,
        minHomeBufferMeters: Double = 200.0,
    ): List<GpxTrackPoint> {
        if (points.isEmpty()) return emptyList()
        val activeFences = geofences.filter { it.isActive && it.labelType != GeofenceLabelType.FREQUENT }
        if (activeFences.isEmpty()) return points

        return points.filter { pt ->
            activeFences.none { fence ->
                val buffer = when (fence.labelType) {
                    GeofenceLabelType.HOME -> maxOf(fence.radiusMeters, minHomeBufferMeters)
                    GeofenceLabelType.WORK, GeofenceLabelType.CUSTOM -> fence.radiusMeters.coerceAtLeast(100.0)
                    GeofenceLabelType.FREQUENT -> 0.0
                }
                ParkingAndGeofenceEngine.distanceMeters(pt.lat, pt.lng, fence.lat, fence.lng) <= buffer
            }
        }
    }

    private fun escapeXml(value: String): String =
        value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    fun buildGpxXml(tripId: String, points: List<GpxTrackPoint>): String {
        val safeName = escapeXml("CarHub Trip $tripId (Privacy-Clipped)")
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<gpx version="1.1" creator="CarHub Local-First" xmlns="http://www.topografix.com/GPX/1/1">""")
            appendLine("  <trk>")
            appendLine("    <name>$safeName</name>")
            appendLine("    <trkseg>")
            points.forEach { pt ->
                val latStr = "%.6f".format(java.util.Locale.US, pt.lat)
                val lngStr = "%.6f".format(java.util.Locale.US, pt.lng)
                appendLine("""      <trkpt lat="$latStr" lon="$lngStr">""")
                if (pt.timeIso.isNotBlank()) {
                    appendLine("        <time>${escapeXml(pt.timeIso)}</time>")
                }
                appendLine("      </trkpt>")
            }
            appendLine("    </trkseg>")
            appendLine("  </trk>")
            appendLine("</gpx>")
        }
    }

    fun getTripGpxFile(context: Context, tripId: String): File {
        val dir = File(context.applicationContext.filesDir, GPX_DIR).apply {
            if (!exists()) mkdirs()
        }
        return File(dir, "$tripId.gpx")
    }

    fun saveClippedTripGpx(
        context: Context,
        tripId: String,
        points: List<GpxTrackPoint>,
        geofences: List<GeofenceEntity>,
    ): File? {
        val clipped = clipTrackPointsOutsidePrivateGeofences(points, geofences)
        if (clipped.size < 2) return null
        val file = getTripGpxFile(context, tripId)
        file.writeText(buildGpxXml(tripId, clipped))
        return file
    }

    fun shareTripGpxToOsm(context: Context, tripId: String) {
        val file = getTripGpxFile(context, tripId)
        if (!file.exists()) {
            Toast.makeText(context, "ทริปนี้ยังไม่มีเส้นทาง .GPX นอกเขตบ้าน", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/gpx+xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "CarHub Privacy-Clipped GPX Track ($tripId)")
            putExtra(Intent.EXTRA_TEXT, "OpenStreetMap Public GPX Trace (อัปโหลดได้ที่ openstreetmap.org/traces/new)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(Intent.createChooser(shareIntent, "แชร์ .GPX ช่วย OpenStreetMap").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun inferParkingOsmTags(spot: ParkingLogEntity): Map<String, String> {
        val raw = spot.floorZonePillar.trim()
        val parkingStructure = when {
            Regex("""(?i)\bB[1-9]\d*\b|ใต้ดิน|underground""").containsMatchIn(raw) -> "underground"
            Regex("""(?i)\b\d+F\b|\bFL\b|ชั้น|อาคาร|deck|multi""").containsMatchIn(raw) -> "multi-storey"
            else -> "surface"
        }
        val tags = linkedMapOf(
            "amenity" to "parking",
            "parking" to parkingStructure,
        )
        if (spot.parkingFee > 0.0) {
            tags["fee"] = "yes"
        } else if (raw.contains("ฟรี", ignoreCase = true) || raw.contains("free", ignoreCase = true)) {
            tags["fee"] = "no"
        }
        return tags
    }

    fun openOsmContributeForParking(context: Context, spot: ParkingLogEntity) {
        val tags = inferParkingOsmTags(spot)
        val tagLines = tags.entries.joinToString("\n") { "${it.key}=${it.value}" }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("CarHub OSM Parking Tags", tagLines))
        Toast.makeText(
            context,
            "คัดลอกแท็ก OSM (${tags["parking"]}) แล้ว — กำลังเปิด OpenStreetMap ณ จุดจอด",
            Toast.LENGTH_LONG,
        ).show()

        val latStr = "%.6f".format(java.util.Locale.US, spot.lat)
        val lngStr = "%.6f".format(java.util.Locale.US, spot.lng)
        val url = "https://www.openstreetmap.org/?mlat=$latStr&mlon=$lngStr#map=19/$latStr/$lngStr"
        runCatching {
            context.startActivity(buildPreferredBrowserUrlIntent(context.packageManager, url))
        }.onFailure {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    /**
     * Builds OSM tags for a user-named frequent place (name + category preset + optional description).
     * Values are single-line and trimmed to OSM's 255-char tag value limit.
     */
    fun buildPlaceOsmTags(name: String, categoryKey: String, note: String): Map<String, String> {
        fun clean(v: String) = v.replace(Regex("\\s+"), " ").trim().take(255)
        val tags = linkedMapOf<String, String>()
        val cleanName = clean(name)
        if (cleanName.isNotBlank()) tags["name"] = cleanName
        FrequentPlacesEngine.categoryByKey(categoryKey)?.osmTags?.forEach { (k, v) -> tags[k] = v }
        val cleanNote = clean(note)
        if (cleanNote.isNotBlank()) tags["description"] = cleanNote
        return tags
    }

    fun buildOsmEditorUrl(lat: Double, lng: Double): String {
        val latStr = "%.6f".format(java.util.Locale.US, lat)
        val lngStr = "%.6f".format(java.util.Locale.US, lng)
        return "https://www.openstreetmap.org/edit?editor=id&lat=$latStr&lon=$lngStr&zoom=19"
    }

    /**
     * Copies the place tags to the clipboard and opens the OSM iD editor at the exact point.
     * The user adds a point, pastes the tags in the "Text view" tag editor, and saves with their own OSM account.
     */
    fun openOsmEditorForPlace(context: Context, lat: Double, lng: Double, tags: Map<String, String>) {
        val tagLines = tags.entries.joinToString("\n") { "${it.key}=${it.value}" }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("CarHub OSM Place Tags", tagLines))
        Toast.makeText(
            context,
            "คัดลอกแท็กแล้ว — ใน OSM กด จุด (Point) ที่ตำแหน่งนี้ → Text view → วางแท็ก → บันทึก",
            Toast.LENGTH_LONG,
        ).show()
        val url = buildOsmEditorUrl(lat, lng)
        runCatching {
            context.startActivity(buildPreferredBrowserUrlIntent(context.packageManager, url))
        }.onFailure {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}
