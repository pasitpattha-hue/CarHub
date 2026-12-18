package com.carhub.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 8.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .widthIn(min = 320.dp, max = if (isLandscapeWide) 780.dp else 440.dp),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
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
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text(dismissLabel, fontWeight = FontWeight.SemiBold)
                    }
                }

                if (isLandscapeWide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ReadoutDisplay(draft = draft, unitLabel = unitLabel, previewText = previewText)
                            if (presets.isNotEmpty()) {
                                PresetChipsRow(
                                    presets = presets,
                                    currentDraft = draft,
                                    onSelectValue = { draft = it },
                                    onApplyDelta = ::applyDelta,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { draft = "" },
                                    modifier = Modifier.weight(1f).heightIn(min = 54.dp),
                                ) {
                                    Text("ล้าง (C)", fontWeight = FontWeight.SemiBold)
                                }
                                Button(
                                    enabled = parsedValue != null && parsedValue >= 0.0,
                                    onClick = { parsedValue?.let(onConfirm) },
                                    modifier = Modifier.weight(1.4f).heightIn(min = 54.dp),
                                ) {
                                    Text(confirmLabel, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        KeypadGrid(
                            allowDecimal = allowDecimal,
                            onDigit = ::appendToken,
                            onBackspace = { if (draft.isNotEmpty()) draft = draft.dropLast(1) },
                            onClear = { draft = "" },
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    ReadoutDisplay(draft = draft, unitLabel = unitLabel, previewText = previewText)
                    if (presets.isNotEmpty()) {
                        PresetChipsRow(
                            presets = presets,
                            currentDraft = draft,
                            onSelectValue = { draft = it },
                            onApplyDelta = ::applyDelta,
                        )
                    }
                    KeypadGrid(
                        allowDecimal = allowDecimal,
                        onDigit = ::appendToken,
                        onBackspace = { if (draft.isNotEmpty()) draft = draft.dropLast(1) },
                        onClear = { draft = "" },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                        ) {
                            Text(dismissLabel, fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            enabled = parsedValue != null && parsedValue >= 0.0,
                            onClick = { parsedValue?.let(onConfirm) },
                            modifier = Modifier.weight(1.5f).heightIn(min = 52.dp),
                        ) {
                            Text(confirmLabel, fontWeight = FontWeight.Bold)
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
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = draft.ifBlank { "0" },
                    fontSize = 32.sp,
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
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
            }
            if (!previewText.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.End,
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
    onSelectValue: (String) -> Unit,
    onApplyDelta: (Double) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                modifier = Modifier.heightIn(min = 44.dp),
            )
        }
    }
}

@Composable
private fun KeypadGrid(
    allowDecimal: Boolean,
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
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        modifier = Modifier.weight(1f).height(56.dp),
                    ) {
                        if (key == "⌫") {
                            Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "ลบ")
                        } else {
                            Text(
                                text = key,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}
