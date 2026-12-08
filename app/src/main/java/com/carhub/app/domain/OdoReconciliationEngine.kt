package com.carhub.app.domain

import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.roundMoney
import java.util.UUID

data class OdoSanityIssue(
    val code: String, // "DECREASING_ODO" | "EXCESSIVE_JUMP" | "UNREALISTIC_EFFICIENCY"
    val severity: String, // "ERROR" | "WARNING"
    val message: String,
)

data class OdoReconciliationResult(
    val lastConfirmedOdoKm: Double,
    val newConfirmedOdoKm: Double,
    val deltaOdoKm: Double,
    val sumRawTripKm: Double,
    val scaleFactor: Double,
    val reconciledTrips: List<TripLogEntity>,
    val sanityIssues: List<OdoSanityIssue>,
)

object OdoSanityGuard {
    const val MAX_NORMAL_JUMP_KM = 2500.0
    const val MIN_REALISTIC_KM_PER_LITER = 3.0
    const val MAX_REALISTIC_KM_PER_LITER = 40.0

    fun validate(
        lastOdoKm: Double,
        newOdoKm: Double,
        fuelMode: VehicleFuelMode = VehicleFuelMode.GASOLINE,
        kmPerUnit: Double? = null,
    ): List<OdoSanityIssue> {
        val issues = mutableListOf<OdoSanityIssue>()
        if (newOdoKm < lastOdoKm) {
            issues.add(
                OdoSanityIssue(
                    code = "DECREASING_ODO",
                    severity = "ERROR",
                    message = "New odometer (${roundMoney(newOdoKm)} km) is less than previous (${roundMoney(lastOdoKm)} km).",
                )
            )
        } else if ((newOdoKm - lastOdoKm) > MAX_NORMAL_JUMP_KM) {
            issues.add(
                OdoSanityIssue(
                    code = "EXCESSIVE_JUMP",
                    severity = "WARNING",
                    message = "Odometer jump of ${roundMoney(newOdoKm - lastOdoKm)} km exceeds $MAX_NORMAL_JUMP_KM km.",
                )
            )
        }

        if (kmPerUnit != null && fuelMode != VehicleFuelMode.EV) {
            if (kmPerUnit > MAX_REALISTIC_KM_PER_LITER || kmPerUnit < MIN_REALISTIC_KM_PER_LITER) {
                issues.add(
                    OdoSanityIssue(
                        code = "UNREALISTIC_EFFICIENCY",
                        severity = "WARNING",
                        message = "Calculated efficiency ${roundMoney(kmPerUnit)} km/L is outside normal range ($MIN_REALISTIC_KM_PER_LITER-$MAX_REALISTIC_KM_PER_LITER km/L).",
                    )
                )
            }
        }
        return issues
    }
}

object OdoReconciliationEngine {

    /**
     * Reconciles pending trips against a confirmed odometer checkpoint:
     * d_i = g_i * (ΔODO / ΣG), keeping rawGpsKm & scaleFactor.
     * Creates an unlogged bucket trip when ΣG == 0 and ΔODO > 0.
     * Guarantees sum(reconciledTrips.adjustedOdoKm) == ΔODO (when ΔODO > 0).
     */
    fun reconcile(
        vehicleId: String,
        year: Int,
        lastConfirmedOdoKm: Double,
        newConfirmedOdoKm: Double,
        pendingTrips: List<TripLogEntity>,
        fuelMode: VehicleFuelMode = VehicleFuelMode.GASOLINE,
        kmPerUnit: Double? = null,
        timestampIso: String,
    ): OdoReconciliationResult {
        val sanityIssues = OdoSanityGuard.validate(
            lastOdoKm = lastConfirmedOdoKm,
            newOdoKm = newConfirmedOdoKm,
            fuelMode = fuelMode,
            kmPerUnit = kmPerUnit,
        )

        val deltaOdo = roundMoney((newConfirmedOdoKm - lastConfirmedOdoKm).coerceAtLeast(0.0))
        if (deltaOdo <= 0.0) {
            return OdoReconciliationResult(
                lastConfirmedOdoKm = lastConfirmedOdoKm,
                newConfirmedOdoKm = newConfirmedOdoKm,
                deltaOdoKm = 0.0,
                sumRawTripKm = 0.0,
                scaleFactor = 1.0,
                reconciledTrips = emptyList(),
                sanityIssues = sanityIssues,
            )
        }

        val ordered = pendingTrips.sortedBy { it.startTime }
        val baseDistances = ordered.map { trip ->
            if (trip.obdDistanceKm > 0.0) trip.obdDistanceKm else trip.rawGpsKm.coerceAtLeast(0.0)
        }
        val sumG = baseDistances.sum()

        if (sumG <= 0.0) {
            val unloggedTrip = TripLogEntity(
                id = "trip_unlogged_${UUID.randomUUID().toString().take(8)}",
                vehicleId = vehicleId,
                year = year,
                startTime = timestampIso,
                endTime = timestampIso,
                rawGpsKm = 0.0,
                obdDistanceKm = 0.0,
                adjustedOdoKm = deltaOdo,
                scaleFactor = 1.0,
                checkpointStart = roundMoney(lastConfirmedOdoKm),
                checkpointEnd = roundMoney(newConfirmedOdoKm),
                triggerSource = TriggerSource.UNLOGGED_BUCKET,
                isReconciled = true,
                isUnloggedBucket = true,
                note = "Unlogged distance bucket (no GPS/OBD trips recorded)",
                updatedAt = timestampIso,
            )
            return OdoReconciliationResult(
                lastConfirmedOdoKm = lastConfirmedOdoKm,
                newConfirmedOdoKm = newConfirmedOdoKm,
                deltaOdoKm = deltaOdo,
                sumRawTripKm = 0.0,
                scaleFactor = 1.0,
                reconciledTrips = listOf(unloggedTrip),
                sanityIssues = sanityIssues,
            )
        }

        val rawScaleFactor = deltaOdo / sumG
        val roundedScaleFactor = Math.round(rawScaleFactor * 10000.0) / 10000.0
        var runningCheckpoint = roundMoney(lastConfirmedOdoKm)
        var allocatedSum = 0.0

        val reconciled = ordered.mapIndexed { idx, trip ->
            val g = baseDistances[idx]
            val adjusted = if (idx == ordered.lastIndex) {
                roundMoney(deltaOdo - allocatedSum)
            } else {
                roundMoney(g * rawScaleFactor).also { allocatedSum = roundMoney(allocatedSum + it) }
            }
            val startOdo = runningCheckpoint
            val endOdo = if (idx == ordered.lastIndex) roundMoney(newConfirmedOdoKm) else roundMoney(startOdo + adjusted)
            runningCheckpoint = endOdo
            trip.copy(
                adjustedOdoKm = adjusted,
                scaleFactor = roundedScaleFactor,
                checkpointStart = startOdo,
                checkpointEnd = endOdo,
                isReconciled = true,
                updatedAt = timestampIso,
            )
        }

        return OdoReconciliationResult(
            lastConfirmedOdoKm = lastConfirmedOdoKm,
            newConfirmedOdoKm = newConfirmedOdoKm,
            deltaOdoKm = deltaOdo,
            sumRawTripKm = roundMoney(sumG),
            scaleFactor = roundedScaleFactor,
            reconciledTrips = reconciled,
            sanityIssues = sanityIssues,
        )
    }
}
