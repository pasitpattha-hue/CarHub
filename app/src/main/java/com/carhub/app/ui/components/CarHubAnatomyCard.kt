package com.carhub.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carhub.app.data.local.MaintenanceLogEntity
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.domain.ScheduleForecast
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class AnatomySubsystem(val labelTh: String) {
    ALL("ทั้งคัน"),
    ENGINE_FLUIDS("ห้องเครื่อง/ของเหลว"),
    AC_CABIN("ระบบแอร์"),
    CHASSIS_BRAKES("ช่วงล่าง/เบรก/โช้ค"),
}

fun formatReadableServiceDate(raw: String): String {
    val clean = raw.trim().take(10)
    if (clean.contains("-") || clean.contains("/")) return clean
    if (clean.length == 8 && clean.all { it.isDigit() }) {
        // e.g. 21122025 -> 21/12/2025 or 20251221 -> 2025-12-21
        return if (clean.startsWith("20")) {
            "${clean.substring(0, 4)}-${clean.substring(4, 6)}-${clean.substring(6, 8)}"
        } else {
            "${clean.substring(0, 2)}/${clean.substring(2, 4)}/${clean.substring(4, 8)}"
        }
    }
    if (clean.length == 7 && clean.all { it.isDigit() }) {
        // e.g. 2112025 -> 21/01/2025
        return "${clean.substring(0, 2)}/0${clean.substring(2, 3)}/${clean.substring(3, 7)}"
    }
    return clean
}

enum class PartWearTier(val color: Color, val labelTh: String) {
    FRESH_GREEN(Color(0xFF22C55E), "0–35% เพิ่งเปลี่ยน"),
    HALF_LIFE_AMBER(Color(0xFFF59E0B), "36–70% ผ่านครึ่งอายุ"),
    DUE_RED(Color(0xFFEF4444), "71–100%+ ใกล้ถึง/เกินกำหนด"),
}

data class AnatomyPartNode(
    val id: String,
    val title: String,
    val subsystem: AnatomySubsystem,
    val normX: Float,
    val normY: Float,
    val wearPercent: Int,
    val tier: PartWearTier,
    val isPeriodicRoutine: Boolean,
    val lastDoneDate: String,
    val lastDoneOdoKm: Double,
    val spentCostBaht: Double,
    val triggerSummary: String,
    val forecastRef: ScheduleForecast? = null,
)

/**
 * Exact wear tier rule from UX Discovery:
 * - 0..35% -> Green (เพิ่งเปลี่ยนไป)
 * - 36..70% -> Yellow (ผ่านครึ่งอายุแล้ว)
 * - >= 71% -> Red (ใกล้ถึงวัน/ระยะเปลี่ยน หรือเกิน 100%)
 */
fun resolvePartWearTier(wearPercent: Int): PartWearTier = when {
    wearPercent <= 35 -> PartWearTier.FRESH_GREEN
    wearPercent <= 70 -> PartWearTier.HALF_LIFE_AMBER
    else -> PartWearTier.DUE_RED
}

fun classifyPartSubsystem(title: String, itemKey: String, category: MaintenanceCategory): AnatomySubsystem {
    val hay = "${title.lowercase()} ${itemKey.lowercase()}"
    return when {
        listOf("แอร์", "blower", "พัดลม", "คอยล์เย็น", "คอยเย็น", "evap", "ต้านทาน", "resistor", "cabin", "กรองแอร์").any { hay.contains(it) } ->
            AnatomySubsystem.AC_CABIN
        listOf("เบรก", "เบรค", "brake", "ปีกนก", "โช้ค", "โช๊ค", "shock", "strut", "ฝาท้าย", "ยาง", "tire", "psi", "ช่วงล่าง", "ลูกหมาก", "บูช").any { hay.contains(it) } ->
            AnatomySubsystem.CHASSIS_BRAKES
        else ->
            AnatomySubsystem.ENGINE_FLUIDS
    }
}

fun buildVehicleAnatomyNodes(
    forecasts: List<ScheduleForecast>,
    logs: List<MaintenanceLogEntity>,
): List<AnatomyPartNode> {
    val nodes = mutableListOf<AnatomyPartNode>()
    val coveredKeys = mutableSetOf<String>()

    val engineSlots = listOf(
        0.19f to 0.46f, 0.25f to 0.36f, 0.30f to 0.54f, 0.15f to 0.56f, 0.28f to 0.43f, 0.22f to 0.60f
    )
    val acSlots = listOf(
        0.41f to 0.39f, 0.46f to 0.49f, 0.38f to 0.52f, 0.49f to 0.38f, 0.44f to 0.58f
    )
    val chassisSlots = listOf(
        0.26f to 0.72f, 0.34f to 0.70f, 0.74f to 0.68f, 0.84f to 0.52f, 0.66f to 0.72f, 0.56f to 0.70f
    )
    var engIdx = 0
    var acIdx = 0
    var chIdx = 0

    fun nextSlot(sub: AnatomySubsystem): Pair<Float, Float> = when (sub) {
        AnatomySubsystem.ENGINE_FLUIDS -> engineSlots[engIdx++ % engineSlots.size]
        AnatomySubsystem.AC_CABIN -> acSlots[acIdx++ % acSlots.size]
        AnatomySubsystem.CHASSIS_BRAKES, AnatomySubsystem.ALL -> chassisSlots[chIdx++ % chassisSlots.size]
    }

    // 1. Active / Scheduled Parts (Periodic consumables & tracked parts)
    forecasts.forEach { fc ->
        val sch = fc.schedule
        if (sch.category == MaintenanceCategory.CARE_CLEANING) return@forEach
        val displayTitle = sch.titleTh.ifBlank { sch.title }
        val sub = classifyPartSubsystem(displayTitle, sch.itemKey, sch.category)
        val wearPct = (fc.urgencyScore * 100.0).roundToInt().coerceAtLeast(0)
        val tier = resolvePartWearTier(wearPct)
        val (nx, ny) = nextSlot(sub)
        val latestMatchingLog = logs.firstOrNull { it.scheduleId == sch.id || it.itemKey == sch.itemKey }
        val cost = latestMatchingLog?.totalCost?.takeIf { it > 0.0 } ?: fc.estimatedCost
        val isRoutine = sch.category == MaintenanceCategory.PM_SCHEDULED ||
            listOf("oil", "น้ำมันเครื่อง", "brake", "เบรก", "เบรค", "transmission", "เกียร์", "coolant", "หล่อเย็น", "filter", "กรอง").any {
                "${displayTitle.lowercase()} ${sch.itemKey.lowercase()}".contains(it)
            }

        val remSummary = buildList {
            fc.remainingKm?.let { km ->
                add(if (km <= 0) "เกินกำหนด ${(-km).roundToInt()} กม." else "เหลือ ${km.roundToInt()} กม.")
            }
            fc.remainingDays?.let { d ->
                add(if (d <= 0) "เกินกำหนด ${-d} วัน" else "เหลือ $d วัน")
            }
        }.joinToString(" • ").ifBlank { "ติดตามตามรอบ" }

        coveredKeys.add(sch.itemKey.lowercase())
        coveredKeys.add(displayTitle.lowercase())

        nodes.add(
            AnatomyPartNode(
                id = "fc_${sch.id}",
                title = displayTitle,
                subsystem = sub,
                normX = nx,
                normY = ny,
                wearPercent = wearPct,
                tier = tier,
                isPeriodicRoutine = isRoutine,
                lastDoneDate = formatReadableServiceDate(sch.lastDoneDate),
                lastDoneOdoKm = sch.lastDoneOdoKm,
                spentCostBaht = cost,
                triggerSummary = remSummary,
                forecastRef = fc,
            )
        )
    }

    // 2. Historical / On-Demand Replaced Parts (e.g., Blower, Evaporator, Engine Mounts, Tailgate Shocks)
    logs
        .filter { it.category != MaintenanceCategory.CARE_CLEANING }
        .groupBy { it.title.trim().lowercase() }
        .forEach { (normTitle, group) ->
            val latest = group.maxByOrNull { it.date } ?: return@forEach
            if (coveredKeys.contains(normTitle) || coveredKeys.contains(latest.itemKey.lowercase())) return@forEach
            val sub = classifyPartSubsystem(latest.title, latest.itemKey, latest.category)
            val (nx, ny) = nextSlot(sub)
            nodes.add(
                AnatomyPartNode(
                    id = "log_${latest.id}",
                    title = latest.title,
                    subsystem = sub,
                    normX = nx,
                    normY = ny,
                    wearPercent = 15,
                    tier = PartWearTier.FRESH_GREEN,
                    isPeriodicRoutine = false,
                    lastDoneDate = formatReadableServiceDate(latest.date),
                    lastDoneOdoKm = latest.odometerKm,
                    spentCostBaht = latest.totalCost,
                    triggerSummary = "บันทึกประวัติซ่อมแล้ว • ซ่อมตามอาการ ไม่สร้างเงางบกวนอนาคต",
                    forecastRef = null,
                )
            )
        }

    return nodes.sortedByDescending { it.wearPercent }
}

@Composable
fun CarHubAnatomyCard(
    forecasts: List<ScheduleForecast>,
    maintenanceLogs: List<MaintenanceLogEntity>,
    totalSpentThisVehicleBaht: Double,
    compactMode: Boolean = false,
    onLogDoneForForecast: ((ScheduleForecast) -> Unit)? = null,
    onOpenFullMaintenance: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val allNodes = remember(forecasts, maintenanceLogs) {
        buildVehicleAnatomyNodes(forecasts, maintenanceLogs)
    }
    var activeZone by remember { mutableStateOf(AnatomySubsystem.ALL) }
    val visibleNodes = remember(allNodes, activeZone) {
        if (activeZone == AnatomySubsystem.ALL) allNodes else allNodes.filter { it.subsystem == activeZone }
    }
    var selectedId by remember(visibleNodes) {
        mutableStateOf(visibleNodes.firstOrNull()?.id)
    }
    val selectedNode = visibleNodes.firstOrNull { it.id == selectedId } ?: visibleNodes.firstOrNull()

    val greenCount = allNodes.count { it.tier == PartWearTier.FRESH_GREEN }
    val yellowCount = allNodes.count { it.tier == PartWearTier.HALF_LIFE_AMBER }
    val redCount = allNodes.count { it.tier == PartWearTier.DUE_RED }

    Card(
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "X-Ray สุขภาพอะไหล่ & ประวัติที่บำรุงไปแล้ว",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = "0–35% เขียว • 36–70% เหลือง • 71–100%+ แดง",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onOpenFullMaintenance != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.clickable { onOpenFullMaintenance() },
                    ) {
                        Text(
                            text = "ดูทั้งหมด",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            // 3-Tier Summary Legend + Right-Aligned Total Vehicle Spend
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendCountBadge(color = PartWearTier.FRESH_GREEN.color, label = "ใหม่ $greenCount")
                    LegendCountBadge(color = PartWearTier.HALF_LIFE_AMBER.color, label = "ครึ่ง $yellowCount")
                    LegendCountBadge(color = PartWearTier.DUE_RED.color, label = "ถึงรอบ $redCount")
                }
                Text(
                    text = "รวม ฿${"%,.0f".format(totalSpentThisVehicleBaht)}",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }

            // 2x2 Equal-Width Subsystem Filter Grid (zero horizontal clipping!)
            if (!compactMode) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AnatomySubsystem.entries.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            pair.forEach { zone ->
                                val count = if (zone == AnatomySubsystem.ALL) allNodes.size else allNodes.count { it.subsystem == zone }
                                FilterChip(
                                    selected = activeZone == zone,
                                    onClick = { activeZone = zone },
                                    modifier = Modifier.weight(1f),
                                    label = {
                                        Text(
                                            text = "${zone.labelTh} ($count)",
                                            fontSize = 11.sp,
                                            fontWeight = if (activeZone == zone) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Technical X-Ray Vehicle & Subsystem Blueprint Canvas (Left-Facing Engine Hood!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compactMode) 120.dp else 152.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0A0F18)),
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(visibleNodes) {
                            detectTapGestures { tapOffset ->
                                val w = size.width.toFloat()
                                val h = size.height.toFloat()
                                val nearest = visibleNodes.minByOrNull { node ->
                                    hypot(tapOffset.x - node.normX * w, tapOffset.y - node.normY * h)
                                }
                                if (nearest != null) {
                                    val dist = hypot(tapOffset.x - nearest.normX * w, tapOffset.y - nearest.normY * h)
                                    if (dist <= 72f) {
                                        selectedId = nearest.id
                                    }
                                }
                            }
                        },
                ) {
                    val w = size.width
                    val h = size.height
                    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)

                    // Left-Facing Car Exterior X-Ray Silhouette:
                    // Left (0.07..0.34) = Front bumper + flat engine hood (Engine Bay)
                    // Middle (0.34..0.76) = Windshield + Cabin Roof (AC / Blower)
                    // Right (0.76..0.93) = Rear C-pillar + Trunk / Hatchback (Rear Struts / Tailgate)
                    val bodyPath = Path().apply {
                        moveTo(w * 0.07f, h * 0.72f)
                        lineTo(w * 0.08f, h * 0.52f)
                        lineTo(w * 0.13f, h * 0.43f)
                        lineTo(w * 0.34f, h * 0.40f)
                        lineTo(w * 0.47f, h * 0.22f)
                        lineTo(w * 0.78f, h * 0.22f)
                        lineTo(w * 0.90f, h * 0.43f)
                        lineTo(w * 0.92f, h * 0.72f)
                        close()
                    }
                    drawPath(bodyPath, color = Color(0xFF162235).copy(alpha = 0.58f))
                    drawPath(bodyPath, color = Color(0xFF94A3B8).copy(alpha = 0.72f), style = Stroke(width = 3f))

                    // Subsystem Blueprint Wireframes: Engine Bay (left), AC Core (cabin), Axles & Internal Struts
                    drawRoundRect(
                        color = if (activeZone == AnatomySubsystem.ENGINE_FLUIDS) Color(0xFF38BDF8) else Color(0xFF38BDF8).copy(alpha = 0.42f),
                        topLeft = Offset(w * 0.12f, h * 0.44f),
                        size = Size(w * 0.21f, h * 0.22f),
                        cornerRadius = CornerRadius(10f, 10f),
                        style = Stroke(width = 2f, pathEffect = dash),
                    )
                    drawRoundRect(
                        color = if (activeZone == AnatomySubsystem.AC_CABIN) Color(0xFFA855F7) else Color(0xFFA855F7).copy(alpha = 0.42f),
                        topLeft = Offset(w * 0.36f, h * 0.36f),
                        size = Size(w * 0.16f, h * 0.24f),
                        cornerRadius = CornerRadius(10f, 10f),
                        style = Stroke(width = 2f, pathEffect = dash),
                    )
                    drawLine(
                        color = Color(0xFF94A3B8).copy(alpha = 0.5f),
                        start = Offset(w * 0.24f, h * 0.73f),
                        end = Offset(w * 0.76f, h * 0.73f),
                        strokeWidth = 4f,
                    )
                    // Internal Front & Rear Strut Towers (strictly inside body silhouette)
                    drawLine(Color(0xFF64748B), Offset(w * 0.24f, h * 0.48f), Offset(w * 0.24f, h * 0.73f), strokeWidth = 3f)
                    drawLine(Color(0xFF64748B), Offset(w * 0.76f, h * 0.46f), Offset(w * 0.76f, h * 0.73f), strokeWidth = 3f)

                    val wheelR = h * 0.14f
                    drawCircle(Color(0xFF0B0E14), radius = wheelR, center = Offset(w * 0.24f, h * 0.73f))
                    drawCircle(Color(0xFF94A3B8), radius = wheelR, center = Offset(w * 0.24f, h * 0.73f), style = Stroke(width = 4f))
                    drawCircle(Color(0xFF0B0E14), radius = wheelR, center = Offset(w * 0.76f, h * 0.73f))
                    drawCircle(Color(0xFF94A3B8), radius = wheelR, center = Offset(w * 0.76f, h * 0.73f), style = Stroke(width = 4f))

                    // Render Part Wear Hotspots
                    visibleNodes.forEach { node ->
                        val center = Offset(w * node.normX, h * node.normY)
                        val isSel = node.id == selectedNode?.id
                        if (isSel) {
                            drawCircle(
                                color = node.tier.color.copy(alpha = 0.28f),
                                radius = 24f,
                                center = center,
                            )
                            drawCircle(
                                color = node.tier.color,
                                radius = 20f,
                                center = center,
                                style = Stroke(width = 2.5f, pathEffect = dash),
                            )
                        }
                        drawCircle(
                            color = node.tier.color,
                            radius = if (isSel) 12f else 9.5f,
                            center = center,
                        )
                        drawCircle(
                            color = Color(0xFF0A0F18),
                            radius = if (isSel) 12f else 9.5f,
                            center = center,
                            style = Stroke(width = 3f),
                        )
                    }
                }
            }

            // Selected Part Inspector + EvoCare 10-Segment Wear Bar
            if (selectedNode != null) {
                Surface(
                    shape = RoundedCornerShape(13.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, selectedNode.tier.color.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = selectedNode.title,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "อายุใช้ไป ${selectedNode.wearPercent}% (${selectedNode.tier.labelTh})",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = selectedNode.tier.color,
                                )
                            }
                            if (selectedNode.spentCostBaht > 0.0) {
                                Text(
                                    text = "฿${formatCurrencyComma(selectedNode.spentCostBaht)}",
                                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                        }

                        // EvoCare 10-Segment Discrete Bar Gauge
                        val activeSegments = (selectedNode.wearPercent / 10.0).roundToInt().coerceIn(1, 10)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            repeat(10) { idx ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(
                                            if (idx < activeSegments) {
                                                selectedNode.tier.color
                                            } else {
                                                MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                            }
                                        ),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "ทำล่าสุด ${selectedNode.lastDoneDate} @ ${"%,.0f".format(selectedNode.lastDoneOdoKm)} กม.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 6.dp),
                            )
                            Text(
                                text = if (selectedNode.isPeriodicRoutine) "เงาตามรอบ" else "ซ่อมตามอาการ",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selectedNode.isPeriodicRoutine) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = selectedNode.triggerSummary,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (!compactMode && selectedNode.forecastRef != null && onLogDoneForForecast != null) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable { onLogDoneForForecast(selectedNode.forecastRef) },
                                ) {
                                    Text(
                                        text = "บันทึกเปลี่ยนแล้ว",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "ยังไม่มีประวัติชิ้นส่วนในหมวดนี้ — กด \"+ เพิ่มรายการ / ลงย้อนหลัง\" เพื่อบันทึกอะไหล่ที่เคยเปลี่ยน",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LegendCountBadge(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(text = label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
