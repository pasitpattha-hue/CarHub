package com.carhub.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.ParkingLogEntity
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.domain.FrequentPlacesEngine
import com.carhub.app.domain.OsrmNavigationEngine
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.carhub.app.domain.PlaceCandidate
import com.carhub.app.domain.VisitedPlaceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Editable draft for a frequent place (new, from a suggestion, from search, or from a map long-press). */
data class PlaceDraft(
    val existingId: String?,
    val name: String,
    val lat: Double,
    val lng: Double,
    val categoryKey: String = "",
    val note: String = "",
    val candidateKey: String? = null,
    val osmSubmittedAt: String = "",
)

fun GeofenceEntity.toPlaceDraft(): PlaceDraft = PlaceDraft(
    existingId = id,
    name = name,
    lat = lat,
    lng = lng,
    categoryKey = placeCategory,
    note = placeNote,
    osmSubmittedAt = osmSubmittedAt,
)

internal data class NominatimPlace(val name: String, val displayName: String, val lat: Double, val lng: Double)

private val nominatimClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
}

private const val NOMINATIM_UA = "CarHub-Android/1.5 (personal car log)"

/** Nominatim forward search, biased (not bounded) to ~50 km around the car. */
internal suspend fun searchNominatimPlaces(query: String, nearLat: Double?, nearLng: Double?): List<NominatimPlace> =
    withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val bias = if (nearLat != null && nearLng != null) {
                String.format(Locale.US, "&viewbox=%.4f,%.4f,%.4f,%.4f", nearLng - 0.5, nearLat + 0.5, nearLng + 0.5, nearLat - 0.5)
            } else {
                ""
            }
            val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=6&accept-language=th,en&q=$encoded$bias"
            val req = Request.Builder().url(url).header("User-Agent", NOMINATIM_UA).build()
            nominatimClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList()
                val arr = JSONArray(resp.body?.string().orEmpty())
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val lat = o.optString("lat").toDoubleOrNull() ?: continue
                        val lon = o.optString("lon").toDoubleOrNull() ?: continue
                        val display = o.optString("display_name")
                        val name = o.optString("name").ifBlank { display.substringBefore(",").trim() }
                        if (display.isNotBlank()) add(NominatimPlace(name, display, lat, lon))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

/** Result of checking whether OSM already has a named feature at a point. */
internal data class OsmNameCheck(val osmName: String?, val address: String)

internal suspend fun reverseGeocodeOsmName(lat: Double, lng: Double): OsmNameCheck? =
    withContext(Dispatchers.IO) {
        runCatching {
            val url = String.format(
                Locale.US,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.6f&lon=%.6f&zoom=18&accept-language=th,en",
                lat,
                lng,
            )
            val req = Request.Builder().url(url).header("User-Agent", NOMINATIM_UA).build()
            nominatimClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val o = JSONObject(resp.body?.string().orEmpty())
                val name = o.optString("name").trim()
                val rLat = o.optString("lat").toDoubleOrNull()
                val rLng = o.optString("lon").toDoubleOrNull()
                val near = rLat != null && rLng != null &&
                    ParkingAndGeofenceEngine.distanceMeters(lat, lng, rLat, rLng) <= 80.0
                OsmNameCheck(
                    osmName = name.takeIf { it.isNotBlank() && near },
                    address = o.optString("display_name").split(",").take(3).joinToString(",").trim(),
                )
            }
        }.getOrNull()
    }

private fun distanceLabel(fromLat: Double?, fromLng: Double?, lat: Double, lng: Double): String {
    if (fromLat == null || fromLng == null) return ""
    return OsrmNavigationEngine.formatDistanceTh(ParkingAndGeofenceEngine.distanceMeters(fromLat, fromLng, lat, lng))
}

@Composable
private fun ResponsiveSheetDialog(
    onDismiss: () -> Unit,
    content: @Composable (isCompact: Boolean) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val isCompact = maxHeight < 520.dp || maxWidth < 400.dp
            val pad = if (isCompact) 8.dp else 16.dp
            Surface(
                shape = RoundedCornerShape(if (isCompact) 16.dp else 20.dp),
                tonalElevation = 8.dp,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = pad, vertical = if (isCompact) 6.dp else 12.dp)
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
                    .heightIn(max = (maxHeight - if (isCompact) 12.dp else 24.dp).coerceAtLeast(240.dp)),
            ) {
                content(isCompact)
            }
        }
    }
}

/**
 * "ไปไหนดี" destination picker: search (OSM Nominatim), frequent places, auto-detected suggestions,
 * last parking spot, and "add my current location". Navigation is 100% in-app via OSRM.
 */
@Composable
fun DestinationsSheet(
    carLat: Double?,
    carLng: Double?,
    frequentPlaces: List<Pair<GeofenceEntity, Int>>,
    placeCandidates: List<PlaceCandidate>,
    parkingLat: Double?,
    parkingLng: Double?,
    parkingLabel: String?,
    onNavigate: (lat: Double, lng: Double, label: String) -> Unit,
    onEditPlace: (PlaceDraft) -> Unit,
    onDismissCandidate: (String) -> Unit,
    onDismiss: () -> Unit,
    savedGeofences: List<GeofenceEntity> = emptyList(),
    parkingLogs: List<ParkingLogEntity> = emptyList(),
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<NominatimPlace>>(emptyList()) }
    var searchNote by remember { mutableStateOf<String?>(null) }

    val allGeofences = remember(savedGeofences, frequentPlaces) {
        (savedGeofences + frequentPlaces.map { it.first }).distinctBy { it.id }
    }
    val localMatches = remember(query, allGeofences, parkingLogs, placeCandidates) {
        FrequentPlacesEngine.searchVisitedPlaces(query, allGeofences, parkingLogs, placeCandidates)
    }
    val pinnedPrimaryPlaces = remember(allGeofences, parkingLogs) {
        FrequentPlacesEngine.rankAllSavedPlaces(allGeofences, parkingLogs)
            .filter { it.first.labelType != GeofenceLabelType.FREQUENT }
    }
    val filteredRemoteResults = remember(results, localMatches) {
        results.filterNot { FrequentPlacesEngine.isNearAnyVisitedMatch(it.lat, it.lng, localMatches) }
    }

    fun visitedPrefix(kind: VisitedPlaceKind): String = when (kind) {
        VisitedPlaceKind.HOME -> "🏠 "
        VisitedPlaceKind.WORK -> "💼 "
        VisitedPlaceKind.CUSTOM -> "📌 "
        VisitedPlaceKind.FREQUENT -> "⭐ "
        VisitedPlaceKind.PARKING_HISTORY -> "🅿️ "
        VisitedPlaceKind.AUTO_CANDIDATE -> "📍 "
    }

    fun geofencePrefix(labelType: GeofenceLabelType): String = when (labelType) {
        GeofenceLabelType.HOME -> "🏠 "
        GeofenceLabelType.WORK -> "💼 "
        GeofenceLabelType.CUSTOM -> "📌 "
        GeofenceLabelType.FREQUENT -> "⭐ "
    }

    fun runSearch() {
        val q = query.trim()
        if (q.isBlank()) {
            results = emptyList()
            searchNote = null
            return
        }
        isSearching = true
        searchNote = null
        scope.launch {
            val found = searchNominatimPlaces(q, carLat, carLng)
            isSearching = false
            results = found
            val hasLocal = FrequentPlacesEngine.searchVisitedPlaces(q, allGeofences, parkingLogs, placeCandidates).isNotEmpty()
            if (found.isEmpty() && !hasLocal) {
                searchNote = "ไม่พบสถานที่ \"$q\" บน OpenStreetMap — แตะค้างบนแผนที่เพื่อปักหมุดเองได้"
            }
        }
    }

    ResponsiveSheetDialog(onDismiss = onDismiss) { isCompact ->
        Column(modifier = Modifier.padding(if (isCompact) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "ไปไหนดี? (นำทาง OSRM)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) { Text("ปิด", fontWeight = FontWeight.SemiBold) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        if (it.isBlank()) {
                            results = emptyList()
                            searchNote = null
                        }
                    },
                    singleLine = true,
                    placeholder = { Text("ค้นหาสถานที่ เช่น บ้าน / ออฟฟิศ / ปั๊ม") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                    modifier = Modifier.weight(1f),
                )
                if (isSearching) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                } else {
                    IconButton(onClick = { runSearch() }) { Icon(Icons.Default.Search, contentDescription = "ค้นหา") }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (localMatches.isNotEmpty()) {
                    item { SectionLabel("สถานที่ที่เคยไป / บันทึกไว้ (${localMatches.size})") }
                    items(localMatches, key = { "lm_${it.id}" }) { m ->
                        val dist = distanceLabel(carLat, carLng, m.lat, m.lng)
                        DestinationRow(
                            title = "${visitedPrefix(m.kind)}${m.name}",
                            subtitle = listOf(m.subtitle, dist).filter { it.isNotBlank() }.joinToString(" • "),
                            onNavigate = { onNavigate(m.lat, m.lng, m.name) },
                            secondaryLabel = if (m.sourceGeofence != null) "แก้ไข" else "⭐ บันทึก",
                            onSecondary = {
                                onEditPlace(
                                    m.sourceGeofence?.toPlaceDraft()
                                        ?: PlaceDraft(null, m.name, m.lat, m.lng, candidateKey = m.candidateKey)
                                )
                            },
                        )
                    }
                }
                searchNote?.let { note ->
                    item { Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (filteredRemoteResults.isNotEmpty()) {
                    item { SectionLabel("ผลการค้นหาจากแผนที่ (OSM)") }
                    items(filteredRemoteResults, key = { "r_${it.lat}_${it.lng}" }) { place ->
                        DestinationRow(
                            title = place.name,
                            subtitle = listOf(distanceLabel(carLat, carLng, place.lat, place.lng), place.displayName)
                                .filter { it.isNotBlank() }.joinToString(" • "),
                            onNavigate = { onNavigate(place.lat, place.lng, place.name) },
                            secondaryLabel = "⭐ บันทึก",
                            onSecondary = { onEditPlace(PlaceDraft(null, place.name, place.lat, place.lng)) },
                        )
                    }
                }

                if (pinnedPrimaryPlaces.isNotEmpty()) {
                    item { SectionLabel("บ้าน & สถานที่หลักของฉัน (${pinnedPrimaryPlaces.size})") }
                    items(pinnedPrimaryPlaces, key = { "pp_${it.first.id}" }) { (place, visits) ->
                        val typeLabel = when (place.labelType) {
                            GeofenceLabelType.HOME -> "บ้าน"
                            GeofenceLabelType.WORK -> "ที่ทำงาน"
                            GeofenceLabelType.CUSTOM -> "สถานที่ที่บันทึก"
                            GeofenceLabelType.FREQUENT -> FrequentPlacesEngine.categoryLabel(place.placeCategory)
                        }
                        DestinationRow(
                            title = "${geofencePrefix(place.labelType)}${place.name}",
                            subtitle = listOf(
                                typeLabel,
                                if (visits > 0) "เคยไป $visits ครั้ง" else "",
                                distanceLabel(carLat, carLng, place.lat, place.lng),
                            ).filter { it.isNotBlank() }.joinToString(" • "),
                            onNavigate = { onNavigate(place.lat, place.lng, place.name) },
                            secondaryLabel = "แก้ไข",
                            onSecondary = { onEditPlace(place.toPlaceDraft()) },
                        )
                    }
                }

                if (parkingLat != null && parkingLng != null) {
                    item { SectionLabel("จุดจอดรถล่าสุด") }
                    item {
                        DestinationRow(
                            title = "🅿️ ${parkingLabel?.ifBlank { null } ?: "จุดจอดรถ"}",
                            subtitle = distanceLabel(carLat, carLng, parkingLat, parkingLng),
                            onNavigate = { onNavigate(parkingLat, parkingLng, parkingLabel?.ifBlank { null } ?: "จุดจอดรถ") },
                        )
                    }
                }

                item { SectionLabel("สถานที่ไปบ่อย (${frequentPlaces.size})") }
                if (frequentPlaces.isEmpty()) {
                    item {
                        Text(
                            text = "ยังไม่มี — กด ⭐ จากผลค้นหา, แตะค้างบนแผนที่ หรือยืนยันจากรายการแนะนำด้านล่าง",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(frequentPlaces, key = { "p_${it.first.id}" }) { (place, visits) ->
                    val osmTag = if (place.osmSubmittedAt.isNotBlank()) " • ส่ง OSM แล้ว" else ""
                    DestinationRow(
                        title = "⭐ ${place.name}",
                        subtitle = listOf(
                            FrequentPlacesEngine.categoryLabel(place.placeCategory),
                            "ไป $visits ครั้ง",
                            distanceLabel(carLat, carLng, place.lat, place.lng),
                        ).filter { it.isNotBlank() }.joinToString(" • ") + osmTag,
                        onNavigate = { onNavigate(place.lat, place.lng, place.name) },
                        secondaryLabel = "แก้ไข",
                        onSecondary = { onEditPlace(place.toPlaceDraft()) },
                    )
                }

                if (placeCandidates.isNotEmpty()) {
                    item { SectionLabel("ระบบแนะนำ — ไปซ้ำบ่อย (${placeCandidates.size})") }
                    items(placeCandidates.take(8), key = { "c_${it.key}" }) { c ->
                        DestinationRow(
                            title = "📍 จุดที่ไปแล้ว ${c.visitCount} ครั้ง",
                            subtitle = listOf(
                                distanceLabel(carLat, carLng, c.lat, c.lng),
                                "ล่าสุด ${c.lastVisitIso.take(10)}",
                            ).filter { it.isNotBlank() }.joinToString(" • "),
                            primaryLabel = "ยืนยัน + ตั้งชื่อ",
                            primaryIconNav = false,
                            onNavigate = { onEditPlace(PlaceDraft(null, "", c.lat, c.lng, candidateKey = c.key)) },
                            secondaryLabel = "ไม่ใช่",
                            onSecondary = { onDismissCandidate(c.key) },
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(0.8f).heightIn(min = 46.dp)) {
                    Text("ปิด", maxLines = 1)
                }
                FilledTonalButton(
                    enabled = carLat != null && carLng != null,
                    onClick = { if (carLat != null && carLng != null) onEditPlace(PlaceDraft(null, "", carLat, carLng)) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1.6f).heightIn(min = 46.dp),
                ) {
                    Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("บันทึกตำแหน่งนี้เป็นที่ไปบ่อย", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun DestinationRow(
    title: String,
    subtitle: String,
    onNavigate: () -> Unit,
    primaryLabel: String = "นำทาง",
    primaryIconNav: Boolean = true,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (secondaryLabel != null && onSecondary != null) {
                TextButton(onClick = onSecondary, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(secondaryLabel, maxLines = 1, fontSize = 13.sp)
                }
            }
            Button(
                onClick = onNavigate,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                if (primaryIconNav) {
                    Icon(Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(primaryLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

/**
 * Name / categorize a frequent place. Checks OpenStreetMap for an existing name at the point;
 * when none exists, offers "ส่งขึ้น OpenStreetMap" (opens iD editor with tags copied — user saves with own OSM account).
 */
@Composable
fun FrequentPlaceEditDialog(
    draft: PlaceDraft,
    onSave: (PlaceDraft) -> String,
    onDelete: ((String) -> Unit)?,
    onContributeOsm: (placeId: String, PlaceDraft) -> Unit,
    onNavigate: (PlaceDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(draft) { mutableStateOf(draft.name) }
    var categoryKey by remember(draft) { mutableStateOf(draft.categoryKey) }
    var note by remember(draft) { mutableStateOf(draft.note) }
    var osmCheck by remember(draft.lat, draft.lng) { mutableStateOf<OsmNameCheck?>(null) }
    var isChecking by remember(draft.lat, draft.lng) { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(draft.lat, draft.lng) {
        isChecking = true
        val result = reverseGeocodeOsmName(draft.lat, draft.lng)
        osmCheck = result
        isChecking = false
        if (name.isBlank() && !result?.osmName.isNullOrBlank()) name = result?.osmName.orEmpty()
    }

    fun current() = draft.copy(name = name.trim(), categoryKey = categoryKey, note = note.trim())
    val hasOsmName = !osmCheck?.osmName.isNullOrBlank()

    ResponsiveSheetDialog(onDismiss = onDismiss) { isCompact ->
        Column(modifier = Modifier.padding(if (isCompact) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (draft.existingId == null) "บันทึกสถานที่ไปบ่อย" else "แก้ไขสถานที่ไปบ่อย",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) { Text("ปิด", fontWeight = FontWeight.SemiBold) }
            }

            Column(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = String.format(Locale.US, "พิกัด %.5f, %.5f", draft.lat, draft.lng) +
                        (osmCheck?.address?.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = when {
                        isChecking -> MaterialTheme.colorScheme.surfaceVariant
                        hasOsmName -> Color(0x3322C55E)
                        else -> Color(0x33F59E0B)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = when {
                            isChecking -> "กำลังตรวจสอบชื่อบน OpenStreetMap..."
                            osmCheck == null -> "ตรวจสอบ OpenStreetMap ไม่ได้ (ออฟไลน์) — บันทึกในแอปได้ตามปกติ"
                            hasOsmName -> "✅ มีชื่อบน OpenStreetMap แล้ว: ${osmCheck?.osmName}"
                            draft.osmSubmittedAt.isNotBlank() -> "📝 เคยเปิดส่งขึ้น OSM แล้ว (${draft.osmSubmittedAt.take(10)}) — รอผู้ดูแล/ตรวจสอบในบัญชี OSM"
                            else -> "📝 จุดนี้ยังไม่มีชื่อบน OpenStreetMap — ตั้งชื่อแล้วช่วยเพิ่มขึ้นแผนที่ได้"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("ชื่อสถานที่") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("ประเภท", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FrequentPlacesEngine.PLACE_CATEGORIES.forEach { cat ->
                        FilterChip(
                            selected = categoryKey == cat.key,
                            onClick = { categoryKey = if (categoryKey == cat.key) "" else cat.key },
                            label = { Text(cat.labelTh, fontWeight = FontWeight.SemiBold) },
                        )
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("รายละเอียด (เช่น ทางเข้า, เวลาเปิด, จุดจอด)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!hasOsmName && !isChecking) {
                    OutlinedButton(
                        enabled = name.isNotBlank(),
                        onClick = {
                            val d = current()
                            val id = onSave(d)
                            onContributeOsm(id, d)
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                    ) {
                        Text("🌍 บันทึก + ส่งขึ้น OpenStreetMap", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        "จะเปิดหน้าแก้ไข OSM (iD) ตรงจุดนี้ พร้อมคัดลอกแท็กชื่อ/ประเภท/รายละเอียดให้ — กด เพิ่มจุด → Text view → วาง → บันทึก ด้วยบัญชี OSM ของคุณ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onDelete != null && draft.existingId != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("ลบสถานที่นี้", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onNavigate(current()) },
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                ) {
                    Icon(Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("นำทาง", maxLines = 1)
                }
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onSave(current())
                        onDismiss()
                    },
                    modifier = Modifier.weight(1.5f).heightIn(min = 46.dp),
                ) {
                    Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("บันทึก", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }

    if (confirmDelete && draft.existingId != null && onDelete != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("ลบ \"${draft.name}\"?") },
            text = { Text("ลบออกจากสถานที่ไปบ่อย (ซิงค์ไปทุกอุปกรณ์) — ไม่กระทบข้อมูลบน OpenStreetMap") },
            confirmButton = {
                Button(onClick = {
                    onDelete(draft.existingId)
                    confirmDelete = false
                    onDismiss()
                }) { Text("ลบ") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("ยกเลิก") } },
        )
    }
}
