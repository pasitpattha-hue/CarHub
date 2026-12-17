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
    val inferredInitialOdoKm: Double? = null,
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

    const val MIN_CALIBRATED_RATIO = 0.70
    const val MAX_CALIBRATED_RATIO = 1.40

    /**
     * Estimates trip ODO distance while pending reconciliation using the vehicle's learned
     * GPS-to-ODO calibration ratio (or direct OBD speed-integrated distance if available).
     */
    fun estimateAdjustedDistanceKm(
        rawGpsKm: Double,
        obdDistanceKm: Double = 0.0,
        odoScaleRatio: Double = 1.0,
    ): Double {
        if (obdDistanceKm > 0.0) return roundMoney(obdDistanceKm)
        val safeRatio = if (odoScaleRatio.isFinite() && odoScaleRatio > 0.0) {
            odoScaleRatio.coerceIn(MIN_CALIBRATED_RATIO, MAX_CALIBRATED_RATIO)
        } else {
            1.0
        }
        return roundMoney(rawGpsKm.coerceAtLeast(0.0) * safeRatio)
    }

    /**
     * Updates the vehicle's persistent GPS-to-ODO calibration ratio (`odoScaleRatio`)
     * when the driver confirms actual dashboard ODO (e.g., on Home geofence arrival or fuel fill-up).
     *
     * Uses distance-weighted adaptive smoothing so longer drives carry higher calibration weight,
     * while ignoring unlogged gaps or extreme outliers (< 0.50x or > 2.00x).
     */
    fun computeCalibratedOdoRatio(
        previousRatio: Double,
        segmentScaleFactor: Double,
        sumRawGpsKm: Double,
    ): Double {
        val cleanPrev = if (previousRatio.isFinite() && previousRatio > 0.0) {
            previousRatio.coerceIn(MIN_CALIBRATED_RATIO, MAX_CALIBRATED_RATIO)
        } else {
            1.0
        }
        if (!segmentScaleFactor.isFinite() || !sumRawGpsKm.isFinite()) return cleanPrev
        if (sumRawGpsKm < 0.5 || segmentScaleFactor !in 0.50..2.00) return cleanPrev

        val clampedSegment = segmentScaleFactor.coerceIn(MIN_CALIBRATED_RATIO, MAX_CALIBRATED_RATIO)
        val blended = if (kotlin.math.abs(cleanPrev - 1.0) < 0.0001) {
            clampedSegment
        } else {
            val alpha = (sumRawGpsKm / 50.0).coerceIn(0.25, 0.75)
            ((1.0 - alpha) * cleanPrev) + (alpha * clampedSegment)
        }
        return kotlin.math.round(blended.coerceIn(MIN_CALIBRATED_RATIO, MAX_CALIBRATED_RATIO) * 10000.0) / 10000.0
    }

    /**
     * Detects legacy corrupted trip buckets caused when an initial vehicle ODO of 0.0
     * was later reconciled against the car's real dashboard odometer (e.g. 0 -> 240,042 km).
     */
    fun isInitialOdoBaselineSpike(trip: TripLogEntity): Boolean {
        if (trip.checkpointStart > 0.0 || trip.adjustedOdoKm <= OdoSanityGuard.MAX_NORMAL_JUMP_KM) {
            return false
        }
        if (trip.isUnloggedBucket || trip.triggerSource == TriggerSource.UNLOGGED_BUCKET) {
            return true
        }
        if (trip.scaleFactor > 5.0) return true
        val base = if (trip.obdDistanceKm > 0.0) trip.obdDistanceKm else trip.rawGpsKm
        return base <= 0.0 || (trip.adjustedOdoKm / base) > 5.0
    }

    /**
     * Reconciles pending trips against a confirmed odometer checkpoint:
     * d_i = g_i * (ΔODO / ΣG), keeping rawGpsKm & scaleFactor.
     * Creates an unlogged bucket trip when ΣG == 0 and ΔODO > 0 (unless anchoring initial ODO from 0.0).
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
        val ordered = pendingTrips.sortedBy { it.startTime }
        val baseDistances = ordered.map { trip ->
            if (trip.obdDistanceKm > 0.0) trip.obdDistanceKm else trip.rawGpsKm.coerceAtLeast(0.0)
        }
        val sumG = baseDistances.sum()
        val cleanNewOdo = roundMoney(newConfirmedOdoKm)

        // When starting ODO was unanchored (<= 0.0), treat first high dashboard ODO confirmation
        // as the vehicle's Starting ODO baseline instead of fabricating a massive 0 -> ODO trip spike.
        if (lastConfirmedOdoKm <= 0.0 && cleanNewOdo > 0.0) {
            if (sumG <= 0.0) {
                return OdoReconciliationResult(
                    lastConfirmedOdoKm = cleanNewOdo,
                    newConfirmedOdoKm = cleanNewOdo,
                    deltaOdoKm = 0.0,
                    sumRawTripKm = 0.0,
                    scaleFactor = 1.0,
                    reconciledTrips = emptyList(),
                    sanityIssues = emptyList(),
                    inferredInitialOdoKm = cleanNewOdo,
                )
            }
            val isUnanchoredExistingCar = (cleanNewOdo - sumG) > OdoSanityGuard.MAX_NORMAL_JUMP_KM ||
                (cleanNewOdo > 100.0 && (cleanNewOdo / sumG) > 3.0)
            if (isUnanchoredExistingCar) {
                val inferredStart = roundMoney((cleanNewOdo - sumG).coerceAtLeast(0.0))
                var runningCheckpoint = inferredStart
                val rebased = ordered.mapIndexed { idx, trip ->
                    val g = roundMoney(baseDistances[idx])
                    val startOdo = runningCheckpoint
                    val endOdo = if (idx == ordered.lastIndex) cleanNewOdo else roundMoney(startOdo + g)
                    runningCheckpoint = endOdo
                    trip.copy(
                        adjustedOdoKm = g,
                        scaleFactor = 1.0,
                        checkpointStart = startOdo,
                        checkpointEnd = endOdo,
                        isReconciled = true,
                        updatedAt = timestampIso,
                    )
                }
                return OdoReconciliationResult(
                    lastConfirmedOdoKm = inferredStart,
                    newConfirmedOdoKm = cleanNewOdo,
                    deltaOdoKm = roundMoney(sumG),
                    sumRawTripKm = roundMoney(sumG),
                    scaleFactor = 1.0,
                    reconciledTrips = rebased,
                    sanityIssues = emptyList(),
                    inferredInitialOdoKm = inferredStart,
                )
            }
        }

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
