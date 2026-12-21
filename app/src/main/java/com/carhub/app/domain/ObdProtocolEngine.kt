package com.carhub.app.domain

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.roundMoney
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

data class ObdConnectionProfile(
    val type: ObdConnectionType,
    val address: String,
    val sppUuid: String = ObdProtocolEngine.SPP_UUID,
    val tcpPort: Int = ObdProtocolEngine.DEFAULT_WIFI_PORT,
)

data class ObdLiveSnapshot(
    val supportedPids: Set<String>,
    val rpm: Double,
    val speedKmh: Double,
    val coolantTempC: Double,
    val batteryVoltage: Double,
    val fuelLevelPercent: Double?,
    val fuelTicks: Double?,
    val engineLoadPercent: Double,
    val shortTermFuelTrim: Double,
    val longTermFuelTrim: Double,
    val mafGramsPerSec: Double,
    val obdOdometerKm: Double?,
    val alerts: List<ObdHealthAlert>,
)

data class ObdHealthAlert(
    val code: String,
    val severity: ObdAlertSeverity,
    val message: String,
)

data class DecodedDtc(
    val code: String,
    val modeType: String, // "03_CONFIRMED" | "07_PENDING"
    val descriptionEn: String,
    val descriptionTh: String,
    val severity: ObdAlertSeverity,
)

data class DtcClearToken(
    val token: String,
    val vehicleId: String,
    val issuedAtMs: Long,
)

interface ObdAdapterTransport {
    val profile: ObdConnectionProfile
    fun connect(): Boolean
    fun sendCommand(command: String): String
    fun disconnect()
}

object ObdProtocolEngine {
    const val SPP_UUID = "00001101-0000-1000-8000-00805F9B34FB"
    const val BLE_OBD_SERVICE_UUID = "0000FFF0-0000-1000-8000-00805F9B34FB"
    const val DEFAULT_WIFI_HOST = "192.168.0.10"
    const val DEFAULT_WIFI_PORT = 35000

    fun parseWifiHostPort(
        rawAddress: String,
        defaultPort: Int = DEFAULT_WIFI_PORT,
    ): Pair<String, Int> {
        val trimmed = rawAddress.trim()
        if (trimmed.isBlank()) return DEFAULT_WIFI_HOST to defaultPort
        val colonIdx = trimmed.lastIndexOf(':')
        return if (colonIdx > 0 && colonIdx < trimmed.lastIndex) {
            val host = trimmed.substring(0, colonIdx).trim().ifBlank { DEFAULT_WIFI_HOST }
            val port = trimmed.substring(colonIdx + 1).trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: defaultPort
            host to port
        } else {
            trimmed to defaultPort
        }
    }

    fun createTransport(
        context: Context,
        profile: ObdConnectionProfile,
    ): ObdAdapterTransport = when (profile.type) {
        ObdConnectionType.BLUETOOTH_SPP -> BluetoothSppObdAdapter(context, profile)
        ObdConnectionType.WIFI_TCP -> WifiTcpObdAdapter(profile)
        ObdConnectionType.MOCK -> MockObdAdapter(profile = profile)
        ObdConnectionType.BLE_GATT -> DisconnectedObdAdapter(profile)
    }

    internal fun readUntilPrompt(input: InputStream, timeoutMs: Long = 2500L): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(256)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val avail = runCatching { input.available() }.getOrDefault(0)
            if (avail > 0) {
                val read = input.read(buf, 0, minOf(avail, buf.size))
                if (read <= 0) break
                out.write(buf, 0, read)
                if (out.toString(Charsets.ISO_8859_1.name()).contains('>')) {
                    break
                }
            } else {
                try {
                    val b = input.read()
                    if (b == -1) break
                    out.write(b)
                    if (b == '>'.code) break
                } catch (_: java.net.SocketTimeoutException) {
                    if (out.size() > 0) break
                } catch (_: IOException) {
                    break
                }
            }
        }
        return out.toString(Charsets.ISO_8859_1.name())
    }

    internal fun initializeElm327(sendFn: (String) -> String): Boolean {
        val atz = sendFn("ATZ")
        sendFn("ATE0")
        sendFn("ATL0")
        sendFn("ATS0")
        val sp = sendFn("ATSP0")
        return atz.isNotBlank() || sp.isNotBlank()
    }

    val BITMASK_BASES = listOf("0100" to 0x01, "0120" to 0x21, "0140" to 0x41, "0160" to 0x61, "0180" to 0x81, "01A0" to 0xA1)

    fun extractDataBytes(rawResponse: String, expectedHeaderPrefix: String): List<Int> {
        val tokens = rawResponse
            .replace("\r", " ")
            .replace("\n", " ")
            .replace(">", " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.matches(Regex("[0-9A-Fa-f]{2}")) }
            .map { it.toInt(16) }

        val prefixBytes = expectedHeaderPrefix.chunked(2).mapNotNull { it.toIntOrNull(16) }
        if (prefixBytes.isEmpty() || tokens.size < prefixBytes.size) return emptyList()

        for (i in 0..(tokens.size - prefixBytes.size)) {
            val matches = prefixBytes.indices.all { j -> tokens[i + j] == prefixBytes[j] }
            if (matches) {
                return tokens.subList(i + prefixBytes.size, tokens.size)
            }
        }
        return emptyList()
    }

    /**
     * Parses bitmask responses from PIDs 0100, 0120, 0140, 0160, 0180, 01A0.
     */
    fun parseSupportedPids(pidBaseHex: String, rawResponse: String): Set<String> {
        val baseNum = pidBaseHex.takeLast(2).toIntOrNull(16) ?: return emptySet()
        val expectedHeader = "41" + pidBaseHex.takeLast(2).uppercase()
        val bytes = extractDataBytes(rawResponse, expectedHeader)
        if (bytes.size < 4) return emptySet()

        val supported = linkedSetOf<String>()
        for (byteIndex in 0 until 4) {
            val b = bytes[byteIndex]
            for (bit in 7 downTo 0) {
                if ((b and (1 shl bit)) != 0) {
                    val offset = byteIndex * 8 + (7 - bit) + 1
                    val pidNumber = baseNum + offset
                    supported.add(String.format("01%02X", pidNumber))
                }
            }
        }
        return supported
    }

    fun decodeRpm(rawResponse: String): Double? {
        val b = extractDataBytes(rawResponse, "410C")
        if (b.size < 2) return null
        return roundMoney(((b[0] * 256) + b[1]) / 4.0)
    }

    fun decodeSpeedKmh(rawResponse: String): Double? {
        val b = extractDataBytes(rawResponse, "410D")
        if (b.isEmpty()) return null
        return b[0].toDouble()
    }

    fun decodeCoolantTempC(rawResponse: String): Double? {
        val b = extractDataBytes(rawResponse, "4105")
        if (b.isEmpty()) return null
        return (b[0] - 40).toDouble()
    }

    fun decodeFuelLevelPercent(rawResponse: String): Double? {
        val b = extractDataBytes(rawResponse, "412F")
        if (b.isEmpty()) return null
        return roundMoney((b[0] * 100.0) / 255.0)
    }

    fun decodeOdometerKm(rawResponse: String): Double? {
        val b = extractDataBytes(rawResponse, "41A6")
        if (b.size < 4) return null
        val raw = (b[0].toLong() shl 24) or (b[1].toLong() shl 16) or (b[2].toLong() shl 8) or b[3].toLong()
        return roundMoney(raw / 10.0)
    }

    fun decodeModuleVoltage(rawResponse: String): Double? {
        val b = extractDataBytes(rawResponse, "4142")
        if (b.size >= 2) {
            return roundMoney(((b[0] * 256) + b[1]) / 1000.0)
        }
        // ATRV format e.g. "12.4V"
        val match = Regex("([0-9]+\\.?[0-9]*)\\s*[Vv]").find(rawResponse)
        return match?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let(::roundMoney)
    }

    fun decodeEngineLoadPercent(rawResponse: String): Double? {
        val b = extractDataBytes(rawResponse, "4104")
        if (b.isEmpty()) return null
        return roundMoney((b[0] * 100.0) / 255.0)
    }

    fun decodeFuelTrimPercent(pidHex: String, rawResponse: String): Double? {
        val b = extractDataBytes(rawResponse, "41" + pidHex.takeLast(2).uppercase())
        if (b.isEmpty()) return null
        return roundMoney(((b[0] - 128) * 100.0) / 128.0)
    }

    fun decodeMafGramsPerSec(rawResponse: String): Double? {
        val b = extractDataBytes(rawResponse, "4110")
        if (b.size < 2) return null
        return roundMoney(((b[0] * 256) + b[1]) / 100.0)
    }

    /**
     * Integrates speed samples (km/h) over elapsed seconds into km distance.
     */
    fun integrateSpeedDistanceKm(samples: List<Pair<Long, Double>>): Double {
        if (samples.size < 2) return 0.0
        var totalKm = 0.0
        for (i in 1 until samples.size) {
            val dtHours = ((samples[i].first - samples[i - 1].first).coerceAtLeast(0L)) / 3_600_000.0
            val avgSpeed = (samples[i].second + samples[i - 1].second) / 2.0
            totalKm += avgSpeed * dtHours
        }
        return roundMoney(totalKm)
    }

    fun evaluateHealthAlerts(
        rpm: Double,
        coolantTempC: Double,
        batteryVoltage: Double,
    ): List<ObdHealthAlert> {
        val alerts = mutableListOf<ObdHealthAlert>()
        if (coolantTempC >= 112.0) {
            alerts.add(ObdHealthAlert("COOLANT_CRITICAL", ObdAlertSeverity.CRITICAL, "Engine coolant critical overheat: ${coolantTempC}°C"))
        } else if (coolantTempC >= 105.0) {
            alerts.add(ObdHealthAlert("COOLANT_HIGH", ObdAlertSeverity.WARNING, "Engine coolant running hot: ${coolantTempC}°C"))
        }

        if (rpm < 300.0 && batteryVoltage in 1.0..12.09) {
            alerts.add(ObdHealthAlert("BATTERY_LOW", ObdAlertSeverity.WARNING, "12V battery weak (${batteryVoltage}V < 12.1V)"))
        } else if (rpm >= 500.0 && batteryVoltage < 13.4) {
            alerts.add(ObdHealthAlert("ALTERNATOR_UNDERCHARGE", ObdAlertSeverity.CRITICAL, "Alternator undercharging (${batteryVoltage}V < 13.4V)"))
        } else if (rpm >= 500.0 && batteryVoltage > 14.8) {
            alerts.add(ObdHealthAlert("ALTERNATOR_OVERCHARGE", ObdAlertSeverity.CRITICAL, "Alternator overcharging (${batteryVoltage}V > 14.8V)"))
        }
        return alerts
    }

    /**
     * Parses Mode 03 ("43 ...") or Mode 07 ("47 ...") DTC hex frames into bilingual TH/EN entries.
     */
    fun parseDtcResponse(mode: String, rawResponse: String): List<DecodedDtc> {
        val header = if (mode == "07") "47" else "43"
        val modeType = if (mode == "07") "07_PENDING" else "03_CONFIRMED"
        val tokens = rawResponse
            .replace("\r", " ")
            .replace("\n", " ")
            .replace(">", " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.matches(Regex("[0-9A-Fa-f]{2}")) }
            .map { it.toInt(16) }

        val idx = tokens.indexOfFirst { it == header.toInt(16) }
        if (idx < 0) return emptyList()
        val data = tokens.subList(idx + 1, tokens.size)
        val dtcs = mutableListOf<DecodedDtc>()

        var i = 0
        while (i + 1 < data.size) {
            val high = data[i]
            val low = data[i + 1]
            i += 2
            if (high == 0 && low == 0) continue
            val code = decodeDtcPair(high, low)
            val info = lookupDtcDictionary(code)
            dtcs.add(
                DecodedDtc(
                    code = code,
                    modeType = modeType,
                    descriptionEn = info.first,
                    descriptionTh = info.second,
                    severity = info.third,
                )
            )
        }
        return dtcs.distinctBy { "${it.code}_${it.modeType}" }
    }

    private fun decodeDtcPair(high: Int, low: Int): String {
        val prefix = when ((high shr 6) and 0x03) {
            0 -> 'P'
            1 -> 'C'
            2 -> 'B'
            else -> 'U'
        }
        val d1 = (high shr 4) and 0x03
        val d2 = high and 0x0F
        val d3 = (low shr 4) and 0x0F
        val d4 = low and 0x0F
        return String.format("%c%X%X%X%X", prefix, d1, d2, d3, d4)
    }

    fun lookupDtcDictionary(code: String): Triple<String, String, ObdAlertSeverity> {
        return DTC_DICTIONARY[code.uppercase()] ?: Triple(
            "Manufacturer/Generic Diagnostic Code $code",
            "รหัสความผิดปกติ $code (ตรวจสอบด้วยเครื่องสแกน)",
            if (code.startsWith("P03") || code.startsWith("P01")) ObdAlertSeverity.CRITICAL else ObdAlertSeverity.WARNING,
        )
    }

    // 2-step Mode 04 clear guard
    fun requestClearToken(vehicleId: String, nowMs: Long = System.currentTimeMillis()): DtcClearToken =
        DtcClearToken(
            token = UUID.randomUUID().toString().take(8).uppercase(),
            vehicleId = vehicleId,
            issuedAtMs = nowMs,
        )

    fun confirmClearDtc(
        transport: ObdAdapterTransport,
        issuedToken: DtcClearToken,
        providedToken: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (issuedToken.token != providedToken) return false
        if ((nowMs - issuedToken.issuedAtMs) > 60_000L) return false
        val response = transport.sendCommand("04")
        return response.contains("44") || response.contains("OK", ignoreCase = true)
    }

    fun pollSnapshot(
        transport: ObdAdapterTransport,
        gaugeTotalTicks: Int = 10,
        gaugeAllowHalfTicks: Boolean = true,
    ): ObdLiveSnapshot {
        val supported = linkedSetOf<String>()
        BITMASK_BASES.forEach { (cmd, _) ->
            supported.addAll(parseSupportedPids(cmd, transport.sendCommand(cmd)))
        }
        val rpm = decodeRpm(transport.sendCommand("010C")) ?: 0.0
        val speed = decodeSpeedKmh(transport.sendCommand("010D")) ?: 0.0
        val coolant = decodeCoolantTempC(transport.sendCommand("0105")) ?: 0.0
        val voltage = decodeModuleVoltage(transport.sendCommand("0142"))
            ?: decodeModuleVoltage(transport.sendCommand("ATRV"))
            ?: 0.0
        val fuelPct = decodeFuelLevelPercent(transport.sendCommand("012F"))
        val ticks = fuelPct?.let { FuelConsumptionEngine.percentToTicks(it, gaugeTotalTicks, gaugeAllowHalfTicks) }
        val load = decodeEngineLoadPercent(transport.sendCommand("0104")) ?: 0.0
        val stft = decodeFuelTrimPercent("0106", transport.sendCommand("0106")) ?: 0.0
        val ltft = decodeFuelTrimPercent("0107", transport.sendCommand("0107")) ?: 0.0
        val maf = decodeMafGramsPerSec(transport.sendCommand("0110")) ?: 0.0
        val odo = decodeOdometerKm(transport.sendCommand("01A6"))
        val alerts = evaluateHealthAlerts(rpm, coolant, voltage)

        return ObdLiveSnapshot(
            supportedPids = supported,
            rpm = rpm,
            speedKmh = speed,
            coolantTempC = coolant,
            batteryVoltage = voltage,
            fuelLevelPercent = fuelPct,
            fuelTicks = ticks,
            engineLoadPercent = load,
            shortTermFuelTrim = stft,
            longTermFuelTrim = ltft,
            mafGramsPerSec = maf,
            obdOdometerKm = odo,
            alerts = alerts,
        )
    }

    private val DTC_DICTIONARY: Map<String, Triple<String, String, ObdAlertSeverity>> = mapOf(
        "P0101" to Triple("MAF Sensor Range/Performance", "เซ็นเซอร์วัดปริมาณอากาศ (MAF) ทำงานผิดปกติ", ObdAlertSeverity.WARNING),
        "P0115" to Triple("Engine Coolant Temp Circuit", "วงจรเซ็นเซอร์อุณหภูมิน้ำหล่อเย็นผิดปกติ", ObdAlertSeverity.WARNING),
        "P0128" to Triple("Coolant Thermostat Below Regulating Temp", "วาล์วน้ำค้างเปิด อุณหภูมิเครื่องยนต์ต่ำกว่ากำหนด", ObdAlertSeverity.WARNING),
        "P0135" to Triple("O2 Sensor Heater Circuit Bank 1 Sensor 1", "วงจรฮีตเตอร์เซ็นเซอร์ออกซิเจน (O2) ตัวที่ 1 ผิดปกติ", ObdAlertSeverity.WARNING),
        "P0171" to Triple("System Too Lean (Bank 1)", "ส่วนผสมน้ำมันบางเกินไป (Bank 1)", ObdAlertSeverity.WARNING),
        "P0172" to Triple("System Too Rich (Bank 1)", "ส่วนผสมน้ำมันหนาเกินไป (Bank 1)", ObdAlertSeverity.WARNING),
        "P0300" to Triple("Random/Multiple Cylinder Misfire Detected", "เครื่องยนต์จุดระเบิดผิดจังหวะหลายสูบ", ObdAlertSeverity.CRITICAL),
        "P0301" to Triple("Cylinder 1 Misfire Detected", "สูบที่ 1 จุดระเบิดผิดจังหวะ (หัวเทียน/คอยล์)", ObdAlertSeverity.CRITICAL),
        "P0302" to Triple("Cylinder 2 Misfire Detected", "สูบที่ 2 จุดระเบิดผิดจังหวะ", ObdAlertSeverity.CRITICAL),
        "P0420" to Triple("Catalyst System Efficiency Below Threshold", "ประสิทธิภาพแคตตาไลติกคอนเวอร์เตอร์ต่ำกว่าเกณฑ์", ObdAlertSeverity.WARNING),
        "P0562" to Triple("System Voltage Low", "แรงดันไฟฟ้าในระบบต่ำผิดปกติ (แบตเตอรี่/ไดชาร์จ)", ObdAlertSeverity.CRITICAL),
        "P0700" to Triple("Transmission Control System Malfunction", "ระบบควบคุมเกียร์อัตโนมัติแจ้งเตือนความผิดปกติ", ObdAlertSeverity.CRITICAL),
        "U0100" to Triple("Lost Communication With ECM/PCM", "ขาดการเชื่อมต่อ CAN Bus กับกล่องเครื่องยนต์", ObdAlertSeverity.CRITICAL),
    )
}

class MockObdAdapter(
    var scenario: MockScenario = MockScenario.NORMAL_CRUISE,
    override val profile: ObdConnectionProfile = ObdConnectionProfile(
        type = ObdConnectionType.MOCK,
        address = "MOCK-ELM327",
    ),
) : ObdAdapterTransport {

    enum class MockScenario {
        NORMAL_CRUISE,
        OVERHEAT_AND_ALTERNATOR_FAULT,
        ENGINE_OFF_WEAK_BATTERY,
    }

    var connected: Boolean = false
        private set

    var dtcsCleared: Boolean = false
        private set

    override fun connect(): Boolean {
        connected = true
        return true
    }

    override fun disconnect() {
        connected = false
    }

    override fun sendCommand(command: String): String {
        val cmd = command.trim().uppercase()
        return when (cmd) {
            "ATZ" -> "ELM327 v1.5\r>"
            "ATE0", "ATL0", "ATS0", "ATSP0" -> "OK\r>"
            "0100" -> "41 00 BE 3F A8 13\r>"
            "0120" -> "41 20 80 00 00 01\r>"
            "0140" -> "41 40 44 00 00 00\r>"
            "0160" -> "41 60 00 00 00 01\r>"
            "0180" -> "41 80 00 00 00 01\r>"
            "01A0" -> "41 A0 04 00 00 00\r>"
            "010C" -> when (scenario) {
                MockScenario.ENGINE_OFF_WEAK_BATTERY -> "41 0C 00 00\r>"
                MockScenario.OVERHEAT_AND_ALTERNATOR_FAULT -> "41 0C 21 34\r>" // 2125 rpm
                MockScenario.NORMAL_CRUISE -> "41 0C 17 70\r>" // 1500 rpm
            }
            "010D" -> when (scenario) {
                MockScenario.ENGINE_OFF_WEAK_BATTERY -> "41 0D 00\r>"
                else -> "41 0D 3E\r>" // 62 km/h
            }
            "0105" -> when (scenario) {
                MockScenario.OVERHEAT_AND_ALTERNATOR_FAULT -> "41 05 9E\r>" // 158 - 40 = 118°C
                MockScenario.ENGINE_OFF_WEAK_BATTERY -> "41 05 55\r>" // 45°C
                MockScenario.NORMAL_CRUISE -> "41 05 81\r>" // 89°C
            }
            "0142" -> when (scenario) {
                MockScenario.OVERHEAT_AND_ALTERNATOR_FAULT -> "41 42 32 00\r>" // 12.8V while engine running -> undercharge
                MockScenario.ENGINE_OFF_WEAK_BATTERY -> "41 42 2E E0\r>" // 12.0V -> weak battery
                MockScenario.NORMAL_CRUISE -> "41 42 37 14\r>" // 14.1V
            }
            "ATRV" -> when (scenario) {
                MockScenario.OVERHEAT_AND_ALTERNATOR_FAULT -> "12.8V\r>"
                MockScenario.ENGINE_OFF_WEAK_BATTERY -> "12.0V\r>"
                MockScenario.NORMAL_CRUISE -> "14.1V\r>"
            }
            "012F" -> "41 2F A6\r>" // ~65.1% -> 6.5 ticks out of 10
            "01A6" -> "41 A6 00 03 BD 08\r>" // 245000 / 10 = 24500.0 km
            "0104" -> "41 04 58\r>" // 34.51%
            "0106" -> "41 06 82\r>" // +1.56%
            "0107" -> "41 07 7F\r>" // -0.78%
            "0110" -> "41 10 04 74\r>" // 11.40 g/s
            "03" -> if (dtcsCleared) "43 00 00\r>" else "43 01 71 03 01\r>" // P0171, P0301
            "07" -> if (dtcsCleared) "47 00 00\r>" else "47 04 20 00 00\r>" // P0420
            "04" -> {
                dtcsCleared = true
                "44\r>"
            }
            else -> "NO DATA\r>"
        }
    }
}

class BluetoothSppObdAdapter(
    private val context: Context,
    override val profile: ObdConnectionProfile,
) : ObdAdapterTransport {

    private var socket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private var connected: Boolean = false

    @SuppressLint("MissingPermission")
    override fun connect(): Boolean {
        if (connected && socket?.isConnected == true) return true
        disconnect()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasBtConnect = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasBtConnect) return false
        }

        val address = profile.address.trim().uppercase()
        if (!BluetoothAdapter.checkBluetoothAddress(address)) return false

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter ?: return false
        if (!adapter.isEnabled) return false

        return runCatching {
            val device = adapter.getRemoteDevice(address)
            runCatching { adapter.cancelDiscovery() }
            val uuid = UUID.fromString(profile.sppUuid)
            val rfcomm = try {
                device.createRfcommSocketToServiceRecord(uuid).apply { connect() }
            } catch (_: IOException) {
                device.createInsecureRfcommSocketToServiceRecord(uuid).apply { connect() }
            }
            socket = rfcomm
            inputStream = rfcomm.inputStream
            outputStream = rfcomm.outputStream
            connected = true
            if (!ObdProtocolEngine.initializeElm327(::sendCommand)) {
                disconnect()
                return false
            }
            true
        }.getOrElse {
            disconnect()
            false
        }
    }

    override fun sendCommand(command: String): String {
        val out = outputStream ?: return ""
        val inp = inputStream ?: return ""
        if (!connected) return ""
        return try {
            out.write("${command.trim()}\r".toByteArray(Charsets.US_ASCII))
            out.flush()
            ObdProtocolEngine.readUntilPrompt(inp, timeoutMs = 2500L)
        } catch (_: IOException) {
            disconnect()
            ""
        }
    }

    override fun disconnect() {
        connected = false
        runCatching { inputStream?.close() }
        runCatching { outputStream?.close() }
        runCatching { socket?.close() }
        inputStream = null
        outputStream = null
        socket = null
    }
}

class WifiTcpObdAdapter(
    override val profile: ObdConnectionProfile,
) : ObdAdapterTransport {

    private var socket: Socket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private var connected: Boolean = false

    override fun connect(): Boolean {
        if (connected && socket?.isConnected == true && socket?.isClosed == false) return true
        disconnect()

        val (host, port) = ObdProtocolEngine.parseWifiHostPort(profile.address, profile.tcpPort)
        return runCatching {
            val tcp = Socket()
            tcp.connect(InetSocketAddress(host, port), 4000)
            tcp.soTimeout = 3000
            socket = tcp
            inputStream = tcp.getInputStream()
            outputStream = tcp.getOutputStream()
            connected = true
            if (!ObdProtocolEngine.initializeElm327(::sendCommand)) {
                disconnect()
                return false
            }
            true
        }.getOrElse {
            disconnect()
            false
        }
    }

    override fun sendCommand(command: String): String {
        val out = outputStream ?: return ""
        val inp = inputStream ?: return ""
        if (!connected) return ""
        return try {
            out.write("${command.trim()}\r".toByteArray(Charsets.US_ASCII))
            out.flush()
            ObdProtocolEngine.readUntilPrompt(inp, timeoutMs = 2500L)
        } catch (_: IOException) {
            disconnect()
            ""
        }
    }

    override fun disconnect() {
        connected = false
        runCatching { inputStream?.close() }
        runCatching { outputStream?.close() }
        runCatching { socket?.close() }
        inputStream = null
        outputStream = null
        socket = null
    }
}

class DisconnectedObdAdapter(
    override val profile: ObdConnectionProfile,
) : ObdAdapterTransport {
    override fun connect(): Boolean = false
    override fun sendCommand(command: String): String = ""
    override fun disconnect() = Unit
}
