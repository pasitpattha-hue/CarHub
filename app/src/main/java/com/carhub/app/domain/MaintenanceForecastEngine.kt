package com.carhub.app.domain

import com.carhub.app.data.local.HubOutboxEntity
import com.carhub.app.data.local.MaintenanceLogEntity
import com.carhub.app.data.local.MaintenanceScheduleEntity
import com.carhub.app.data.model.ObligationConfidence
import com.carhub.app.data.model.UpcomingObligation
import com.carhub.app.data.model.roundMoney
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class ScheduleForecast(
    val schedule: MaintenanceScheduleEntity,
    val liveEstimatedOdoKm: Double,
    val dueOdoKm: Double?,
    val remainingKm: Double?,
    val dueDateIso: String?,
    val remainingDays: Long?,
    val urgencyScore: Double, // >= 1.0 means due or overdue
    val isDueSoon: Boolean,
    val isOverdue: Boolean,
    val triggerReason: String, // "KM" | "DAYS" | "OK"
    val estimatedCost: Double,
    val confidence: ObligationConfidence,
)

data class SplitMaintenanceSubmission(
    val maintenanceLog: MaintenanceLogEntity,
    val outboxEvents: List<HubOutboxEntity>,
)

object MaintenanceForecastEngine {

    /**
     * Live Estimated ODO = lastConfirmedOdoKm + sum(pendingTripsKm)
     */
    fun computeLiveEstimatedOdo(
        lastConfirmedOdoKm: Double,
        pendingTripsKm: Double,
    ): Double = roundMoney(lastConfirmedOdoKm + pendingTripsKm.coerceAtLeast(0.0))

    /**
     * Evaluates schedules using whichever-comes-first (km OR days) and computes
     * estimated budget from last 3 matching MaintenanceLogs vs baselineCost.
     */
    fun evaluateSchedules(
        schedules: List<MaintenanceScheduleEntity>,
        historyLogs: List<MaintenanceLogEntity>,
        liveEstimatedOdoKm: Double,
        todayIso: String,
    ): List<ScheduleForecast> {
        val today = LocalDate.parse(todayIso.take(10))

        return schedules.filter { it.isActive }.map { schedule ->
            val dueOdo = schedule.intervalKm?.let { roundMoney(schedule.lastDoneOdoKm + it) }
            val remainingKm = dueOdo?.let { roundMoney(it - liveEstimatedOdoKm) }

            val lastDoneDate = runCatching { LocalDate.parse(schedule.lastDoneDate.take(10)) }.getOrNull()
            val dueDate = if (schedule.intervalDays != null && lastDoneDate != null) {
                lastDoneDate.plusDays(schedule.intervalDays.toLong())
            } else {
                null
            }
            val remainingDays = dueDate?.let { ChronoUnit.DAYS.between(today, it) }

            val kmRatio = if (schedule.intervalKm != null && schedule.intervalKm > 0.0) {
                (liveEstimatedOdoKm - schedule.lastDoneOdoKm) / schedule.intervalKm
            } else {
                0.0
            }
            val daysRatio = if (schedule.intervalDays != null && schedule.intervalDays > 0 && remainingDays != null) {
                (schedule.intervalDays - remainingDays).toDouble() / schedule.intervalDays.toDouble()
            } else {
                0.0
            }

            val urgency = maxOf(kmRatio, daysRatio)
            val isOverdue = (remainingKm != null && remainingKm <= 0.0) || (remainingDays != null && remainingDays <= 0L)
            val isDueSoon = isOverdue ||
                (remainingKm != null && remainingKm <= 1000.0) ||
                (remainingDays != null && remainingDays <= 30L) ||
                urgency >= 0.85

            val triggerReason = when {
                kmRatio >= daysRatio && schedule.intervalKm != null -> "KM"
                schedule.intervalDays != null -> "DAYS"
                else -> "OK"
            }

            val (estCost, confidence) = estimateBudget(schedule, historyLogs)

            ScheduleForecast(
                schedule = schedule,
                liveEstimatedOdoKm = liveEstimatedOdoKm,
                dueOdoKm = dueOdo,
                remainingKm = remainingKm,
                dueDateIso = dueDate?.toString(),
                remainingDays = remainingDays,
                urgencyScore = roundMoney(urgency),
                isDueSoon = isDueSoon,
                isOverdue = isOverdue,
                triggerReason = triggerReason,
                estimatedCost = estCost,
                confidence = confidence,
            )
        }.sortedWith(compareByDescending<ScheduleForecast> { it.urgencyScore }.thenBy { it.remainingDays ?: Long.MAX_VALUE })
    }

    fun estimateBudget(
        schedule: MaintenanceScheduleEntity,
        historyLogs: List<MaintenanceLogEntity>,
    ): Pair<Double, ObligationConfidence> {
        val recent = historyLogs
            .filter {
                it.vehicleId == schedule.vehicleId &&
                    (it.scheduleId == schedule.id || it.itemKey == schedule.itemKey) &&
                    it.totalCost > 0.0
            }
            .sortedByDescending { it.date }
            .take(3)

        if (recent.isNotEmpty()) {
            val avg = roundMoney(recent.map { it.totalCost }.average())
            return avg to ObligationConfidence.HISTORICAL_AVG
        }
        return roundMoney(schedule.baselineCost) to ObligationConfidence.BASELINE
    }

    /**
     * Emits 30-90 day UPCOMING_OBLIGATIONS for the Shared Hub Contract.
     */
    fun buildUpcomingObligations(
        forecasts: List<ScheduleForecast>,
        horizonDays: Long = 90L,
        updatedAt: String,
    ): List<UpcomingObligation> {
        return forecasts.filter { forecast ->
            forecast.estimatedCost > 0.0 && (
                forecast.isOverdue ||
                    (forecast.remainingDays != null && forecast.remainingDays <= horizonDays) ||
                    (forecast.remainingKm != null && forecast.remainingKm <= 2500.0)
                )
        }.map { forecast ->
            UpcomingObligation(
                obligationId = "car_obl_${forecast.schedule.id}_${forecast.dueDateIso ?: "odo"}",
                sourceApp = "car_hub",
                title = forecast.schedule.title,
                dueDate = forecast.dueDateIso ?: updatedAt.take(10),
                estimatedAmount = roundMoney(forecast.estimatedCost),
                confidence = forecast.confidence.wireValue,
                remainingKm = forecast.remainingKm,
                remainingDays = forecast.remainingDays,
                categoryHint = if (forecast.schedule.category == com.carhub.app.data.model.MaintenanceCategory.TAX_INSURANCE) {
                    "ต่อภาษี/ประกันรถ"
                } else {
                    "บำรุงรักษารถยนต์"
                },
                updatedAt = updatedAt,
            )
        }
    }

    /**
     * Builds a MaintenanceLog with Split Parts + Labor linkage so pre-bought parts
     * are NOT double-counted in Money Expense HUB_OUTBOX.
     */
    fun buildSplitMaintenanceSubmission(
        logId: String,
        vehicleId: String,
        scheduleId: String?,
        year: Int,
        category: com.carhub.app.data.model.MaintenanceCategory,
        itemKey: String,
        title: String,
        date: String,
        odometerKm: Double,
        partsCost: Double,
        laborCost: Double,
        partsPreBought: Boolean,
        existingPartsTxRefId: String = "",
        workshopName: String = "",
        note: String = "",
        updatedAt: String,
    ): SplitMaintenanceSubmission {
        val cleanParts = roundMoney(partsCost.coerceAtLeast(0.0))
        val cleanLabor = roundMoney(laborCost.coerceAtLeast(0.0))
        val total = roundMoney(cleanParts + cleanLabor)

        val partsRefId = when {
            cleanParts <= 0.0 -> ""
            partsPreBought && existingPartsTxRefId.isNotBlank() -> existingPartsTxRefId
            else -> "car_maint_parts_${year}_$logId"
        }
        val laborRefId = if (cleanLabor > 0.0) "car_maint_labor_${year}_$logId" else ""

        val log = MaintenanceLogEntity(
            id = logId,
            vehicleId = vehicleId,
            scheduleId = scheduleId,
            year = year,
            category = category,
            itemKey = itemKey,
            title = title,
            date = date,
            odometerKm = roundMoney(odometerKm),
            partsCost = cleanParts,
            laborCost = cleanLabor,
            totalCost = total,
            partsPreBought = partsPreBought,
            linkedPartsTxRefId = partsRefId,
            linkedLaborTxRefId = laborRefId,
            workshopName = workshopName,
            note = note,
            updatedAt = updatedAt,
        )

        val events = mutableListOf<HubOutboxEntity>()
        val outboxSubCategory = if (category == com.carhub.app.data.model.MaintenanceCategory.TAX_INSURANCE) {
            "ต่อภาษี/พ.ร.บ./ประกันรถ"
        } else {
            "บำรุงรักษารถยนต์"
        }
        // Only emit parts outbox event when parts were NOT pre-bought (prevents double counting!)
        if (cleanParts > 0.0 && !partsPreBought) {
            events.add(
                HubOutboxEntity(
                    externalRefId = partsRefId,
                    sourceApp = "car_hub",
                    sourceYear = year,
                    type = "expense",
                    subCategory = outboxSubCategory,
                    amount = cleanParts,
                    date = date,
                    title = "$title (อะไหล่/บิล)",
                    note = workshopName.ifBlank { note },
                    linkedEntityId = logId,
                    status = "pending_review",
                    updatedAt = updatedAt,
                )
            )
        }
        if (cleanLabor > 0.0) {
            events.add(
                HubOutboxEntity(
                    externalRefId = laborRefId,
                    sourceApp = "car_hub",
                    sourceYear = year,
                    type = "expense",
                    subCategory = outboxSubCategory,
                    amount = cleanLabor,
                    date = date,
                    title = "$title (ค่าแรง)",
                    note = workshopName.ifBlank { note },
                    linkedEntityId = logId,
                    status = "pending_review",
                    updatedAt = updatedAt,
                )
            )
        }

        return SplitMaintenanceSubmission(maintenanceLog = log, outboxEvents = events)
    }
}
