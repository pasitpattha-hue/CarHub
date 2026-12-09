package com.carhub.app.domain

import com.carhub.app.data.model.VehicleFuelMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

enum class ThaiStationBrand(
    val displayNameTh: String,
    val shortName: String,
    val isEvPrimary: Boolean = false,
) {
    PTT("ปตท. (PTT)", "ปตท."),
    BANGCHAK("บางจาก (Bangchak)", "บางจาก"),
    SHELL("เชลล์ (Shell)", "เชลล์"),
    CALTEX("คาลเท็กซ์ (Caltex)", "คาลเท็กซ์"),
    PT("พีที (PT)", "พีที"),
    SUSCO("ซัสโก้ (Susco)", "ซัสโก้"),
    SINOPEC("ซิโนเปค (Sinopec)", "ซิโนเปค"),
    EV_STATION("สถานีชาร์จ EV (PluZ / EA / Sharge)", "สถานี EV", isEvPrimary = true),
    OTHER("ปั๊มอื่นๆ", "อื่นๆ"),
}

data class NearbyStationResult(
    val brand: ThaiStationBrand,
    val displayName: String,
    val distanceMeters: Double,
    val lat: Double,
    val lng: Double,
)

private val overpassHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
}

object ThaiFuelStationCatalog {

    fun brandsFor(fuelMode: VehicleFuelMode): List<ThaiStationBrand> {
        return if (fuelMode == VehicleFuelMode.EV) {
            listOf(
                ThaiStationBrand.EV_STATION,
                ThaiStationBrand.PTT,
                ThaiStationBrand.BANGCHAK,
                ThaiStationBrand.SHELL,
                ThaiStationBrand.PT,
                ThaiStationBrand.OTHER,
            )
        } else {
            listOf(
                ThaiStationBrand.PTT,
                ThaiStationBrand.BANGCHAK,
                ThaiStationBrand.SHELL,
                ThaiStationBrand.CALTEX,
                ThaiStationBrand.PT,
                ThaiStationBrand.SUSCO,
                ThaiStationBrand.SINOPEC,
                ThaiStationBrand.EV_STATION,
                ThaiStationBrand.OTHER,
            )
        }
    }

    fun gradesFor(brand: ThaiStationBrand, fuelMode: VehicleFuelMode): List<String> {
        if (fuelMode == VehicleFuelMode.EV) {
            return when (brand) {
                ThaiStationBrand.PTT -> listOf("EV Station PluZ (DC Fast)", "EV Station PluZ (AC Type 2)")
                ThaiStationBrand.BANGCHAK -> listOf("Bangchak EV (DC Fast)", "AC Type 2")
                ThaiStationBrand.SHELL -> listOf("Shell Recharge (DC Fast)", "AC Type 2")
                ThaiStationBrand.PT -> listOf("Elexa EV (DC Fast)", "AC Type 2")
                ThaiStationBrand.EV_STATION -> listOf(
                    "DC Fast Charge",
                    "AC Type 2",
                    "EV Station PluZ (DC)",
                    "EA Anywhere",
                    "Sharge",
                    "PEA Volta",
                    "Tesla Supercharger",
                    "Home Charger (TOU)",
                )
                else -> listOf("DC Fast Charge", "AC Charge", "Home Charger (TOU)")
            }
        }

        if (fuelMode == VehicleFuelMode.DIESEL) {
            return when (brand) {
                ThaiStationBrand.PTT -> listOf("UltraForce Diesel", "UltraForce Diesel B7", "Super Power Diesel")
                ThaiStationBrand.BANGCHAK -> listOf("Hi Diesel S", "Hi Premium Diesel S")
                ThaiStationBrand.SHELL -> listOf("Shell FuelSave Diesel", "Shell V-Power Diesel")
                ThaiStationBrand.CALTEX -> listOf("Power Diesel Techron D", "Diesel B7")
                ThaiStationBrand.PT -> listOf("PT Max Diesel", "PT UltraForce Diesel")
                else -> listOf("Diesel B7", "Diesel Premium")
            }
        }

        // GASOLINE, HYBRID, MOTORCYCLE
        return when (brand) {
            ThaiStationBrand.PTT -> listOf(
                "Gasohol 95",
                "Gasohol 91",
                "Gasohol E20",
                "Gasohol E85",
                "Super Power GSH 95",
                "Benzine 95",
            )
            ThaiStationBrand.BANGCHAK -> listOf(
                "Gasohol 95 S EVO",
                "Gasohol 91 S EVO",
                "Gasohol E20 S EVO",
                "Gasohol E85 S EVO",
                "Hi Premium 97",
            )
            ThaiStationBrand.SHELL -> listOf(
                "Shell FuelSave Gasohol 95",
                "Shell FuelSave Gasohol 91",
                "Shell FuelSave E20",
                "Shell V-Power Gasohol 95",
            )
            ThaiStationBrand.CALTEX -> listOf(
                "Gasohol 95 Techron",
                "Gasohol 91 Techron",
                "Gasohol E20 Techron",
                "Gold 95 Techron",
            )
            ThaiStationBrand.PT -> listOf(
                "PT Max Gasohol 95",
                "PT Max Gasohol 91",
                "PT Max E20",
                "PT Benzine 95",
            )
            ThaiStationBrand.SUSCO,
            ThaiStationBrand.SINOPEC -> listOf("Gasohol 95", "Gasohol 91", "Gasohol E20")
            ThaiStationBrand.EV_STATION -> listOf("Gasohol 95", "DC Fast Charge")
            ThaiStationBrand.OTHER -> listOf("Gasohol 95", "Gasohol 91", "Gasohol E20", "Gasohol E85", "Benzine 95")
        }
    }

    fun pickBestMatchingGrade(
        currentGrade: String,
        targetBrand: ThaiStationBrand,
        fuelMode: VehicleFuelMode,
    ): String {
        val options = gradesFor(targetBrand, fuelMode)
        if (currentGrade in options) return currentGrade
        val lower = currentGrade.lowercase()
        val matchKey = listOf("91", "e20", "e85", "95", "v-power", "premium", "b7", "diesel", "dc", "ac")
            .firstOrNull { lower.contains(it) }
        if (matchKey != null) {
            options.firstOrNull { it.lowercase().contains(matchKey) }?.let { return it }
        }
        return options.first()
    }

    fun matchBrandFromText(
        name: String,
        brandTag: String = "",
        operatorTag: String = "",
    ): ThaiStationBrand {
        val combined = "$name $brandTag $operatorTag".lowercase()
        return when {
            combined.contains("pluz") || combined.contains("ea anywhere") ||
                combined.contains("sharge") || combined.contains("pea volta") ||
                combined.contains("tesla") || combined.contains("elexa") ||
                combined.contains("ev station") -> ThaiStationBrand.EV_STATION
            combined.contains("ปตท") || Regex("\\bptt\\b").containsMatchIn(combined) -> ThaiStationBrand.PTT
            combined.contains("บางจาก") || combined.contains("bangchak") ||
                combined.contains("esso") || combined.contains("เอสโซ่") -> ThaiStationBrand.BANGCHAK
            combined.contains("เชลล์") || combined.contains("shell") -> ThaiStationBrand.SHELL
            combined.contains("คาลเท็กซ์") || combined.contains("caltex") -> ThaiStationBrand.CALTEX
            combined.contains("พีที") || Regex("\\bpt\\b").containsMatchIn(combined) ||
                combined.contains("pt station") || combined.contains("pt max") -> ThaiStationBrand.PT
            combined.contains("ซัสโก้") || combined.contains("susco") -> ThaiStationBrand.SUSCO
            combined.contains("ซิโนเปค") || combined.contains("sinopec") -> ThaiStationBrand.SINOPEC
            else -> ThaiStationBrand.OTHER
        }
    }

    fun parseOverpassStationsJson(
        jsonBody: String,
        userLat: Double,
        userLng: Double,
    ): List<NearbyStationResult> {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return emptyList()
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val raw = mutableListOf<NearbyStationResult>()

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val center = el.optJSONObject("center")
            val elLat = el.optDouble("lat", center?.optDouble("lat", Double.NaN) ?: Double.NaN)
            val elLng = el.optDouble("lon", center?.optDouble("lon", Double.NaN) ?: Double.NaN)
            if (!elLat.isFinite() || !elLng.isFinite()) continue

            val tags = el.optJSONObject("tags")
            val nameTh = tags?.optString("name:th").orEmpty().trim()
            val nameDefault = tags?.optString("name").orEmpty().trim()
            val brandTag = tags?.optString("brand").orEmpty().trim()
            val operatorTag = tags?.optString("operator").orEmpty().trim()
            val rawName = nameTh.ifBlank { nameDefault }.ifBlank { brandTag }.ifBlank { operatorTag }

            val matchedBrand = matchBrandFromText(rawName, brandTag, operatorTag)
            val display = if (rawName.isNotBlank()) {
                rawName
            } else {
                matchedBrand.displayNameTh
            }
            val dist = ParkingAndGeofenceEngine.distanceMeters(userLat, userLng, elLat, elLng)
            raw.add(
                NearbyStationResult(
                    brand = matchedBrand,
                    displayName = display,
                    distanceMeters = dist,
                    lat = elLat,
                    lng = elLng,
                )
            )
        }

        return raw
            .sortedBy { it.distanceMeters }
            .distinctBy { "${it.brand.name}_${it.displayName.lowercase()}_${(it.distanceMeters / 50.0).roundToInt()}" }
            .take(5)
    }

    suspend fun findNearbyThaiStations(
        lat: Double,
        lng: Double,
        isEv: Boolean,
        radiusMeters: Int = 1500,
    ): List<NearbyStationResult> = withContext(Dispatchers.IO) {
        val amenityFilter = if (isEv) {
            """nwr["amenity"="charging_station"](around:$radiusMeters,${String.format(Locale.US, "%.6f,%.6f", lat, lng)});"""
        } else {
            """nwr["amenity"="fuel"](around:$radiusMeters,${String.format(Locale.US, "%.6f,%.6f", lat, lng)});"""
        }
        val query = "[out:json][timeout:8];($amenityFilter);out center tags 20;"
        val endpoints = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
        )
        for (url in endpoints) {
            val body = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "CarHub-Android/1.0")
                    .post("data=$query".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                    .build()
                overpassHttpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")
            if (body.isNotBlank()) {
                val parsed = parseOverpassStationsJson(body, lat, lng)
                if (parsed.isNotEmpty()) return@withContext parsed
            }
        }
        emptyList()
    }
}
