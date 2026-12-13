import type {
  FuelLog,
  MaintenanceCategory,
  MaintenanceLog,
  MaintenanceSchedule,
  Vehicle,
} from '../types/carhub';
import { normalizeIsoDate, round2, roundMoney } from '../utils/formatters';
import { checkOdoSanity, type SanityGuardAlert } from './odoReconciliation';

export interface FuelioAnomaly {
  anomalyId: string;
  sourceSection: 'Log' | 'Costs';
  rowIndex: number;
  date: string;
  title: string;
  previousOdoKm: number;
  reportedOdoKm: number;
  liters?: number;
  alerts: SanityGuardAlert[];
  resolution: 'pending' | 'accept' | 'skip' | 'edit_odo';
  editedOdoKm?: number;
}

export interface FuelioParsedStation {
  stationId: string;
  name: string;
  lat?: number;
  lng?: number;
}

export interface FuelioParsedTireInfo {
  name: string;
  frontPsi?: number;
  rearPsi?: number;
  notes?: string;
}

export interface FuelioImportPreview {
  sectionsParsed: string[];
  vehiclePatch: Partial<Vehicle>;
  activeYear: number;
  fuelLogsActive: FuelLog[];
  fuelLogsArchive: Record<number, FuelLog[]>;
  maintenanceLogsActive: MaintenanceLog[];
  maintenanceLogsArchive: Record<number, MaintenanceLog[]>;
  mergedReminders: MaintenanceSchedule[];
  stations: FuelioParsedStation[];
  tires: FuelioParsedTireInfo[];
  anomalies: FuelioAnomaly[];
  stats: {
    rawLogRows: number;
    rawCostRows: number;
    deduplicatedCosts: number;
    mergedZeroCostReminders: number;
    strippedPlaceholderDates: number;
    archiveRecordCount: number;
    activeRecordCount: number;
  };
}

const PLACEHOLDER_DATES = new Set(['2011-01-01', '1970-01-01', '1900-01-01']);

export function parseCsvRow(line: string): string[] {
  const result: string[] = [];
  let current = '';
  let inQuotes = false;

  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (ch === '"') {
      if (inQuotes && line[i + 1] === '"') {
        current += '"';
        i++;
      } else {
        inQuotes = !inQuotes;
      }
    } else if (ch === ',' && !inQuotes) {
      result.push(current.trim());
      current = '';
    } else {
      current += ch;
    }
  }
  result.push(current.trim());
  return result;
}

function stripPlaceholderDate(raw: string): { date: string; wasStripped: boolean } {
  const norm = normalizeIsoDate(raw);
  if (!norm || PLACEHOLDER_DATES.has(norm)) {
    return { date: '', wasStripped: PLACEHOLDER_DATES.has(norm) };
  }
  return { date: norm, wasStripped: false };
}

function inferCategoryFromTitle(title: string): MaintenanceCategory {
  const lower = title.toLowerCase();
  if (lower.includes('wash') || lower.includes('ล้าง') || lower.includes('psi') || lower.includes('ลมยาง')) {
    return 'care_cleaning';
  }
  if (
    lower.includes('insurance') ||
    lower.includes('tax') ||
    lower.includes('prb') ||
    lower.includes('ตรอ') ||
    lower.includes('ประกัน') ||
    lower.includes('ภาษี') ||
    lower.includes('พ.ร.บ')
  ) {
    return 'tax_insurance';
  }
  if (
    lower.includes('oil') ||
    lower.includes('fluid') ||
    lower.includes('coolant') ||
    lower.includes('brake') ||
    lower.includes('filter') ||
    lower.includes('น้ำมัน') ||
    lower.includes('กรอง')
  ) {
    return 'pm_scheduled';
  }
  return 'parts_repair';
}

function toNum(val: string | undefined): number {
  if (!val) return 0;
  const cleaned = val.replace(/[^0-9.-]/g, '');
  const parsed = Number(cleaned);
  return Number.isFinite(parsed) ? parsed : 0;
}

function toBool(val: string | undefined): boolean {
  if (!val) return false;
  const lower = val.trim().toLowerCase();
  return lower === '1' || lower === 'true' || lower === 'yes';
}

function mapRowsByHeader(lines: string[]): Array<Record<string, string>> {
  if (lines.length < 2) return [];
  const headers = parseCsvRow(lines[0]).map((h) => h.replace(/^\uFEFF/, '').trim());
  const rows: Array<Record<string, string>> = [];
  for (let i = 1; i < lines.length; i++) {
    const line = lines[i].trim();
    if (!line) continue;
    const cols = parseCsvRow(line);
    const obj: Record<string, string> = {};
    headers.forEach((header, idx) => {
      obj[header] = cols[idx] ?? '';
    });
    rows.push(obj);
  }
  return rows;
}

function getField(row: Record<string, string>, keys: string[]): string {
  const entries = Object.entries(row);
  for (const key of keys) {
    const exact = row[key];
    if (exact !== undefined && exact !== '') return exact;
    const found = entries.find(([k]) => k.toLowerCase() === key.toLowerCase());
    if (found && found[1] !== '') return found[1];
  }
  return '';
}

/**
 * Parses a Fuelio vehicle-1-sync.csv string across all 7 sections, deduplicates costs,
 * merges cost=0/odo=0 reminder rows, strips 2011-01-01 dates, flags ODO anomalies,
 * and splits records into archive years vs activeYear.
 */
export function parseFuelioCsv(
  csvText: string,
  options: {
    vehicleId: string;
    activeYear: number;
    existingSchedules?: MaintenanceSchedule[];
    powertrain?: Vehicle['powertrain'];
  }
): FuelioImportPreview {
  const cleanText = csvText.replace(/^\uFEFF/, '');
  const rawLines = cleanText.split(/\r?\n/);

  const sections = new Map<string, string[]>();
  const sectionsParsed: string[] = [];
  let currentSection = '';

  for (const rawLine of rawLines) {
    const trimmed = rawLine.trim();
    if (!trimmed) continue;
    if (trimmed.startsWith('##')) {
      currentSection = trimmed.replace(/^#+\s*/, '').trim();
      if (!sections.has(currentSection)) {
        sections.set(currentSection, []);
        sectionsParsed.push(currentSection);
      }
      continue;
    }
    if (currentSection) {
      sections.get(currentSection)!.push(rawLine);
    }
  }

  const findSectionRows = (aliases: string[]): Array<Record<string, string>> => {
    for (const [secName, secLines] of sections.entries()) {
      const norm = secName.toLowerCase();
      if (aliases.some((alias) => norm === alias.toLowerCase() || norm.includes(alias.toLowerCase()))) {
        return mapRowsByHeader(secLines);
      }
    }
    return [];
  };

  // 1. ## Vehicle
  const vehicleRows = findSectionRows(['Vehicle']);
  const vehiclePatch: Partial<Vehicle> = {};
  if (vehicleRows.length > 0) {
    const v = vehicleRows[0];
    const name = getField(v, ['Name', 'VehicleName']);
    const tankCap = toNum(getField(v, ['TankCapacity', 'Tank1Capacity', 'Capacity']));
    const makeModel = getField(v, ['Description', 'MakeModel', 'Model']);
    if (name) vehiclePatch.name = name;
    if (makeModel) vehiclePatch.makeModel = makeModel;
    if (tankCap > 0) vehiclePatch.tankCapacityLiters = round2(tankCap);
  }

  // 2. ## CostCategories
  const categoryRows = findSectionRows(['CostCategories', 'Categories']);
  const categoryMap = new Map<string, string>();
  for (const row of categoryRows) {
    const id = getField(row, ['CostTypeID', 'ID', 'CategoryID']);
    const name = getField(row, ['Name', 'Title']);
    if (id) categoryMap.set(id, name || id);
  }

  // 3. ## FavStations
  const stationRows = findSectionRows(['FavStations', 'Stations']);
  const stations: FuelioParsedStation[] = stationRows.map((row, idx) => ({
    stationId: getField(row, ['StationID', 'ID']) || `st-${idx + 1}`,
    name: getField(row, ['Name', 'StationName']) || 'Fuel Station',
    lat: toNum(getField(row, ['Latitude', 'Lat'])) || undefined,
    lng: toNum(getField(row, ['Longitude', 'Lng', 'Lon'])) || undefined,
  }));
  const stationNameById = new Map(stations.map((s) => [s.stationId, s.name]));

  // 4. ## Tires
  const tireRows = findSectionRows(['Tires', 'Tyres', 'Settings']);
  const tires: FuelioParsedTireInfo[] = tireRows.map((row) => ({
    name: getField(row, ['Name', 'Brand', 'TireBrand', 'Model']) || 'Standard Tire Set',
    frontPsi: toNum(getField(row, ['FrontPSI', 'FrontPressure'])) || undefined,
    rearPsi: toNum(getField(row, ['RearPSI', 'RearPressure'])) || undefined,
    notes: getField(row, ['Notes', 'Size', 'Description']) || undefined,
  }));

  let strippedPlaceholderDates = 0;
  let deduplicatedCosts = 0;
  let mergedZeroCostReminders = 0;

  // 5. ## Log (Fuel fill-ups)
  const logRows = findSectionRows(['Log', 'FuelLog']);
  const parsedFuelLogs: FuelLog[] = [];
  const anomalies: FuelioAnomaly[] = [];

  const chronologicalLogs = [...logRows].map((row, idx) => {
    const rawDate = getField(row, ['Data', 'Date']);
    const { date, wasStripped } = stripPlaceholderDate(rawDate);
    if (wasStripped) strippedPlaceholderDates++;
    return { row, idx, date };
  });
  chronologicalLogs.sort((a, b) => (a.date || '').localeCompare(b.date || ''));

  let prevFuelOdo = 0;
  for (const item of chronologicalLogs) {
    const { row, idx, date } = item;
    if (!date) continue;
    const odoKm = round2(toNum(getField(row, ['Odo (km)', 'Odo', 'Odometer'])));
    const liters = round2(toNum(getField(row, ['Fuel (litres)', 'Fuel', 'Volume', 'Liters'])));
    const totalCost = roundMoney(toNum(getField(row, ['Price', 'TotalPrice', 'Cost'])));
    const pricePerUnit =
      toNum(getField(row, ['VolumePrice', 'PricePerLiter'])) ||
      (liters > 0 ? roundMoney(totalCost / liters) : 0);
    const isFullTank = toBool(getField(row, ['Full', 'IsFull']));
    const missedPrevious = toBool(getField(row, ['Missed', 'MissedPrevious']));
    const stationId = getField(row, ['StationID']);
    const station =
      getField(row, ['City', 'Station', 'StationName']) ||
      stationNameById.get(stationId) ||
      'Station';
    const fuelGrade = getField(row, ['FuelType', 'FuelGrade']) || 'Gasohol 95';
    const notes = getField(row, ['Notes', 'Comment']);

    const logId = `fuelio-log-${options.vehicleId}-${date}-${odoKm}-${idx}`;

    if (prevFuelOdo > 0 && !missedPrevious) {
      const alerts = checkOdoSanity({
        lastOdoKm: prevFuelOdo,
        newOdoKm: odoKm,
        litersOrKwh: liters,
        powertrain: options.powertrain || 'gasoline',
      });
      if (alerts.length > 0) {
        anomalies.push({
          anomalyId: `anom-log-${idx}`,
          sourceSection: 'Log',
          rowIndex: idx + 1,
          date,
          title: `Fuel ${liters}L @ ${station}`,
          previousOdoKm: prevFuelOdo,
          reportedOdoKm: odoKm,
          liters,
          alerts,
          resolution: 'pending',
        });
      }
    }
    if (odoKm > prevFuelOdo) {
      prevFuelOdo = odoKm;
    }

    parsedFuelLogs.push({
      fuelLogId: logId,
      vehicleId: options.vehicleId,
      date,
      odoKm,
      liters,
      pricePerUnit: roundMoney(pricePerUnit),
      totalCost,
      isFullTank,
      ticksBefore: 2,
      ticksAfter: isFullTank ? 8 : 6,
      station,
      fuelGrade,
      missedPrevious,
      externalRefId: `car_hub:fuelio:${date}:${odoKm}:${idx}`,
      notes: notes || undefined,
    });
  }

  // 6 & 7. ## Costs and ## Reminders
  const costRows = findSectionRows(['Costs', 'Expenses']);
  const reminderRows = findSectionRows(['Reminders', 'Tasks']);
  const mergedReminders: MaintenanceSchedule[] = (options.existingSchedules || []).map((s) => ({
    ...s,
  }));

  const upsertReminder = (params: {
    title: string;
    category: MaintenanceCategory;
    intervalKm: number;
    intervalDays: number;
    lastDoneOdo: number;
    lastDoneDate: string;
    baselineCost: number;
    notes?: string;
  }) => {
    const existing = mergedReminders.find(
      (s) =>
        s.vehicleId === options.vehicleId &&
        s.title.toLowerCase() === params.title.toLowerCase()
    );
    if (existing) {
      if (params.lastDoneOdo > existing.lastDoneOdo) existing.lastDoneOdo = params.lastDoneOdo;
      if (params.lastDoneDate && (!existing.lastDoneDate || params.lastDoneDate > existing.lastDoneDate)) {
        existing.lastDoneDate = params.lastDoneDate;
      }
      if (params.intervalKm > 0 && existing.intervalKm === 0) existing.intervalKm = params.intervalKm;
      if (params.intervalDays > 0 && existing.intervalDays === 0) existing.intervalDays = params.intervalDays;
      if (params.baselineCost > 0 && existing.baselineCost === 0) existing.baselineCost = params.baselineCost;
      return;
    }
    mergedReminders.push({
      scheduleId: `fuelio-sched-${mergedReminders.length + 1}`,
      vehicleId: options.vehicleId,
      title: params.title,
      category: params.category,
      intervalKm: params.intervalKm,
      intervalDays: params.intervalDays,
      lastDoneOdo: params.lastDoneOdo,
      lastDoneDate: params.lastDoneDate,
      baselineCost: roundMoney(params.baselineCost),
      active: true,
      notes: params.notes,
    });
  };

  for (const r of reminderRows) {
    const title = getField(r, ['Title', 'Name', 'CostTitle']) || 'Scheduled Service';
    const rawDate = getField(r, ['LastDate', 'Date']);
    const { date, wasStripped } = stripPlaceholderDate(rawDate);
    if (wasStripped) strippedPlaceholderDates++;
    const intervalKm = toNum(getField(r, ['IntervalOdo', 'RepeatOdo', 'Distance']));
    const intervalDays = toNum(getField(r, ['IntervalDays', 'RepeatDays', 'Days']));
    const lastOdo = toNum(getField(r, ['LastOdo', 'Odo']));
    upsertReminder({
      title,
      category: inferCategoryFromTitle(title),
      intervalKm,
      intervalDays,
      lastDoneOdo: lastOdo,
      lastDoneDate: date,
      baselineCost: toNum(getField(r, ['EstimatedCost', 'Cost'])),
      notes: getField(r, ['Notes']),
    });
  }

  const seenCostKeys = new Set<string>();
  const parsedMaintenanceLogs: MaintenanceLog[] = [];
  let prevCostOdo = 0;

  costRows.forEach((row, idx) => {
    const title = getField(row, ['CostTitle', 'Title', 'Name']) || 'Maintenance Item';
    const rawDate = getField(row, ['Date', 'Data']);
    const { date, wasStripped } = stripPlaceholderDate(rawDate);
    if (wasStripped) strippedPlaceholderDates++;

    const rawRemindDate = getField(row, ['RemindDate']);
    const remindDateRes = stripPlaceholderDate(rawRemindDate);
    if (remindDateRes.wasStripped) strippedPlaceholderDates++;

    const odoKm = round2(toNum(getField(row, ['Odo', 'Odo (km)'])));
    const cost = roundMoney(toNum(getField(row, ['Cost', 'Price', 'Amount'])));
    const costTypeId = getField(row, ['CostTypeID', 'Category']);
    const catLabel = categoryMap.get(costTypeId) || title;
    const category = inferCategoryFromTitle(`${catLabel} ${title}`);
    const remindOdo = toNum(getField(row, ['RemindOdo']));
    const notes = getField(row, ['Notes']);

    // Merge cost=0 / odo=0 reminder rows into MaintenanceSchedules
    if (cost === 0 && odoKm === 0) {
      mergedZeroCostReminders++;
      upsertReminder({
        title,
        category,
        intervalKm: remindOdo > 0 ? remindOdo : 10000,
        intervalDays: 365,
        lastDoneOdo: 0,
        lastDoneDate: date || remindDateRes.date,
        baselineCost: 0,
        notes: notes || 'Merged from Fuelio cost=0/odo=0 reminder row',
      });
      return;
    }

    if (!date) return;

    const dedupeKey = `${date}|${odoKm}|${category}|${cost.toFixed(2)}|${title.toLowerCase()}`;
    if (seenCostKeys.has(dedupeKey)) {
      deduplicatedCosts++;
      return;
    }
    seenCostKeys.add(dedupeKey);

    if (prevCostOdo > 0 && odoKm > 0) {
      const alerts = checkOdoSanity({
        lastOdoKm: prevCostOdo,
        newOdoKm: odoKm,
      });
      if (alerts.length > 0) {
        anomalies.push({
          anomalyId: `anom-cost-${idx}`,
          sourceSection: 'Costs',
          rowIndex: idx + 1,
          date,
          title,
          previousOdoKm: prevCostOdo,
          reportedOdoKm: odoKm,
          alerts,
          resolution: 'pending',
        });
      }
    }
    if (odoKm > prevCostOdo) {
      prevCostOdo = odoKm;
    }

    // Update matching MaintenanceSchedules lastDoneOdo / lastDoneDate
    upsertReminder({
      title,
      category,
      intervalKm: remindOdo > odoKm ? round2(remindOdo - odoKm) : 0,
      intervalDays: 0,
      lastDoneOdo: odoKm,
      lastDoneDate: date,
      baselineCost: cost,
    });

    const maintenanceId = `fuelio-cost-${options.vehicleId}-${date}-${idx}`;
    parsedMaintenanceLogs.push({
      maintenanceId,
      vehicleId: options.vehicleId,
      date,
      odoKm,
      title,
      category,
      partsCost: cost,
      laborCost: 0,
      totalCost: cost,
      linkedPartsTxRefId: `car_hub:fuelio-cost:${date}:${odoKm}:${idx}`,
      workshop: getField(row, ['Workshop', 'Station']) || 'Service Center',
      notes: notes || undefined,
    });
  });

  // Split Archive vs Active Year
  const fuelLogsActive: FuelLog[] = [];
  const fuelLogsArchive: Record<number, FuelLog[]> = {};
  for (const log of parsedFuelLogs) {
    const yr = Number(log.date.slice(0, 4)) || options.activeYear;
    if (yr < options.activeYear) {
      fuelLogsArchive[yr] = fuelLogsArchive[yr] || [];
      fuelLogsArchive[yr].push(log);
    } else {
      fuelLogsActive.push(log);
    }
  }

  const maintenanceLogsActive: MaintenanceLog[] = [];
  const maintenanceLogsArchive: Record<number, MaintenanceLog[]> = {};
  for (const log of parsedMaintenanceLogs) {
    const yr = Number(log.date.slice(0, 4)) || options.activeYear;
    if (yr < options.activeYear) {
      maintenanceLogsArchive[yr] = maintenanceLogsArchive[yr] || [];
      maintenanceLogsArchive[yr].push(log);
    } else {
      maintenanceLogsActive.push(log);
    }
  }

  const archiveRecordCount =
    Object.values(fuelLogsArchive).reduce((s, a) => s + a.length, 0) +
    Object.values(maintenanceLogsArchive).reduce((s, a) => s + a.length, 0);

  return {
    sectionsParsed,
    vehiclePatch,
    activeYear: options.activeYear,
    fuelLogsActive,
    fuelLogsArchive,
    maintenanceLogsActive,
    maintenanceLogsArchive,
    mergedReminders,
    stations,
    tires,
    anomalies,
    stats: {
      rawLogRows: logRows.length,
      rawCostRows: costRows.length,
      deduplicatedCosts,
      mergedZeroCostReminders,
      strippedPlaceholderDates,
      archiveRecordCount,
      activeRecordCount: fuelLogsActive.length + maintenanceLogsActive.length,
    },
  };
}

/**
 * Applies user anomaly resolutions ('accept' | 'skip' | 'edit_odo') to a parsed preview.
 */
export function applyFuelioAnomalyResolutions(preview: FuelioImportPreview): FuelioImportPreview {
  const skipDatesAndTitles = new Map<string, FuelioAnomaly>();
  for (const anom of preview.anomalies) {
    if (anom.resolution === 'skip' || anom.resolution === 'edit_odo') {
      skipDatesAndTitles.set(`${anom.sourceSection}|${anom.date}|${anom.reportedOdoKm}`, anom);
    }
  }

  const processFuelList = (list: FuelLog[]) =>
    list
      .filter((log) => {
        const match = skipDatesAndTitles.get(`Log|${log.date}|${log.odoKm}`);
        return match?.resolution !== 'skip';
      })
      .map((log) => {
        const match = skipDatesAndTitles.get(`Log|${log.date}|${log.odoKm}`);
        if (match?.resolution === 'edit_odo' && match.editedOdoKm && match.editedOdoKm > 0) {
          return { ...log, odoKm: round2(match.editedOdoKm) };
        }
        return log;
      });

  const processMaintList = (list: MaintenanceLog[]) =>
    list
      .filter((log) => {
        const match = skipDatesAndTitles.get(`Costs|${log.date}|${log.odoKm}`);
        return match?.resolution !== 'skip';
      })
      .map((log) => {
        const match = skipDatesAndTitles.get(`Costs|${log.date}|${log.odoKm}`);
        if (match?.resolution === 'edit_odo' && match.editedOdoKm && match.editedOdoKm > 0) {
          return { ...log, odoKm: round2(match.editedOdoKm) };
        }
        return log;
      });

  const fuelLogsActive = processFuelList(preview.fuelLogsActive);
  const fuelLogsArchive: Record<number, FuelLog[]> = {};
  for (const [yr, list] of Object.entries(preview.fuelLogsArchive)) {
    fuelLogsArchive[Number(yr)] = processFuelList(list);
  }

  const maintenanceLogsActive = processMaintList(preview.maintenanceLogsActive);
  const maintenanceLogsArchive: Record<number, MaintenanceLog[]> = {};
  for (const [yr, list] of Object.entries(preview.maintenanceLogsArchive)) {
    maintenanceLogsArchive[Number(yr)] = processMaintList(list);
  }

  return {
    ...preview,
    fuelLogsActive,
    fuelLogsArchive,
    maintenanceLogsActive,
    maintenanceLogsArchive,
  };
}
