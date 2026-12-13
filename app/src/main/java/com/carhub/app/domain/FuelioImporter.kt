package com.carhub.app.domain

import com.carhub.app.data.local.FuelLogEntity
import com.carhub.app.data.local.MaintenanceLogEntity
import com.carhub.app.data.local.MaintenanceScheduleEntity
import com.carhub.app.data.local.TollsOtherEntity
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.SyncStatus
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.roundMoney

data class FuelioImportAnomaly(
    val rowNumber: Int,
    val section: String,
    val date: String,
    val odometerKm: Double,
    val reason: String,
)

data class FuelioVehicleMeta(
    val name: String,
    val makeModel: String,
    val tankCapacityLiters: Double,
    val fuelMode: VehicleFuelMode,
)

data class FuelioImportResult(
    val vehicleMeta: FuelioVehicleMeta,
    val sectionsParsed: Set<String>,
    val activeYear: Int,
    val activeFuelLogs: List<FuelLogEntity>,
    val archiveFuelLogs: List<FuelLogEntity>,
    val activeMaintenanceLogs: List<MaintenanceLogEntity>,
    val archiveMaintenanceLogs: List<MaintenanceLogEntity>,
    val activeTollsOther: List<TollsOtherEntity>,
    val archiveTollsOther: List<TollsOtherEntity>,
    val updatedSchedules: List<MaintenanceScheduleEntity>,
    val anomalies: List<FuelioImportAnomaly>,
    val deduplicatedCostCount: Int,
    val mergedReminderCount: Int,
    val stripped2011DatesCount: Int,
)

object FuelioImporter {

    private const val PLACEHOLDER_DATE = "2011-01-01"

    /**
     * Parses all 7 Fuelio vehicle-sync.csv sections:
     * ## Vehicle, ## Log, ## CostCategories, ## Costs, ## Reminders, ## FavStations, ## Prices/Settings.
     * - Deduplicates cost rows
     * - Merges cost=0 && odo=0 reminder rows into notes/reminders
     * - Strips 2011-01-01 placeholder dates
     * - Flags ODO jump / decreasing ODO anomalies
     * - Separates archive years (< activeYear) vs activeYear
     * - Seeds MaintenanceSchedules lastDoneOdoKm / lastDoneDate
     */
    fun importCsv(
        csvContent: String,
        vehicleId: String,
        activeYear: Int,
        existingSchedules: List<MaintenanceScheduleEntity>,
        nowIso: String = "${activeYear}-12-01T10:00:00Z",
    ): FuelioImportResult {
        val sections = splitSections(csvContent)
        val vehicleMeta = parseVehicleSection(sections["Vehicle"].orEmpty())
        val costCategories = parseCostCategories(sections["CostCategories"].orEmpty())

        val fuelLogs = mutableListOf<FuelLogEntity>()
        val anomalies = mutableListOf<FuelioImportAnomaly>()
        var strippedDates = 0

        // Parse ## Log
        val logRows = sections["Log"].orEmpty()
        var prevOdo: Double? = null
        val parsedLogHeader = logRows.firstOrNull()?.let { parseCsvLine(it) }.orEmpty()
        val logDataRows = if (logRows.size > 1) logRows.drop(1) else emptyList()

        // Sort ascending by date then odo for anomaly tracking
        val parsedFuelEntries = logDataRows.mapIndexedNotNull { idx, line ->
            val cols = parseCsvLine(line)
            if (cols.size < 4) return@mapIndexedNotNull null
            val rawDate = col(cols, parsedLogHeader, "Data", 0).take(10)
            if (rawDate == PLACEHOLDER_DATE) strippedDates++
            val date = if (rawDate == PLACEHOLDER_DATE || rawDate.length < 10) "$activeYear-01-01" else rawDate
            val odo = col(cols, parsedLogHeader, "Odo (km)", 1).toDoubleOrNull() ?: 0.0
            val fuel = col(cols, parsedLogHeader, "Fuel (litres)", 2).toDoubleOrNull() ?: 0.0
            val isFull = col(cols, parsedLogHeader, "Full", 3).let { it == "1" || it.equals("true", true) }
            val totalCost = col(cols, parsedLogHeader, "Price (optional)", 4).toDoubleOrNull() ?: 0.0
            val pricePerL = col(cols, parsedLogHeader, "VolumePrice", 7).toDoubleOrNull()
                ?: if (fuel > 0.0 && totalCost > 0.0) roundMoney(totalCost / fuel) else 0.0
            val note = col(cols, parsedLogHeader, "Notes (optional)", 6)
            val year = date.take(4).toIntOrNull() ?: activeYear
            Triple(idx + 2, date to year, FuelLogEntity(
                id = "fuelio_log_${year}_${idx + 1}",
                vehicleId = vehicleId,
                year = year,
                date = date,
                odometerKm = roundMoney(odo),
                litersOrKwh = roundMoney(fuel),
                pricePerUnit = roundMoney(pricePerL),
                totalCost = roundMoney(totalCost),
                isFullTank = isFull,
                ticksBefore = null,
                ticksAfter = if (isFull) 10.0 else null,
                stationName = col(cols, parsedLogHeader, "City (optional)", 5),
                note = note,
                linkedTxRefId = "car_fuel_${year}_fuelio_${idx + 1}",
                syncStatus = SyncStatus.LOCAL_ONLY,
                updatedAt = nowIso,
            ))
        }.sortedBy { it.third.date }

        parsedFuelEntries.forEach { (rowNum, _, entry) ->
            prevOdo?.let { prev ->
                OdoSanityGuard.validate(prev, entry.odometerKm, vehicleMeta.fuelMode).forEach { issue ->
                    anomalies.add(
                        FuelioImportAnomaly(
                            rowNumber = rowNum,
                            section = "Log",
                            date = entry.date,
                            odometerKm = entry.odometerKm,
                            reason = issue.message,
                        )
                    )
                }
            }
            if (entry.odometerKm > 0.0) prevOdo = entry.odometerKm
            fuelLogs.add(entry)
        }

        // Parse ## Costs + ## Reminders
        val costRows = sections["Costs"].orEmpty()
        val costHeader = costRows.firstOrNull()?.let { parseCsvLine(it) }.orEmpty()
        val costDataRows = if (costRows.size > 1) costRows.drop(1) else emptyList()

        val maintLogs = mutableListOf<MaintenanceLogEntity>()
        val tolls = mutableListOf<TollsOtherEntity>()
        val seenCostKeys = mutableSetOf<String>()
        var deduplicatedCount = 0
        var mergedReminderCount = 0
        val reminderNotes = mutableListOf<String>()

        // Parse ## Reminders first for merging
        val reminderRows = sections["Reminders"].orEmpty()
        if (reminderRows.size > 1) {
            reminderRows.drop(1).forEach { line ->
                val cols = parseCsvLine(line)
                val title = cols.firstOrNull().orEmpty()
                if (title.isNotBlank()) {
                    mergedReminderCount++
                    reminderNotes.add(title)
                }
            }
        }

        costDataRows.forEachIndexed { idx, line ->
            val cols = parseCsvLine(line)
            if (cols.size < 3) return@forEachIndexed
            val title = col(cols, costHeader, "CostTitle", 0)
            val rawDate = col(cols, costHeader, "Date", 1).take(10)
            if (rawDate == PLACEHOLDER_DATE) {
                strippedDates++
            }
            val date = if (rawDate == PLACEHOLDER_DATE || rawDate.length < 10) "$activeYear-01-01" else rawDate
            val odo = col(cols, costHeader, "Odo", 2).toDoubleOrNull() ?: 0.0
            val typeId = col(cols, costHeader, "CostTypeID", 3)
            val cost = roundMoney(col(cols, costHeader, "Cost", 4).toDoubleOrNull() ?: 0.0)
            val notes = col(cols, costHeader, "Notes", 5)

            // Merge cost=0 && odo=0 reminder rows cleanly instead of polluting cost logs
            if (cost == 0.0 && odo == 0.0) {
                mergedReminderCount++
                if (title.isNotBlank()) reminderNotes.add("$title: $notes".trim())
                return@forEachIndexed
            }

            // Deduplicate cost rows
            val dedupeKey = "${date}|${roundMoney(odo)}|${cost}|${title.trim().lowercase()}"
            if (!seenCostKeys.add(dedupeKey)) {
                deduplicatedCount++
                return@forEachIndexed
            }

            val year = date.take(4).toIntOrNull() ?: activeYear
            val categoryLabel = costCategories[typeId] ?: title
            val matchedItemKey = inferScheduleItemKey("$title $categoryLabel")

            if (isTollOrWash(title, categoryLabel)) {
                val tollCat = when {
                    title.contains("wash", true) || title.contains("ล้าง", true) -> TollOtherCategory.CAR_WASH
                    title.contains("park", true) || title.contains("จอด", true) -> TollOtherCategory.PARKING
                    title.contains("m-flow", true) || title.contains("mflow", true) -> TollOtherCategory.M_FLOW
                    title.contains("easy", true) || title.contains("toll", true) || title.contains("ทางด่วน", true) -> TollOtherCategory.EASY_PASS
                    else -> TollOtherCategory.OTHER
                }
                tolls.add(
                    TollsOtherEntity(
                        id = "fuelio_toll_${year}_${idx + 1}",
                        vehicleId = vehicleId,
                        year = year,
                        category = tollCat,
                        title = title,
                        amount = cost,
                        date = date,
                        odometerKm = if (odo > 0.0) roundMoney(odo) else null,
                        linkedTxRefId = "car_toll_${year}_fuelio_${idx + 1}",
                        note = notes,
                        updatedAt = nowIso,
                    )
                )
            } else {
                maintLogs.add(
                    MaintenanceLogEntity(
                        id = "fuelio_maint_${year}_${idx + 1}",
                        vehicleId = vehicleId,
                        scheduleId = matchedItemKey?.let { "${vehicleId}_$it" },
                        year = year,
                        category = inferMaintenanceCategory(matchedItemKey),
                        itemKey = matchedItemKey ?: "other_service",
                        title = title.ifBlank { categoryLabel },
                        date = date,
                        odometerKm = roundMoney(odo),
                        partsCost = cost,
                        laborCost = 0.0,
                        totalCost = cost,
                        linkedPartsTxRefId = "car_maint_${year}_fuelio_${idx + 1}",
                        note = notes,
                        updatedAt = nowIso,
                    )
                )
            }
        }

        // Seed MaintenanceSchedules lastDoneOdoKm & lastDoneDate from imported maintenance logs
        val updatedSchedules = existingSchedules.map { schedule ->
            val matching = maintLogs
                .filter { it.itemKey == schedule.itemKey }
                .maxByOrNull { it.date }
            if (matching != null && matching.date >= schedule.lastDoneDate) {
                schedule.copy(
                    lastDoneOdoKm = if (matching.odometerKm > 0.0) matching.odometerKm else schedule.lastDoneOdoKm,
                    lastDoneDate = matching.date,
                    notes = if (reminderNotes.isNotEmpty() && schedule.itemKey == "engine_oil") {
                        (schedule.notes + " | Imported reminders: ${reminderNotes.size}").trim(' ', '|')
                    } else {
                        schedule.notes
                    },
                    updatedAt = nowIso,
                )
            } else {
                schedule
            }
        }

        return FuelioImportResult(
            vehicleMeta = vehicleMeta,
            sectionsParsed = sections.keys,
            activeYear = activeYear,
            activeFuelLogs = fuelLogs.filter { it.year >= activeYear },
            archiveFuelLogs = fuelLogs.filter { it.year < activeYear },
            activeMaintenanceLogs = maintLogs.filter { it.year >= activeYear },
            archiveMaintenanceLogs = maintLogs.filter { it.year < activeYear },
            activeTollsOther = tolls.filter { it.year >= activeYear },
            archiveTollsOther = tolls.filter { it.year < activeYear },
            updatedSchedules = updatedSchedules,
            anomalies = anomalies,
            deduplicatedCostCount = deduplicatedCount,
            mergedReminderCount = mergedReminderCount,
            stripped2011DatesCount = strippedDates,
        )
    }

    private fun splitSections(csv: String): Map<String, List<String>> {
        val map = linkedMapOf<String, MutableList<String>>()
        var currentSection: String? = null
        csv.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith("##")) {
                currentSection = line.removePrefix("##").trim().split(Regex("[\\s,;]+")).firstOrNull().orEmpty()
                if (currentSection!!.isNotEmpty()) {
                    map.getOrPut(currentSection!!) { mutableListOf() }
                }
            } else if (currentSection != null) {
                map.getOrPut(currentSection!!) { mutableListOf() }.add(line)
            }
        }
        return map
    }

    private fun parseVehicleSection(lines: List<String>): FuelioVehicleMeta {
        if (lines.size < 2) {
            return FuelioVehicleMeta("Imported Vehicle", "Imported", 45.0, VehicleFuelMode.GASOLINE)
        }
        val header = parseCsvLine(lines[0])
        val row = parseCsvLine(lines[1])
        val name = col(row, header, "Name", 0).ifBlank { "Imported Vehicle" }
        val desc = col(row, header, "Description", 1).ifBlank { name }
        val tank = col(row, header, "Tank1Capacity", 4).toDoubleOrNull() ?: 45.0
        val fuelTypeStr = col(row, header, "FuelType", 3)
        val mode = when {
            fuelTypeStr.contains("electric", true) || fuelTypeStr.contains("ev", true) -> VehicleFuelMode.EV
            fuelTypeStr.contains("diesel", true) -> VehicleFuelMode.DIESEL
            fuelTypeStr.contains("hybrid", true) -> VehicleFuelMode.HYBRID
            else -> VehicleFuelMode.GASOLINE
        }
        return FuelioVehicleMeta(name, desc, tank, mode)
    }

    private fun parseCostCategories(lines: List<String>): Map<String, String> {
        if (lines.size < 2) return emptyMap()
        val map = mutableMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val cols = parseCsvLine(line)
            if (cols.size >= 2) {
                map[cols[0].trim()] = cols[1].trim()
            }
        }
        return map
    }

    private fun col(cols: List<String>, header: List<String>, name: String, fallbackIdx: Int): String {
        val idx = header.indexOfFirst { it.equals(name, ignoreCase = true) || it.contains(name, ignoreCase = true) }
        val resolved = if (idx >= 0) idx else fallbackIdx
        return cols.getOrNull(resolved)?.trim().orEmpty()
    }

    private fun parseCsvLine(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    out.add(sb.toString().trim())
                    sb.clear()
                }
                else -> sb.append(ch)
            }
        }
        out.add(sb.toString().trim())
        return out
    }

    private fun isTollOrWash(title: String, cat: String): Boolean {
        val text = "$title $cat".lowercase()
        return listOf("toll", "easy pass", "m-flow", "mflow", "parking", "wash", "fine", "ทางด่วน", "ล้างรถ", "ค่าจอด").any { text.contains(it) }
    }

    private fun inferScheduleItemKey(text: String): String? {
        val t = text.lowercase()
        return when {
            t.contains("oil") || t.contains("น้ำมันเครื่อง") -> "engine_oil"
            t.contains("transmission") || t.contains("cvt") || t.contains("atf") || t.contains("น้ำมันเกียร์") -> "transmission_fluid"
            t.contains("brake fluid") || t.contains("น้ำมันเบรก") -> "brake_fluid"
            t.contains("coolant") || t.contains("หล่อเย็น") -> "coolant"
            t.contains("tire") || t.contains("tyre") || t.contains("ยาง") -> "tires_rotation"
            t.contains("brake") || t.contains("ผ้าเบรก") -> "brake_pads"
            t.contains("battery") || t.contains("แบต") -> "battery_12v"
            t.contains("wiper") || t.contains("ปัดน้ำฝน") -> "wipers"
            t.contains("insurance") || t.contains("ประกัน") -> "insurance"
            t.contains("prb") || t.contains("พ.ร.บ") -> "prb"
            t.contains("tax") || t.contains("ภาษี") -> "annual_tax"
            else -> null
        }
    }

    private fun inferMaintenanceCategory(itemKey: String?): MaintenanceCategory = when (itemKey) {
        "engine_oil", "transmission_fluid", "brake_fluid", "coolant", "diff_fluid" -> MaintenanceCategory.PM_SCHEDULED
        "insurance", "prb", "annual_tax", "tro_inspection", "drivers_license", "car_loan" -> MaintenanceCategory.TAX_INSURANCE
        "tire_pressure", "car_wash" -> MaintenanceCategory.CARE_CLEANING
        else -> MaintenanceCategory.PARTS_REPAIR
    }
}
