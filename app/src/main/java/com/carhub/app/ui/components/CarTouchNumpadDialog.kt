package com.carhub.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.OdoReconciliationEngine

data class NumpadPreset(
    val label: String,
    val value: String? = null,
    val delta: Double? = null,
)

data class OdoDialogRequest(
    val isAfterParking: Boolean,
    val initialOdoKm: Double,
    val pendingRawKm: Double,
)

fun formatNumpadInitialValue(value: Double): String =
    if (value % 1.0 == 0.0) {
        value.toInt().toString()
    } else {
        String.format(java.util.Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
    }

fun buildOdoCalibrationPreview(
    typedOdoKm: Double?,
    lastConfirmedOdoKm: Double,
    previousRatio: Double,
    pendingRawKm: Double,
    isAfterParking: Boolean,
): String {
    if (typedOdoKm != null && typedOdoKm > lastConfirmedOdoKm && pendingRawKm >= 0.5) {
        val segScale = (typedOdoKm - lastConfirmedOdoKm) / pendingRawKm
        val newRatio = OdoReconciliationEngine.computeCalibratedOdoRatio(
            previousRatio = previousRatio,
            segmentScaleFactor = segScale,
            sumRawGpsKm = pendingRawKm,
        )
        val deltaKm = typedOdoKm - lastConfirmedOdoKm
        return "ปรับ GPS Ratio เป็น ×${"%.4f".format(java.util.Locale.US, newRatio)} (Δ +${formatMoney2Dec(deltaKm)} km)"
    }
    if (isAfterParking && typedOdoKm != null) {
        val diff = typedOdoKm - lastConfirmedOdoKm
        return if (kotlin.math.abs(diff) < 0.05) {
            "เท่ากับไมล์ยืนยันล่าสุด (${formatMoney2Dec(lastConfirmedOdoKm)} km)"
        } else {
            val sign = if (diff > 0) "+" else ""
            "ต่างจากไมล์ยืนยันล่าสุด $sign${formatMoney2Dec(diff)} km (เดิม ${formatMoney2Dec(lastConfirmedOdoKm)} km)"
        }
    }
    return "ไมล์ยืนยันล่าสุด ${formatMoney2Dec(lastConfirmedOdoKm)} km"
}

data class NumpadDialogSizing(
    val useSideBySide: Boolean,
    val isCompact: Boolean,
    val isUltraCompact: Boolean,
    val outerHorizontalPadDp: Int,
    val outerVerticalPadDp: Int,
    val contentPadDp: Int,
    val sectionSpacingDp: Int,
    val keyHeightDp: Int,
    val keySpacingDp: Int,
    val readoutFontSp: Int,
    val keyFontSp: Int,
    val actionButtonHeightDp: Int,
    val chipHeightDp: Int,
)

fun resolveNumpadDialogSizing(
    availableWidthDp: Int,
    availableHeightDp: Int,
    preferWide: Boolean,
): NumpadDialogSizing {
    val useSideBySide = (preferWide && availableWidthDp >= 560) ||
        (availableWidthDp >= 520 && availableHeightDp < 500)
    val isUltraCompact = availableHeightDp < 460 || availableWidthDp < 360
    val isCompact = isUltraCompact || availableHeightDp < 580 || availableWidthDp < 400
    return NumpadDialogSizing(
        useSideBySide = useSideBySide,
        isCompact = isCompact,
        isUltraCompact = isUltraCompact,
        outerHorizontalPadDp = if (isUltraCompact) 8 else if (isCompact) 12 else 20,
        outerVerticalPadDp = if (isUltraCompact) 6 else if (isCompact) 8 else 12,
        contentPadDp = if (isUltraCompact) 10 else if (isCompact) 14 else 18,
        sectionSpacingDp = if (isUltraCompact) 6 else if (isCompact) 8 else 12,
        keyHeightDp = if (isUltraCompact) 40 else if (isCompact) 46 else 56,
        keySpacingDp = if (isUltraCompact) 5 else if (isCompact) 6 else 8,
        readoutFontSp = if (isUltraCompact) 22 else if (isCompact) 26 else 32,
        keyFontSp = if (isUltraCompact) 17 else if (isCompact) 19 else 21,
        actionButtonHeightDp = if (isUltraCompact) 44 else if (isCompact) 48 else 52,
        chipHeightDp = if (isUltraCompact) 36 else if (isCompact) 40 else 44,
    )
}

/**
 * Large-target in-car touch keypad dialog so drivers never fight Android's fullscreen
 * landscape soft keyboard on 2000x1200 head units.
 */
@Composable
fun CarTouchNumpadDialog(
    title: String,
    initialValue: String,
    subtitle: String? = null,
    unitLabel: String = "",
    allowDecimal: Boolean = true,
    isLandscapeWide: Boolean = true,
    presets: List<NumpadPreset> = emptyList(),
    previewProvider: ((Double?) -> String?)? = null,
    confirmLabel: String = "ตกลง",
    dismissLabel: String = "ปิด",
    onDismiss: () -> Unit,
    onConfirm: (Double) -> Unit,
) {
    var draft by remember(initialValue) { mutableStateOf(initialValue.replace(",", "").trim()) }
    val parsedValue = draft.toDoubleOrNull()
    val previewText = previewProvider?.invoke(parsedValue)

    fun appendToken(token: String) {
        if (token == "." && (!allowDecimal || draft.contains("."))) return
        if (draft == "0" && token != ".") {
            draft = token
        } else if (draft.isEmpty() && token == ".") {
            draft = "0."
        } else if (draft.length < 12) {
            draft += token
        }
    }

    fun applyDelta(delta: Double) {
        val current = draft.toDoubleOrNull() ?: initialValue.replace(",", "").toDoubleOrNull() ?: 0.0
        val next = (current + delta).coerceAtLeast(0.0)
        draft = if (!allowDecimal || next % 1.0 == 0.0) {
            next.toInt().toString()
        } else {
            String.format(java.util.Locale.US, "%.2f", next).trimEnd('0').trimEnd('.')
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val sizing = resolveNumpadDialogSizing(
                availableWidthDp = maxWidth.value.toInt(),
                availableHeightDp = maxHeight.value.toInt(),
                preferWide = isLandscapeWide,
            )
            val maxDialogHeight = (maxHeight - (sizing.outerVerticalPadDp * 2).dp).coerceAtLeast(220.dp)

            Surface(
                shape = RoundedCornerShape(if (sizing.isUltraCompact) 16.dp else 20.dp),
                tonalElevation = 8.dp,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(
                        horizontal = sizing.outerHorizontalPadDp.dp,
                        vertical = sizing.outerVerticalPadDp.dp,
                    )
                    .fillMaxWidth()
                    .widthIn(max = if (sizing.useSideBySide) 780.dp else 440.dp)
                    .heightIn(max = maxDialogHeight),
            ) {
                Column(
                    modifier = Modifier.padding(sizing.contentPadDp.dp),
                    verticalArrangement = Arrangement.spacedBy(sizing.sectionSpacingDp.dp),
                ) {
                    // Pinned Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = if (sizing.isUltraCompact) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (sizing.isUltraCompact) 1 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        TextButton(
                            onClick = onDismiss,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(dismissLabel, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    // Scrollable Middle Body
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(sizing.sectionSpacingDp.dp),
                    ) {
                        if (sizing.useSideBySide) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(if (sizing.isCompact) 10.dp else 16.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(sizing.sectionSpacingDp.dp),
                                ) {
                                    ReadoutDisplay(
                                        draft = draft,
                                        unitLabel = unitLabel,
                                        previewText = previewText,
                                        readoutFontSp = sizing.readoutFontSp,
                                        isCompact = sizing.isCompact,
                                    )
                                    if (presets.isNotEmpty()) {
                                        PresetChipsRow(
                                            presets = presets,
                                            currentDraft = draft,
                                            chipHeightDp = sizing.chipHeightDp,
                                            isCompact = sizing.isCompact,
                                            onSelectValue = { draft = it },
                                            onApplyDelta = ::applyDelta,
                                        )
                                    }
                                }
                                KeypadGrid(
                                    allowDecimal = allowDecimal,
                                    keyHeightDp = sizing.keyHeightDp,
                                    keySpacingDp = sizing.keySpacingDp,
                                    keyFontSp = sizing.keyFontSp,
                                    onDigit = ::appendToken,
                                    onBackspace = { if (draft.isNotEmpty()) draft = draft.dropLast(1) },
                                    onClear = { draft = "" },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        } else {
                            ReadoutDisplay(
                                draft = draft,
                                unitLabel = unitLabel,
                                previewText = previewText,
                                readoutFontSp = sizing.readoutFontSp,
                                isCompact = sizing.isCompact,
                            )
                            if (presets.isNotEmpty()) {
                                PresetChipsRow(
                                    presets = presets,
                                    currentDraft = draft,
                                    chipHeightDp = sizing.chipHeightDp,
                                    isCompact = sizing.isCompact,
                                    onSelectValue = { draft = it },
                                    onApplyDelta = ::applyDelta,
                                )
                            }
                            KeypadGrid(
                                allowDecimal = allowDecimal,
                                keyHeightDp = sizing.keyHeightDp,
                                keySpacingDp = sizing.keySpacingDp,
                                keyFontSp = sizing.keyFontSp,
                                onDigit = ::appendToken,
                                onBackspace = { if (draft.isNotEmpty()) draft = draft.dropLast(1) },
                                onClear = { draft = "" },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    // Pinned Footer Action Bar (always visible at any window size)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { draft = "" },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(0.75f)
                                .heightIn(min = sizing.actionButtonHeightDp.dp),
                        ) {
                            Text(
                                text = "ล้าง (C)",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Button(
                            enabled = parsedValue != null && parsedValue >= 0.0,
                            onClick = { parsedValue?.let(onConfirm) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1.65f)
                                .heightIn(min = sizing.actionButtonHeightDp.dp),
                        ) {
                            Text(
                                text = confirmLabel,
                                fontSize = if (sizing.isUltraCompact) 14.sp else 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadoutDisplay(
    draft: String,
    unitLabel: String,
    previewText: String?,
    readoutFontSp: Int,
    isCompact: Boolean,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isCompact) 10.dp else 14.dp,
                    vertical = if (isCompact) 8.dp else 12.dp,
                ),
            horizontalAlignment = Alignment.End,
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = draft.ifBlank { "0" },
                    fontSize = readoutFontSp.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (unitLabel.isNotBlank()) {
                    Text(
                        text = " $unitLabel",
                        fontSize = if (isCompact) 13.sp else 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = if (isCompact) 2.dp else 4.dp),
                    )
                }
            }
            if (!previewText.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(if (isCompact) 2.dp else 4.dp))
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.End,
                    maxLines = if (isCompact) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PresetChipsRow(
    presets: List<NumpadPreset>,
    currentDraft: String,
    chipHeightDp: Int,
    isCompact: Boolean,
    onSelectValue: (String) -> Unit,
    onApplyDelta: (Double) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 8.dp),
    ) {
        presets.forEach { preset ->
            val isSelected = preset.value != null && preset.value == currentDraft
            FilterChip(
                selected = isSelected,
                onClick = {
                    if (preset.value != null) {
                        onSelectValue(preset.value)
                    } else if (preset.delta != null) {
                        onApplyDelta(preset.delta)
                    }
                },
                label = {
                    Text(
                        text = preset.label,
                        fontSize = if (isCompact) 13.sp else 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                modifier = Modifier.heightIn(min = chipHeightDp.dp),
            )
        }
    }
}

@Composable
private fun KeypadGrid(
    allowDecimal: Boolean,
    keyHeightDp: Int,
    keySpacingDp: Int,
    keyFontSp: Int,
    onDigit: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = listOf(
        listOf("7", "8", "9"),
        listOf("4", "5", "6"),
        listOf("1", "2", "3"),
        listOf(if (allowDecimal) "." else "C", "0", "⌫"),
    )
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(keySpacingDp.dp),
    ) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(keySpacingDp.dp),
            ) {
                row.forEach { key ->
                    val isAction = key == "⌫" || key == "C"
                    FilledTonalButton(
                        onClick = {
                            when (key) {
                                "⌫" -> onBackspace()
                                "C" -> onClear()
                                else -> onDigit(key)
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = if (isAction) {
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            )
                        } else {
                            ButtonDefaults.filledTonalButtonColors()
                        },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.weight(1f).height(keyHeightDp.dp),
                    ) {
                        if (key == "⌫") {
                            Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "ลบ")
                        } else {
                            Text(
                                text = key,
                                fontSize = keyFontSp.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}
