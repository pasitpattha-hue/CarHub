package com.carhub.app.ui.components

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.DrivingChartPoint
import com.carhub.app.domain.DrivingSummaryStats

private enum class DrivingChartPeriod(val label: String) {
    DAILY("7 วัน"),
    WEEKLY("4 สัปดาห์"),
    MONTHLY("6 เดือน"),
}

@Composable
fun DrivingSummaryChartCard(
    summary: DrivingSummaryStats,
    isAutomotive: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var selectedPeriod by remember { mutableStateOf(DrivingChartPeriod.DAILY) }

    val (points, periodAvgKm) = when (selectedPeriod) {
        DrivingChartPeriod.DAILY -> summary.dailyPoints to summary.avgKmPerDay
        DrivingChartPeriod.WEEKLY -> summary.weeklyPoints to summary.avgKmPerWeek
        DrivingChartPeriod.MONTHLY -> summary.monthlyPoints to summary.avgKmPerMonth
    }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "สรุปการขับขี่ (Driving Summary)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "รวม ${formatCurrencyComma(summary.totalKm)} km",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (summary.initialOdoKm > 0.0) {
                Text(
                    text = "🏁 ตั้งต้นจาก ODO เริ่มต้น ${formatCurrencyComma(summary.initialOdoKm)} กม. (ไม่นับรวมในกราฟ)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DrivingAvgTile("เฉลี่ย/วัน", summary.avgKmPerDay, Modifier.weight(1f))
                DrivingAvgTile("เฉลี่ย/สัปดาห์", summary.avgKmPerWeek, Modifier.weight(1f))
                DrivingAvgTile("เฉลี่ย/เดือน", summary.avgKmPerMonth, Modifier.weight(1f))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DrivingChartPeriod.entries.forEach { period ->
                    FilterChip(
                        selected = selectedPeriod == period,
                        onClick = { selectedPeriod = period },
                        label = { Text(period.label, fontSize = 12.sp) },
                    )
                }
            }

            if (points.isEmpty() || points.all { it.km <= 0.0 }) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "ยังไม่มีข้อมูลระยะทางขับขี่ในระบบ เริ่มขับรถ (Bluetooth / Android Auto) หรือเติมน้ำมันครบ 2 ครั้งเพื่อแสดงกราฟ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            } else {
                DrivingBarChartCanvas(
                    points = points,
                    avgReferenceKm = periodAvgKm,
                    isAutomotive = isAutomotive,
                )
            }
        }
    }
}

@Composable
private fun DrivingAvgTile(
    label: String,
    km: Double,
    modifier: Modifier = Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text = "${formatMoney2Dec(km)} km",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DrivingBarChartCanvas(
    points: List<DrivingChartPoint>,
    avgReferenceKm: Double,
    isAutomotive: Boolean = false,
) {
    val labelColorArgb = MaterialTheme.colorScheme.onSurface.toArgb()
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val density = LocalDensity.current
    val textPx = with(density) { (if (isAutomotive) 12.sp else 10.sp).toPx() }
    val chartHeightDp = if (isAutomotive) 172.dp else 148.dp

    val maxKm = maxOf(
        points.maxOfOrNull { it.km } ?: 0.0,
        avgReferenceKm,
        10.0,
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeightDp),
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(chartHeightDp)) {
                val topPad = textPx + 10.dp.toPx()
                val bottomPad = 4.dp.toPx()
                val chartHeight = (size.height - topPad - bottomPad).coerceAtLeast(10f)
                val count = points.size.coerceAtLeast(1)
                val slotWidth = size.width / count.toFloat()
                val barWidth = (slotWidth * 0.52f).coerceIn(14f, 44.dp.toPx())
                val corner = CornerRadius(6.dp.toPx(), 6.dp.toPx())

                // Horizontal grid lines (25%, 50%, 75%, 100%)
                listOf(0.25f, 0.5f, 0.75f, 1.0f).forEach { ratio ->
                    val y = topPad + chartHeight * (1f - ratio)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                }

                val valuePaint = Paint().apply {
                    isAntiAlias = true
                    color = labelColorArgb
                    textAlign = Paint.Align.CENTER
                    textSize = textPx
                }

                // Gradient bars
                val gradient = Brush.verticalGradient(
                    colors = listOf(Color(0xFF38BDF8), Color(0xFF2563EB)),
                )

                points.forEachIndexed { idx, pt ->
                    val ratio = (pt.km / maxKm).toFloat().coerceIn(0f, 1f)
                    val barHeight = (chartHeight * ratio).coerceAtLeast(if (pt.km > 0.0) 4.dp.toPx() else 0f)
                    val centerX = slotWidth * idx + slotWidth / 2f
                    val left = centerX - barWidth / 2f
                    val top = topPad + chartHeight - barHeight

                    if (barHeight > 0f) {
                        drawRoundRect(
                            brush = gradient,
                            topLeft = Offset(left, top),
                            size = Size(barWidth, barHeight),
                            cornerRadius = corner,
                        )
                        val labelStr = if (pt.km >= 100.0) {
                            "${pt.km.toInt()}"
                        } else {
                            String.format(java.util.Locale.US, "%.1f", pt.km)
                        }
                        drawContext.canvas.nativeCanvas.drawText(
                            labelStr,
                            centerX,
                            (top - 4.dp.toPx()).coerceAtLeast(textPx),
                            valuePaint,
                        )
                    }
                }

                // Average dashed line
                if (avgReferenceKm > 0.0) {
                    val avgRatio = (avgReferenceKm / maxKm).toFloat().coerceIn(0f, 1f)
                    val avgY = topPad + chartHeight * (1f - avgRatio)
                    drawLine(
                        color = Color(0xFF10B981),
                        start = Offset(0f, avgY),
                        end = Offset(size.width, avgY),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            points.forEach { pt ->
                Text(
                    text = pt.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (avgReferenceKm > 0.0) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "เส้นประสีเขียว: ค่าเฉลี่ยช่วงนี้ ${formatMoney2Dec(avgReferenceKm)} km",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF10B981),
            )
        }
    }
}
