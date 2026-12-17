package com.carhub.app.domain

import com.carhub.app.data.local.FuelLogEntity
import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.model.roundMoney
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

data class DrivingChartPoint(
    val label: String,
    val km: Double,
)

data class DrivingSummaryStats(
    val totalKm: Double = 0.0,
    val initialOdoKm: Double = 0.0,
    val avgKmPerDay: Double = 0.0,
    val avgKmPerWeek: Double = 0.0,
    val avgKmPerMonth: Double = 0.0,
    val dailyPoints: List<DrivingChartPoint> = emptyList(),
    val weeklyPoints: List<DrivingChartPoint> = emptyList(),
    val monthlyPoints: List<DrivingChartPoint> = emptyList(),
)

object DrivingAnalyticsEngine {

    private fun thaiWeekdayLabel(dayOfWeek: DayOfWeek): String = when (dayOfWeek) {
        DayOfWeek.MONDAY -> "จ."
        DayOfWeek.TUESDAY -> "อ."
        DayOfWeek.WEDNESDAY -> "พ."
        DayOfWeek.THURSDAY -> "พฤ."
        DayOfWeek.FRIDAY -> "ศ."
        DayOfWeek.SATURDAY -> "ส."
        DayOfWeek.SUNDAY -> "อา."
    }

    private fun thaiMonthLabel(monthValue: Int): String = when (monthValue) {
        1 -> "ม.ค."
        2 -> "ก.พ."
        3 -> "มี.ค."
        4 -> "เม.ย."
        5 -> "พ.ค."
        6 -> "มิ.ย."
        7 -> "ก.ค."
        8 -> "ส.ค."
        9 -> "ก.ย."
        10 -> "ต.ค."
        11 -> "พ.ย."
        else -> "ธ.ค."
    }

    fun computeSummary(
        trips: List<TripLogEntity>,
        fuelLogs: List<FuelLogEntity>,
        activeTripKm: Double = 0.0,
        today: LocalDate = LocalDate.now(),
        initialOdoKm: Double = 0.0,
    ): DrivingSummaryStats {
        val dailyKm = mutableMapOf<LocalDate, Double>()
        var spanStartOverride: LocalDate? = null
        val validTrips = trips.filterNot(OdoReconciliationEngine::isInitialOdoBaselineSpike)

        if (validTrips.isNotEmpty()) {
            for (trip in validTrips) {
                val tripDate = runCatching { LocalDate.parse(trip.startTime.take(10)) }.getOrNull() ?: continue
                val km = trip.adjustedOdoKm.takeIf { it.isFinite() && it > 0.0 } ?: continue
                dailyKm[tripDate] = (dailyKm[tripDate] ?: 0.0) + km
            }
        } else if (fuelLogs.size >= 2) {
            val sorted = fuelLogs.sortedWith(compareBy<FuelLogEntity> { it.odometerKm }.thenBy { it.date })
            val baselineFuel = sorted.firstOrNull { it.odometerKm > 0.0 } ?: sorted.first()
            spanStartOverride = runCatching { LocalDate.parse(baselineFuel.date.take(10)) }.getOrNull()
            for (i in 1 until sorted.size) {
                val prev = sorted[i - 1]
                val delta = sorted[i].odometerKm - prev.odometerKm
                if (prev.odometerKm <= 0.0 && delta > OdoSanityGuard.MAX_NORMAL_JUMP_KM) {
                    continue
                }
                if (delta.isFinite() && delta > 0.0) {
                    val logDate = runCatching { LocalDate.parse(sorted[i].date.take(10)) }.getOrNull() ?: continue
                    dailyKm[logDate] = (dailyKm[logDate] ?: 0.0) + delta
                }
            }
        }

        if (activeTripKm.isFinite() && activeTripKm > 0.0) {
            dailyKm[today] = (dailyKm[today] ?: 0.0) + activeTripKm
        }

        val totalKm = roundMoney(dailyKm.values.sum())
        val avgPerDay: Double
        val avgPerWeek: Double
        val avgPerMonth: Double
        if (totalKm <= 0.0) {
            avgPerDay = 0.0
            avgPerWeek = 0.0
            avgPerMonth = 0.0
        } else {
            val earliestDataDate = dailyKm.keys.minOrNull() ?: today
            val earliestDate = if (spanStartOverride != null && spanStartOverride.isBefore(earliestDataDate)) {
                spanStartOverride
            } else {
                earliestDataDate
            }
            val spanDays = maxOf(1L, ChronoUnit.DAYS.between(earliestDate, today) + 1L)
            avgPerDay = roundMoney(totalKm / spanDays.toDouble())
            avgPerWeek = roundMoney(totalKm / maxOf(1.0, spanDays.toDouble() / 7.0))
            avgPerMonth = roundMoney(totalKm / maxOf(1.0, spanDays.toDouble() / 30.0))
        }

        val dailyPoints = (6 downTo 0).map { offset ->
            val d = today.minusDays(offset.toLong())
            DrivingChartPoint(
                label = if (offset == 0) "วันนี้" else thaiWeekdayLabel(d.dayOfWeek),
                km = roundMoney(dailyKm[d] ?: 0.0),
            )
        }

        val weeklyPoints = (3 downTo 0).map { weeksAgo ->
            val end = today.minusDays((weeksAgo * 7).toLong())
            val start = end.minusDays(6L)
            var sum = 0.0
            for ((date, km) in dailyKm) {
                if (!date.isBefore(start) && !date.isAfter(end)) {
                    sum += km
                }
            }
            val label = if (weeksAgo == 0) "สัปดาห์นี้" else "W-$weeksAgo"
            DrivingChartPoint(label = label, km = roundMoney(sum))
        }

        val currentYm = YearMonth.from(today)
        val monthlyPoints = (5 downTo 0).map { monthsAgo ->
            val ym = currentYm.minusMonths(monthsAgo.toLong())
            var sum = 0.0
            for ((date, km) in dailyKm) {
                if (YearMonth.from(date) == ym) {
                    sum += km
                }
            }
            DrivingChartPoint(label = thaiMonthLabel(ym.monthValue), km = roundMoney(sum))
        }

        return DrivingSummaryStats(
            totalKm = totalKm,
            initialOdoKm = roundMoney(initialOdoKm.coerceAtLeast(0.0)),
            avgKmPerDay = avgPerDay,
            avgKmPerWeek = avgPerWeek,
            avgKmPerMonth = avgPerMonth,
            dailyPoints = dailyPoints,
            weeklyPoints = weeklyPoints,
            monthlyPoints = monthlyPoints,
        )
    }
}
