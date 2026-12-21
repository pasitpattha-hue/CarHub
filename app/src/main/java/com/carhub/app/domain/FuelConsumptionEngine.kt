package com.carhub.app.domain

import com.carhub.app.data.local.FuelLogEntity
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.roundMoney
import kotlin.math.roundToInt

data class FuelCalculationResult(
    val logId: String,
    val distanceKm: Double,
    val effectiveConsumedUnits: Double,
    val kmPerUnit: Double?,
    val kwhPer100Km: Double?,
    val costPerKm: Double?,
    val estimationMethod: String, // "FULL_TO_FULL" | "GAUGE_TICKS" | "EV_KWH" | "INSUFFICIENT_DATA"
    val calibratedTankCapacityLiters: Double?,
)

object FuelConsumptionEngine {

    /**
     * Snap any tick value to either 0.5-step (analog/half-tick gauge) or whole integers
     * (digital full-bar gauge) within [0.0, totalTicks].
     */
    fun snapTicks(
        rawTicks: Double,
        totalTicks: Int,
        allowHalfTicks: Boolean = true,
    ): Double {
        val clamped = rawTicks.coerceIn(0.0, totalTicks.toDouble())
        return if (allowHalfTicks) {
            (clamped * 2.0).roundToInt() / 2.0
        } else {
            clamped.roundToInt().toDouble()
        }
    }

    /**
     * Formats a tick value without redundant ".0" (e.g. 3.0 -> "3", 3.5 -> "3.5").
     */
    fun formatTickValue(value: Double): String =
        if (value % 1.0 == 0.0) {
            value.toInt().toString()
        } else {
            String.format(java.util.Locale.US, "%.1f", value)
        }

    /**
     * Convert OBD PID 012F fuel percentage (0..100) into gauge ticks.
     */
    fun percentToTicks(
        percent: Double,
        totalTicks: Int,
        allowHalfTicks: Boolean = true,
    ): Double {
        val raw = (percent.coerceIn(0.0, 100.0) / 100.0) * totalTicks
        return snapTicks(raw, totalTicks, allowHalfTicks)
    }

    /**
     * Computes dispensed liters / kWh from exact amount paid (฿) and price per unit (฿/L or ฿/kWh).
     */
    fun computeUnitsFromAmount(totalCost: Double, pricePerUnit: Double): Double {
        if (!totalCost.isFinite() || !pricePerUnit.isFinite() || totalCost <= 0.0 || pricePerUnit <= 0.0) {
            return 0.0
        }
        return roundMoney(totalCost / pricePerUnit)
    }

    /**
     * Computes consumption across chronological fuel logs for a vehicle.
     * Supports full-tank fill-ups, partial fill-ups using ticksBefore/ticksAfter (0.5 step),
     * auto-calibration of tank capacity from observed full-tank fills, and EV kWh metrics.
     */
    fun evaluateLogs(
        logs: List<FuelLogEntity>,
        fuelMode: VehicleFuelMode,
        tankCapacityLiters: Double,
        gaugeTotalTicks: Int = 10,
    ): List<FuelCalculationResult> {
        if (logs.isEmpty()) return emptyList()
        val sorted = logs.sortedWith(compareBy<FuelLogEntity> { it.odometerKm }.thenBy { it.date })
        val effectiveCapacity = calibrateTankCapacity(sorted, tankCapacityLiters, gaugeTotalTicks)
            ?: tankCapacityLiters

        val results = mutableListOf<FuelCalculationResult>()
        var lastFullIndex: Int? = null

        for (i in sorted.indices) {
            val current = sorted[i]
            if (i == 0) {
                if (current.isFullTank) lastFullIndex = 0
                results.add(
                    FuelCalculationResult(
                        logId = current.id,
                        distanceKm = 0.0,
                        effectiveConsumedUnits = 0.0,
                        kmPerUnit = null,
                        kwhPer100Km = null,
                        costPerKm = null,
                        estimationMethod = "INSUFFICIENT_DATA",
                        calibratedTankCapacityLiters = effectiveCapacity,
                    )
                )
                continue
            }

            val prev = sorted[i - 1]
            val stepDistance = current.odometerKm - prev.odometerKm

            if (prev.odometerKm <= 0.0 && stepDistance > OdoSanityGuard.MAX_NORMAL_JUMP_KM) {
                lastFullIndex = if (current.isFullTank) i else null
                results.add(
                    FuelCalculationResult(
                        logId = current.id,
                        distanceKm = 0.0,
                        effectiveConsumedUnits = 0.0,
                        kmPerUnit = null,
                        kwhPer100Km = null,
                        costPerKm = null,
                        estimationMethod = "INSUFFICIENT_DATA",
                        calibratedTankCapacityLiters = effectiveCapacity,
                    )
                )
                continue
            }

            if (fuelMode == VehicleFuelMode.EV) {
                // For EV: if full charge-to-charge or tick-based SOC delta
                val result = evaluateSingleStep(
                    current = current,
                    prev = prev,
                    sorted = sorted,
                    currentIndex = i,
                    lastFullIndex = lastFullIndex,
                    capacity = effectiveCapacity,
                    totalTicks = gaugeTotalTicks,
                    isEv = true,
                )
                if (current.isFullTank) lastFullIndex = i
                results.add(result)
                continue
            }

            if (current.isFullTank && lastFullIndex != null && stepDistance > 0.0) {
                val anchor = sorted[lastFullIndex]
                val totalDistance = current.odometerKm - anchor.odometerKm
                val totalUnits = sorted.subList(lastFullIndex + 1, i + 1).sumOf { it.litersOrKwh }
                val totalCost = sorted.subList(lastFullIndex + 1, i + 1).sumOf { it.totalCost }
                val kmPerUnit = if (totalUnits > 0.0 && totalDistance > 0.0) roundMoney(totalDistance / totalUnits) else null
                val costPerKm = if (totalDistance > 0.0) roundMoney(totalCost / totalDistance) else null
                lastFullIndex = i
                results.add(
                    FuelCalculationResult(
                        logId = current.id,
                        distanceKm = roundMoney(totalDistance),
                        effectiveConsumedUnits = roundMoney(totalUnits),
                        kmPerUnit = kmPerUnit,
                        kwhPer100Km = null,
                        costPerKm = costPerKm,
                        estimationMethod = "FULL_TO_FULL",
                        calibratedTankCapacityLiters = effectiveCapacity,
                    )
                )
            } else {
                val res = evaluateSingleStep(
                    current = current,
                    prev = prev,
                    sorted = sorted,
                    currentIndex = i,
                    lastFullIndex = lastFullIndex,
                    capacity = effectiveCapacity,
                    totalTicks = gaugeTotalTicks,
                    isEv = false,
                )
                if (current.isFullTank) lastFullIndex = i
                results.add(res)
            }
        }
        return results
    }

    private fun evaluateSingleStep(
        current: FuelLogEntity,
        prev: FuelLogEntity,
        sorted: List<FuelLogEntity>,
        currentIndex: Int,
        lastFullIndex: Int?,
        capacity: Double,
        totalTicks: Int,
        isEv: Boolean,
    ): FuelCalculationResult {
        val distance = current.odometerKm - prev.odometerKm
        if (distance <= 0.0) {
            return FuelCalculationResult(
                logId = current.id,
                distanceKm = 0.0,
                effectiveConsumedUnits = 0.0,
                kmPerUnit = null,
                kwhPer100Km = null,
                costPerKm = null,
                estimationMethod = "INSUFFICIENT_DATA",
                calibratedTankCapacityLiters = capacity,
            )
        }

        // Full-to-full EV case
        if (isEv && current.isFullTank && lastFullIndex != null) {
            val anchor = sorted[lastFullIndex]
            val fullDist = current.odometerKm - anchor.odometerKm
            val totalKwh = sorted.subList(lastFullIndex + 1, currentIndex + 1).sumOf { it.litersOrKwh }
            val totalCost = sorted.subList(lastFullIndex + 1, currentIndex + 1).sumOf { it.totalCost }
            val kmPerKwh = if (totalKwh > 0.0) roundMoney(fullDist / totalKwh) else null
            val kwhPer100 = if (fullDist > 0.0) roundMoney((totalKwh / fullDist) * 100.0) else null
            val costPerKm = if (fullDist > 0.0) roundMoney(totalCost / fullDist) else null
            return FuelCalculationResult(
                logId = current.id,
                distanceKm = roundMoney(fullDist),
                effectiveConsumedUnits = roundMoney(totalKwh),
                kmPerUnit = kmPerKwh,
                kwhPer100Km = kwhPer100,
                costPerKm = costPerKm,
                estimationMethod = "EV_KWH",
                calibratedTankCapacityLiters = capacity,
            )
        }

        // Partial fill estimation via gauge ticks (0.5 step)
        // Consumed fraction between prev.ticksAfter and current.ticksBefore:
        val prevAfter = prev.ticksAfter?.let { snapTicks(it, totalTicks) }
        val currBefore = current.ticksBefore?.let { snapTicks(it, totalTicks) }
        if (prevAfter != null && currBefore != null && totalTicks > 0 && capacity > 0.0) {
            val deltaTicks = prevAfter - currBefore
            if (deltaTicks > 0.0) {
                val litersPerTick = capacity / totalTicks.toDouble()
                val consumed = deltaTicks * litersPerTick
                val kmPerUnit = roundMoney(distance / consumed)
                val kwhPer100 = if (isEv) roundMoney((consumed / distance) * 100.0) else null
                val estCost = if (current.pricePerUnit > 0.0) consumed * current.pricePerUnit else current.totalCost
                val costPerKm = roundMoney(estCost / distance)
                return FuelCalculationResult(
                    logId = current.id,
                    distanceKm = roundMoney(distance),
                    effectiveConsumedUnits = roundMoney(consumed),
                    kmPerUnit = kmPerUnit,
                    kwhPer100Km = kwhPer100,
                    costPerKm = costPerKm,
                    estimationMethod = if (isEv) "EV_KWH" else "GAUGE_TICKS",
                    calibratedTankCapacityLiters = capacity,
                )
            }
        }

        // Fallback when partial fill lacks tick delta
        val units = current.litersOrKwh
        val kmPerUnit = if (units > 0.0) roundMoney(distance / units) else null
        val kwhPer100 = if (isEv && units > 0.0) roundMoney((units / distance) * 100.0) else null
        val costPerKm = roundMoney(current.totalCost / distance)
        return FuelCalculationResult(
            logId = current.id,
            distanceKm = roundMoney(distance),
            effectiveConsumedUnits = roundMoney(units),
            kmPerUnit = kmPerUnit,
            kwhPer100Km = kwhPer100,
            costPerKm = costPerKm,
            estimationMethod = if (isEv) "EV_KWH" else "INSUFFICIENT_DATA",
            calibratedTankCapacityLiters = capacity,
        )
    }

    /**
     * Auto-calibrates tank capacity from full-tank logs that have ticksBefore recorded.
     * Example: if ticksBefore = 2.0 out of 10 (missing 8.0 ticks) and full tank took 36.0 L,
     * implied capacity = 36.0 * (10 / 8) = 45.0 L.
     */
    fun calibrateTankCapacity(
        logs: List<FuelLogEntity>,
        nominalCapacityLiters: Double,
        totalTicks: Int,
    ): Double? {
        if (totalTicks <= 0 || nominalCapacityLiters <= 0.0) return null
        val estimates = logs.mapNotNull { log ->
            val before = log.ticksBefore?.let { snapTicks(it, totalTicks) } ?: return@mapNotNull null
            val missingTicks = totalTicks.toDouble() - before
            if (!log.isFullTank || missingTicks < 2.0 || log.litersOrKwh <= 0.0) {
                null
            } else {
                val implied = log.litersOrKwh * (totalTicks.toDouble() / missingTicks)
                // Accept within +/- 25% of nominal tank size to ignore sensor noise
                if (implied in (nominalCapacityLiters * 0.75)..(nominalCapacityLiters * 1.25)) implied else null
            }
        }
        if (estimates.isEmpty()) return null
        return roundMoney(estimates.average())
    }
}
