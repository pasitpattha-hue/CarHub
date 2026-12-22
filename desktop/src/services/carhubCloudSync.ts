import { buildCarHubExportTabs } from '../engines/excelExport';
import { sanitizeInitialOdoYearData } from '../engines/odoReconciliation';
import type {
  CarHubYearData,
  DtcLog,
  EmergencyDoc,
  FuelLog,
  Geofence,
  MaintenanceCategory,
  MaintenanceLog,
  MaintenanceSchedule,
  ObdTelemetry,
  ParkingLog,
  PowertrainType,
  TollOtherLog,
  TripLog,
  Vehicle,
} from '../types/carhub';
import { CARHUB_SHEET_TABS, DEFAULT_GAS_URL, DEFAULT_SPREADSHEET_ID } from '../utils/constants';
import { extractSpreadsheetId, roundMoney } from '../utils/formatters';
import { CARHUB_GOOGLE_CLIENT_ID_KEY, clearStoredGoogleAuth } from './googleDriveAuth';
import { getCarHubGeminiApiKey, setCarHubGeminiApiKey } from './carhubGeminiService';
import {
  type CarHubDriveAppConfig,
  createCarHubWorkbookInDrive,
  findCarHubWorkbookInDrive,
  GoogleAuthExpiredError,
  pullTwelveTabsViaSheetsApi,
  pushTwelveTabsViaSheetsApi,
  readDriveAppConfig,
  saveDriveAppConfig,
} from './googleSheetsDirectSync';

export function mergeDriveAppConfig(
  incoming: CarHubDriveAppConfig,
  existing?: CarHubDriveAppConfig | null,
): CarHubDriveAppConfig {
  return {
    ...incoming,
    spreadsheetId: incoming.spreadsheetId || existing?.spreadsheetId || '',
    gasUrl: incoming.gasUrl || existing?.gasUrl || '',
    ...(incoming.googleClientId || existing?.googleClientId
      ? { googleClientId: incoming.googleClientId || existing?.googleClientId }
      : {}),
    ...(incoming.geminiApiKey || existing?.geminiApiKey
      ? { geminiApiKey: incoming.geminiApiKey || existing?.geminiApiKey }
      : {}),
    ...(incoming.githubReadToken || existing?.githubReadToken
      ? { githubReadToken: incoming.githubReadToken || existing?.githubReadToken }
      : {}),
  };
}

export const CARHUB_APPS_SCRIPT_TEMPLATE = `// === CarHub Unified 12-Tab Sync Hub (Mobile Android + Desktop PC + Money Expense Bridge) ===
// วิธีติดตั้ง (ครั้งเดียว ใช้ได้ทั้งมือถือและคอม):
// 1. เปิด https://script.google.com (หรือใน Google Sheet กด Extensions > Apps Script)
// 2. วางโค้ดนี้ทั้งหมด แล้วกด Deploy > New deployment > เลือกประเภท "Web app"
// 3. ตั้งค่า Execute as: "Me" และ Who has access: "Anyone"
// 4. คัดลอก Web App URL (https://script.google.com/macros/s/.../exec) มาวางใน CarHub (มือถือ & คอม)
// 5. เมื่อซิงค์ครั้งแรก ระบบจะแสดง Spreadsheet ID เพื่อนำไปวางเชื่อมในแอป Money Expense (Hub Center) ได้ทันที

var CARHUB_FOLDER_NAME = 'CarHub';
var TABS = [
  'VEHICLES',
  'FUEL_LOGS',
  'TRIP_LOGS',
  'OBD_TELEMETRY',
  'DTC_LOGS',
  'MAINTENANCE_SCHEDULES',
  'MAINTENANCE_LOGS',
  'PARKING_LOGS',
  'TOLLS_OTHER',
  'EMERGENCY_DOCS',
  'GEOFENCES',
  'ANALYTICS_HUB_OUTBOX'
];

function jsonResponse(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}

function getOrCreateFolder(name) {
  var folders = DriveApp.getFoldersByName(name);
  if (folders.hasNext()) return folders.next();
  return DriveApp.createFolder(name);
}

function resolveSpreadsheet(year, explicitSheetId) {
  if (explicitSheetId && explicitSheetId.length >= 15 && explicitSheetId.indexOf('YOUR_') !== 0) {
    try {
      return SpreadsheetApp.openById(explicitSheetId);
    } catch (e) {}
  }
  try {
    var active = SpreadsheetApp.getActiveSpreadsheet();
    if (active) return active;
  } catch (e2) {}

  var targetYear = year || new Date().getFullYear();
  var wbName = targetYear + '_CarHub';
  var folder = getOrCreateFolder(CARHUB_FOLDER_NAME);
  var files = folder.getFilesByName(wbName);
  if (files.hasNext()) {
    return SpreadsheetApp.openById(files.next().getId());
  }
  var ss = SpreadsheetApp.create(wbName);
  var file = DriveApp.getFileById(ss.getId());
  folder.addFile(file);
  try { DriveApp.getRootFolder().removeFile(file); } catch (e3) {}
  return ss;
}

function getOrCreateSheet(ss, name) {
  var sheet = ss.getSheetByName(name);
  if (!sheet) sheet = ss.insertSheet(name);
  return sheet;
}

function doGet(e) {
  try {
    var year = (e && e.parameter && e.parameter.year) ? Number(e.parameter.year) : new Date().getFullYear();
    var sheetId = (e && e.parameter && e.parameter.spreadsheetId) ? String(e.parameter.spreadsheetId) : '';
    var ss = resolveSpreadsheet(year, sheetId);
    var tz = ss.getSpreadsheetTimeZone() || 'Asia/Bangkok';
    var sheets = {};

    TABS.forEach(function (name) {
      var sheet = ss.getSheetByName(name);
      if (!sheet) {
        sheets[name] = [];
        return;
      }
      var lastRow = sheet.getLastRow();
      var lastCol = sheet.getLastColumn();
      if (lastRow === 0 || lastCol === 0) {
        sheets[name] = [];
        return;
      }
      sheets[name] = sheet.getRange(1, 1, lastRow, lastCol).getValues().map(function (row) {
        return row.map(function (cell) {
          if (cell instanceof Date) {
            var hms = Utilities.formatDate(cell, tz, 'HH:mm:ss');
            return hms === '00:00:00'
              ? Utilities.formatDate(cell, tz, 'yyyy-MM-dd')
              : cell.toISOString();
          }
          return cell === null || cell === undefined ? '' : String(cell);
        });
      });
    });

    return jsonResponse({
      ok: true,
      spreadsheetId: ss.getId(),
      spreadsheetUrl: ss.getUrl(),
      workbookName: ss.getName(),
      sheets: sheets,
      updatedAt: new Date().toISOString()
    });
  } catch (err) {
    return jsonResponse({ ok: false, error: String(err) });
  }
}

function doPost(e) {
  try {
    var payload = JSON.parse((e && e.postData && e.postData.contents) ? e.postData.contents : '{}');
    var year = payload.year || new Date().getFullYear();
    var ss = resolveSpreadsheet(year, payload.spreadsheetId || '');
    var sheets = payload.sheets || {};

    TABS.forEach(function (name) {
      var rows = sheets[name];
      if (!Array.isArray(rows)) return;
      var sheet = getOrCreateSheet(ss, name);
      var prevLastRow = sheet.getLastRow();
      var prevLastCol = sheet.getLastColumn();
      if (rows.length > 0 && Array.isArray(rows[0]) && rows[0].length > 0) {
        var colCount = rows[0].length;
        var normalized = rows.map(function (r) {
          var copy = r.slice(0, colCount);
          while (copy.length < colCount) copy.push('');
          return copy;
        });
        // Write-first: overwrite from A1 BEFORE clearing trailing rows so concurrent pulls never see a blank tab.
        sheet.getRange(1, 1, normalized.length, colCount).setValues(normalized);
        if (prevLastRow > normalized.length) {
          sheet.getRange(normalized.length + 1, 1, prevLastRow - normalized.length, Math.max(prevLastCol, colCount)).clearContent();
        }
      } else if (prevLastRow > 0 && prevLastCol > 0) {
        sheet.getRange(1, 1, prevLastRow, prevLastCol).clearContent();
      }
    });

    return jsonResponse({
      ok: true,
      spreadsheetId: ss.getId(),
      spreadsheetUrl: ss.getUrl(),
      workbookName: ss.getName(),
      updatedAt: new Date().toISOString()
    });
  } catch (err) {
    return jsonResponse({ ok: false, error: String(err) });
  }
}`;

export function isValidGasUrl(url: string): boolean {
  const t = url.trim();
  return Boolean(t) && t !== DEFAULT_GAS_URL && t.startsWith('https://script.google.com/') && !t.includes('YOUR_');
}

export function isValidSpreadsheetId(id: string): boolean {
  const clean = extractSpreadsheetId(id);
  return Boolean(clean) && clean !== DEFAULT_SPREADSHEET_ID && !clean.startsWith('YOUR_');
}

export function buildTwelveTabPayload(
  yearData: CarHubYearData,
  deletedIds?: Iterable<string>
): Record<string, string[][]> {
  // Future maintenance alerts stay as local Shadow Forecasts inside CarHub and must not
  // push UPCOMING_OBLIGATIONS rows into Money Expense's Upcoming Budgets via Cloud Sync.
  const exportTabs = buildCarHubExportTabs(yearData, new Date().toISOString().slice(0, 10), {
    includeUpcomingObligations: false,
    deletedIds,
  });
  const sheets: Record<string, string[][]> = {};
  for (const tab of exportTabs) {
    const headerRow = tab.headers.map((h) => String(h));
    const bodyRows = tab.rows.map((r) =>
      r.map((cell) => (cell === null || cell === undefined ? '' : String(cell)))
    );
    sheets[tab.name] = [headerRow, ...bodyRows];
  }
  return sheets;
}

export function parseCsvToRows(csv: string): string[][] {
  const rows: string[][] = [];
  let currentRow: string[] = [];
  let currentField = '';
  let inQuotes = false;
  let i = 0;

  while (i < csv.length) {
    const c = csv[i];
    if (inQuotes) {
      if (c === '"') {
        if (i + 1 < csv.length && csv[i + 1] === '"') {
          currentField += '"';
          i += 1;
        } else {
          inQuotes = false;
        }
      } else {
        currentField += c;
      }
    } else if (c === '"') {
      inQuotes = true;
    } else if (c === ',') {
      currentRow.push(currentField.trim());
      currentField = '';
    } else if (c === '\n' || c === '\r') {
      if (c === '\r' && i + 1 < csv.length && csv[i + 1] === '\n') i += 1;
      currentRow.push(currentField.trim());
      currentField = '';
      if (currentRow.some((cell) => cell.length > 0)) {
        rows.push(currentRow);
      }
      currentRow = [];
    } else {
      currentField += c;
    }
    i += 1;
  }

  if (currentField.length > 0 || currentRow.length > 0) {
    currentRow.push(currentField.trim());
    if (currentRow.some((cell) => cell.length > 0)) {
      rows.push(currentRow);
    }
  }
  return rows;
}

function rowsToMaps(rows?: string[][]): Array<Record<string, string>> {
  if (!rows || rows.length < 2) return [];
  const headers = rows[0].map((h) => h.trim().toLowerCase());
  const out: Array<Record<string, string>> = [];
  for (const row of rows.slice(1)) {
    if (row.every((c) => !c || !c.trim())) continue;
    const rec: Record<string, string> = {};
    headers.forEach((h, idx) => {
      if (h) rec[h] = (row[idx] ?? '').trim();
    });
    out.push(rec);
  }
  return out;
}

function toBool(raw: string | undefined, fallback = false): boolean {
  if (!raw) return fallback;
  const v = raw.trim().toLowerCase();
  if (v === 'true' || v === '1' || v === 'yes') return true;
  if (v === 'false' || v === '0' || v === 'no') return false;
  return fallback;
}

function toNum(raw: string | undefined, fallback = 0): number {
  if (!raw) return fallback;
  const n = Number(raw.replace(/,/g, ''));
  return Number.isFinite(n) ? n : fallback;
}

export function parseIsoEpochMs(raw?: string): number {
  const s = (raw ?? '').trim();
  if (!s) return 0;
  const ms = Date.parse(s);
  return Number.isFinite(ms) ? ms : 0;
}

function haversineDistanceMeters(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const r = 6371000;
  const p1 = (lat1 * Math.PI) / 180;
  const p2 = (lat2 * Math.PI) / 180;
  const dp = ((lat2 - lat1) * Math.PI) / 180;
  const dl = ((lng2 - lng1) * Math.PI) / 180;
  const a = Math.sin(dp / 2) ** 2 + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) ** 2;
  return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

const TRIP_TRIGGER_PRIORITY: Record<TripLog['triggerSource'], number> = {
  head_unit: 5,
  obd: 4,
  android_auto: 3,
  bt_stereo: 2,
  manual: 1,
  unlogged_gap: 0,
};

function isTripManuallyEdited(t: TripLog): boolean {
  const upd = parseIsoEpochMs(t.updatedAt);
  const end = parseIsoEpochMs(t.endTime);
  return upd > 0 && end > 0 && upd > end + 120_000;
}

function choosePreferredTrip(a: TripLog, b: TripLog): TripLog {
  if (a.isReconciled !== b.isReconciled) return a.isReconciled ? a : b;
  const aEdited = isTripManuallyEdited(a);
  const bEdited = isTripManuallyEdited(b);
  if (aEdited !== bEdited) return aEdited ? a : b;
  if (aEdited && bEdited) {
    const aUpd = parseIsoEpochMs(a.updatedAt);
    const bUpd = parseIsoEpochMs(b.updatedAt);
    if (aUpd !== bUpd) return aUpd > bUpd ? a : b;
  }
  const aPri = TRIP_TRIGGER_PRIORITY[a.triggerSource] ?? 1;
  const bPri = TRIP_TRIGGER_PRIORITY[b.triggerSource] ?? 1;
  if (aPri !== bPri) return aPri > bPri ? a : b;
  if (Math.abs(a.rawGpsKm - b.rawGpsKm) > 0.05) return a.rawGpsKm > b.rawGpsKm ? a : b;
  return parseIsoEpochMs(a.updatedAt) >= parseIsoEpochMs(b.updatedAt) ? a : b;
}

export function deduplicateOverlappingTrips(trips: TripLog[]): {
  kept: TripLog[];
  droppedIds: string[];
} {
  const unlogged = trips.filter((t) => t.triggerSource === 'unlogged_gap');
  const normal = trips.filter((t) => t.triggerSource !== 'unlogged_gap');
  const kept: TripLog[] = [];
  const droppedIds: string[] = [];

  const byVehicle = new Map<string, TripLog[]>();
  for (const t of normal) {
    const list = byVehicle.get(t.vehicleId) ?? [];
    list.push(t);
    byVehicle.set(t.vehicleId, list);
  }

  for (const vehicleTrips of byVehicle.values()) {
    const sorted = [...vehicleTrips].sort(
      (a, b) => parseIsoEpochMs(a.startTime) - parseIsoEpochMs(b.startTime)
    );
    const vehicleKept: TripLog[] = [];
    for (const cand of sorted) {
      const cStart = parseIsoEpochMs(cand.startTime);
      const cEnd = parseIsoEpochMs(cand.endTime);
      let merged = false;
      if (cStart > 0 && cEnd >= cStart) {
        for (let i = 0; i < vehicleKept.length; i += 1) {
          const ex = vehicleKept[i];
          const eStart = parseIsoEpochMs(ex.startTime);
          const eEnd = parseIsoEpochMs(ex.endTime);
          if (eStart <= 0 || eEnd < eStart) continue;
          const overlapMs = Math.max(0, Math.min(cEnd, eEnd) - Math.max(cStart, eStart));
          const minDur = Math.max(1, Math.min(cEnd - cStart, eEnd - eStart));
          const isOverlap =
            overlapMs >= minDur * 0.6 ||
            (Math.abs(cStart - eStart) <= 180_000 && Math.abs(cEnd - eEnd) <= 180_000);
          if (isOverlap) {
            const winner = choosePreferredTrip(ex, cand);
            const loser = winner.tripId === ex.tripId ? cand : ex;
            vehicleKept[i] = winner;
            droppedIds.push(loser.tripId);
            merged = true;
            break;
          }
        }
      }
      if (!merged) vehicleKept.push(cand);
    }
    kept.push(...vehicleKept);
  }

  return { kept: [...kept, ...unlogged], droppedIds: [...new Set(droppedIds)] };
}

export function consolidateParkingLogs(logs: ParkingLog[]): {
  kept: ParkingLog[];
  droppedIds: string[];
} {
  const kept: ParkingLog[] = [];
  const droppedIds: string[] = [];
  const byVehicle = new Map<string, ParkingLog[]>();
  for (const p of logs) {
    const list = byVehicle.get(p.vehicleId) ?? [];
    list.push(p);
    byVehicle.set(p.vehicleId, list);
  }

  for (const vLogs of byVehicle.values()) {
    const sorted = [...vLogs].sort(
      (a, b) =>
        Math.max(parseIsoEpochMs(b.parkedAt), parseIsoEpochMs(b.updatedAt)) -
        Math.max(parseIsoEpochMs(a.parkedAt), parseIsoEpochMs(a.updatedAt))
    );
    const merged: ParkingLog[] = [];
    for (const cand of sorted) {
      const cTime = parseIsoEpochMs(cand.parkedAt) || parseIsoEpochMs(cand.updatedAt);
      let hitIdx = -1;
      for (let i = 0; i < merged.length; i += 1) {
        const ex = merged[i];
        const eTime = parseIsoEpochMs(ex.parkedAt) || parseIsoEpochMs(ex.updatedAt);
        const timeClose = cTime > 0 && eTime > 0 && Math.abs(cTime - eTime) <= 180_000;
        const distClose = haversineDistanceMeters(ex.lat, ex.lng, cand.lat, cand.lng) <= 80;
        if (timeClose && distClose) {
          hitIdx = i;
          break;
        }
      }
      if (hitIdx >= 0) {
        const ex = merged[hitIdx];
        const newer = parseIsoEpochMs(cand.updatedAt) > parseIsoEpochMs(ex.updatedAt) ? cand : ex;
        const older = newer.parkingId === ex.parkingId ? cand : ex;
        const pillar =
          [newer.floorZonePillar, older.floorZonePillar].find(
            (x) => Boolean(x) && x !== 'จุดจอด GPS'
          ) ||
          newer.floorZonePillar ||
          older.floorZonePillar;
        merged[hitIdx] = {
          ...newer,
          floorZonePillar: pillar,
          localPhotoPath: newer.localPhotoPath || older.localPhotoPath,
          driveUrl: newer.driveUrl || older.driveUrl,
          timerMinutes:
            (newer.timerMinutes ?? 0) > 0 ? newer.timerMinutes : older.timerMinutes,
          isActive: newer.isActive || older.isActive,
        };
        droppedIds.push(older.parkingId);
      } else {
        merged.push(cand);
      }
    }
    const firstActiveIdx = merged.findIndex((p) => p.isActive);
    kept.push(
      ...merged.map((p, idx) =>
        firstActiveIdx >= 0 && idx !== firstActiveIdx && p.isActive
          ? { ...p, isActive: false }
          : p
      )
    );
  }

  return { kept, droppedIds: [...new Set(droppedIds)] };
}

function mergeById<T>(local: T[], remote: T[], getId: (item: T) => string, mergeItem?: (loc: T, rem: T) => T): T[] {
  const map = new Map<string, T>();
  for (const item of local) {
    map.set(getId(item), item);
  }
  for (const rem of remote) {
    const id = getId(rem);
    const existing = map.get(id);
    map.set(id, existing && mergeItem ? mergeItem(existing, rem) : rem);
  }
  return Array.from(map.values());
}

function mapMaintenanceCategory(raw: string): MaintenanceCategory | null {
  const v = (raw || '').toLowerCase().trim();
  if (!v) return null;
  if (v === 'pm_scheduled' || v === 'pm' || v === 'fluid' || v.includes('oil') || v.includes('coolant')) {
    return 'pm_scheduled';
  }
  if (v === 'care_cleaning' || v === 'care' || v === 'tire_psi' || v === 'tire_pressure' || v === 'car_wash' || v.includes('wash') || v.includes('clean')) {
    return 'care_cleaning';
  }
  if (
    v === 'tax_insurance' ||
    v === 'renewal' ||
    ['insurance', 'prb', 'road_tax', 'annual_tax', 'tro_inspection', 'drivers_license', 'car_loan'].includes(v) ||
    v.includes('renew') ||
    v.includes('tax') ||
    v.includes('insurance') ||
    v.includes('ตรอ') ||
    v.includes('พ.ร.บ')
  ) {
    return 'tax_insurance';
  }
  if (v === 'parts_repair' || v === 'consumable' || v === 'parts' || v === 'repair') {
    return 'parts_repair';
  }
  return null;
}

function inferMaintenanceCategoryFromText(text: string): MaintenanceCategory {
  const t = (text || '').toLowerCase();
  if (/oil|fluid|coolant|brake fluid|transmission|น้ำมัน|ของเหลว|หล่อลื่น/.test(t)) return 'pm_scheduled';
  if (/wash|clean|tire|tyre|psi|ล้าง|ทำความสะอาด|ลมยาง/.test(t)) return 'care_cleaning';
  if (/insurance|renew|tax|license|registration|inspection|prb|ตรอ|พ\.ร\.บ|ประกัน|ภาษี|ทะเบียน/.test(t)) {
    return 'tax_insurance';
  }
  return 'parts_repair';
}

function inferMaintenanceLogCategory(
  rawCategory: string,
  schedule: MaintenanceSchedule | undefined,
  title: string
): MaintenanceCategory {
  const mapped = mapMaintenanceCategory(rawCategory);
  if (mapped) return mapped;
  if (schedule?.category) return schedule.category;
  return inferMaintenanceCategoryFromText(title || rawCategory);
}

const DELETED_SYNC_IDS_KEY = 'carhub_deleted_sync_ids_v1';
const LAST_SYNCED_IDS_KEY = 'carhub_last_synced_ids_v1';

const LEGACY_AUTO_PRESET_KEYS = new Set([
  'tire_pressure',
  'car_wash',
  'insurance',
  'prb',
  'annual_tax',
  'tro_inspection',
  'drivers_license',
  'car_loan',
  'tires_rotation',
  'tires_replace',
  'brake_pads',
  'battery_12v',
  'wipers',
  'cabin_filter',
  'engine_oil',
  'oil_filter',
  'fuel_filter',
  'transmission_fluid',
  'brake_fluid',
  'coolant',
  'diff_fluid',
  'air_filter',
  'spark_plugs',
  'drive_belt',
]);

export function isLegacyAutoPresetScheduleId(id: string): boolean {
  if (!id) return false;
  if (id.startsWith('preset-')) return true;
  for (const key of LEGACY_AUTO_PRESET_KEYS) {
    if (id.endsWith(`_${key}`)) return true;
  }
  return false;
}

export function getDeletedSyncIds(): Set<string> {
  if (typeof localStorage === 'undefined') return new Set();
  try {
    const raw = localStorage.getItem(DELETED_SYNC_IDS_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : [];
    return new Set(Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string') : []);
  } catch {
    return new Set();
  }
}

export function addDeletedSyncIds(ids: string[]): void {
  if (typeof localStorage === 'undefined' || ids.length === 0) return;
  try {
    const next = new Set(getDeletedSyncIds());
    for (const id of ids) {
      if (id) next.add(id);
    }
    localStorage.setItem(DELETED_SYNC_IDS_KEY, JSON.stringify([...next].slice(-500)));
  } catch {
    // ignore storage failures
  }
}

export function getLastSyncedIds(): Set<string> {
  if (typeof localStorage === 'undefined') return new Set();
  try {
    const raw = localStorage.getItem(LAST_SYNCED_IDS_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : [];
    return new Set(Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string') : []);
  } catch {
    return new Set();
  }
}

export function setLastSyncedIds(ids: Iterable<string>): void {
  if (typeof localStorage === 'undefined') return;
  try {
    localStorage.setItem(LAST_SYNCED_IDS_KEY, JSON.stringify([...new Set(ids)]));
  } catch {
    // ignore storage failures
  }
}

export function mergeRemoteSheetsIntoYearData(
  current: CarHubYearData,
  sheets: Record<string, string[][]>,
  syncMeta?: { deletedIds?: Set<string>; lastSyncedIds?: Set<string> }
): CarHubYearData {
  const deletedIds = syncMeta?.deletedIds ?? new Set<string>();
  const remoteTombstoneIds = new Set<string>();
  for (const m of rowsToMaps(sheets.ANALYTICS_HUB_OUTBOX)) {
    const kind = (m.recordkind || '').toUpperCase();
    if (kind !== 'TOMBSTONE') continue;
    const rawLinked = (m.linkedentityid || '').trim();
    const rawRef = (m.reforobligationid || '').trim();
    const entityId = rawLinked || (rawRef.startsWith('tombstone_') ? rawRef.slice('tombstone_'.length) : '');
    if (entityId) remoteTombstoneIds.add(entityId);
  }
  if (remoteTombstoneIds.size > 0 && !syncMeta?.deletedIds) {
    addDeletedSyncIds([...remoteTombstoneIds]);
  }
  const effectiveDeletedIds = new Set<string>([...deletedIds, ...remoteTombstoneIds]);
  const remoteVehicles: Vehicle[] = rowsToMaps(sheets.VEHICLES)
    .map((m): Vehicle | null => {
      const vehicleId = m.vehicleid || m.id;
      if (!vehicleId) return null;
      const ptRaw = (m.powertrain || m.fuelmode || 'gasoline').toLowerCase();
      const powertrain: PowertrainType =
        ptRaw === 'diesel' || ptRaw === 'hybrid' || ptRaw === 'ev' || ptRaw === 'motorcycle'
          ? ptRaw
          : 'gasoline';
      const protoRaw = (m.obdprotocol || 'mock').toLowerCase();
      const obdProtocol: Vehicle['obdProtocol'] =
        protoRaw.includes('spp')
          ? 'bt_spp'
          : protoRaw.includes('ble')
            ? 'ble_gatt'
            : protoRaw.includes('wifi')
              ? 'wifi_tcp'
              : 'mock';
      const parsedInitialOdo = m.initialodokm ? roundMoney(toNum(m.initialodokm, 0)) : 0;
      return {
        vehicleId,
        name: m.name || 'รถยนต์',
        makeModel: m.makemodel || '',
        year: toNum(m.year, current.year),
        plateNumber: m.platenumber || '',
        powertrain,
        tankCapacityLiters: toNum(m.tankcapacityliters, 45),
        ...(m.batterycapacitykwh ? { batteryCapacityKwh: toNum(m.batterycapacitykwh, 60) } : {}),
        gaugeTotalTicks: Math.max(4, Math.round(toNum(m.gaugetotalticks, 10))),
        gaugeAllowHalfTicks: toBool(m.gaugeallowhalfticks, true),
        ...(parsedInitialOdo > 0 ? { initialOdoKm: parsedInitialOdo } : {}),
        currentOdoKm: roundMoney(toNum(m.currentodokm || m.lastconfirmedodokm, 0)),
        calibrationFactor: toNum(m.calibrationfactor || m.odoscaleratio, 1) || 1,
        frontPsiTarget: toNum(m.frontpsitarget, 33),
        rearPsiTarget: toNum(m.rearpsitarget, 32),
        btDeviceName: m.btdevicename || '',
        obdDeviceAddress: m.obddeviceaddress || '',
        obdProtocol,
        ...(m.suggestedwalletid ? { suggestedWalletId: m.suggestedwalletid } : {}),
        ...(m.updatedat ? { updatedAt: m.updatedat } : {}),
      };
    })
    .filter((v): v is Vehicle => v !== null);

  const remoteFuelLogs: FuelLog[] = rowsToMaps(sheets.FUEL_LOGS)
    .map((m): FuelLog | null => {
      const fuelLogId = m.fuellogid || m.id;
      if (!fuelLogId) return null;
      return {
        fuelLogId,
        vehicleId: m.vehicleid || '',
        date: (m.date || '').slice(0, 10),
        odoKm: roundMoney(toNum(m.odokm || m.odometerkm, 0)),
        liters: roundMoney(toNum(m.liters, 0)),
        ...(m.energykwh ? { energyKwh: roundMoney(toNum(m.energykwh, 0)) } : {}),
        pricePerUnit: roundMoney(toNum(m.priceperunit, 0)),
        totalCost: roundMoney(toNum(m.totalcost, 0)),
        isFullTank: toBool(m.isfulltank, true),
        ticksBefore: toNum(m.ticksbefore, 2),
        ticksAfter: toNum(m.ticksafter, 10),
        station: m.station || m.stationname || '',
        fuelGrade: m.fuelgrade || 'Gasohol 95',
        missedPrevious: toBool(m.missedprevious, false),
        ...(m.externalrefid ? { externalRefId: m.externalrefid } : {}),
        ...(m.notes ? { notes: m.notes } : {}),
      };
    })
    .filter((f): f is FuelLog => f !== null);

  const remoteTrips: TripLog[] = rowsToMaps(sheets.TRIP_LOGS)
    .map((m): TripLog | null => {
      const tripId = m.tripid || m.id;
      if (!tripId || effectiveDeletedIds.has(tripId)) return null;
      const start = m.startedat || m.starttime || '';
      const trigRaw = (m.triggersource || 'manual').toLowerCase();
      const triggerSource: TripLog['triggerSource'] =
        trigRaw === 'bt_stereo'
          ? 'bt_stereo'
          : trigRaw === 'android_auto'
            ? 'android_auto'
            : trigRaw === 'head_unit'
              ? 'head_unit'
              : trigRaw === 'obd' || trigRaw === 'obd_auto'
                ? 'obd'
                : trigRaw.includes('unlogged')
                  ? 'unlogged_gap'
                  : 'manual';
      return {
        tripId,
        vehicleId: m.vehicleid || '',
        date: start.slice(0, 10) || `${current.year}-01-01`,
        startTime: start,
        endTime: m.endedat || m.endtime || start,
        originLabel: m.originlabel || '',
        destinationLabel: m.destinationlabel || '',
        rawGpsKm: roundMoney(toNum(m.rawgpskm, 0)),
        ...(m.obddistancekm ? { obdDistanceKm: roundMoney(toNum(m.obddistancekm, 0)) } : {}),
        adjustedOdoKm: roundMoney(toNum(m.adjustedodokm, 0)),
        scaleFactor: toNum(m.scalefactor, 1) || 1,
        checkpointStartOdo: roundMoney(toNum(m.checkpointstartodo || m.checkpointstart, 0)),
        ...(m.checkpointendodo ? { checkpointEndOdo: roundMoney(toNum(m.checkpointendodo, 0)) } : {}),
        triggerSource,
        isReconciled: toBool(m.reconciled || m.isreconciled, false),
        ...(m.updatedat ? { updatedAt: m.updatedat } : {}),
      };
    })
    .filter((t): t is TripLog => t !== null);

  const fallbackVehicleId =
    remoteVehicles.find((v) => v.vehicleId && !['veh-demo-sedan', 'veh-demo-ev'].includes(v.vehicleId))?.vehicleId ||
    remoteVehicles[0]?.vehicleId ||
    current.vehicles[0]?.vehicleId ||
    '';

  const remoteSchedules: MaintenanceSchedule[] = rowsToMaps(sheets.MAINTENANCE_SCHEDULES)
    .map((m): MaintenanceSchedule | null => {
      const scheduleId = m.scheduleid || m.id;
      if (!scheduleId || effectiveDeletedIds.has(scheduleId)) return null;
      const category: MaintenanceCategory =
        mapMaintenanceCategory(m.category || '') || inferMaintenanceCategoryFromText(m.title || '');
      const months = toNum(m.intervalmonths, 0);
      return {
        scheduleId,
        vehicleId: m.vehicleid || fallbackVehicleId,
        title: m.title || scheduleId,
        category,
        intervalKm: toNum(m.intervalkm, 0),
        intervalDays: months > 0 ? months * 30 : toNum(m.intervaldays, 0),
        lastDoneOdo: roundMoney(toNum(m.lastdoneodo, 0)),
        lastDoneDate: m.lastdonedate || `${current.year}-01-01`,
        baselineCost: roundMoney(toNum(m.estimatedcost || m.baselinecost, 0)),
        active: toBool(m.isactive || m.active, true),
        ...(m.frontpsirecorded ? { frontPsiRecorded: toNum(m.frontpsirecorded, 33) } : {}),
        ...(m.rearpsirecorded ? { rearPsiRecorded: toNum(m.rearpsirecorded, 32) } : {}),
        ...(m.notes ? { notes: m.notes } : {}),
        ...(m.updatedat ? { updatedAt: m.updatedat } : {}),
      };
    })
    .filter((s): s is MaintenanceSchedule => s !== null);

  const remoteMaintLogs: MaintenanceLog[] = rowsToMaps(sheets.MAINTENANCE_LOGS)
    .map((m): MaintenanceLog | null => {
      const maintenanceId = m.maintlogid || m.maintenanceid || m.id;
      if (!maintenanceId || effectiveDeletedIds.has(maintenanceId)) return null;
      const existing = current.maintenanceLogs.find((l) => l.maintenanceId === maintenanceId);
      const scheduleId = m.scheduleid || undefined;
      const schedule = scheduleId
        ? remoteSchedules.find((s) => s.scheduleId === scheduleId) ||
          current.maintenanceSchedules.find((s) => s.scheduleId === scheduleId)
        : undefined;
      // Preserve the existing local category when merging by maintenanceId; otherwise infer
      // the category from the schedule/title instead of blindly hardcoding 'consumable'.
      const category: MaintenanceCategory = existing
        ? existing.category
        : inferMaintenanceLogCategory(m.category || '', schedule, m.title || '');
      return {
        maintenanceId,
        vehicleId: m.vehicleid || fallbackVehicleId,
        ...(scheduleId ? { scheduleId } : {}),
        date: (m.date || '').slice(0, 10),
        odoKm: roundMoney(toNum(m.odokm, 0)),
        title: m.title || '',
        category,
        partsCost: roundMoney(toNum(m.partscost, 0)),
        laborCost: roundMoney(toNum(m.laborcost, 0)),
        totalCost: roundMoney(toNum(m.totalcost, 0)),
        partsPreBought: toBool(m.partsprebought, false),
        ...(m.linkedpartstxrefid ? { linkedPartsTxRefId: m.linkedpartstxrefid } : {}),
        ...(m.linkedlabortxrefid ? { linkedLaborTxRefId: m.linkedlabortxrefid } : {}),
        workshop: m.vendor || m.workshop || '',
        ...(m.notes ? { notes: m.notes } : {}),
        ...(m.updatedat ? { updatedAt: m.updatedat } : {}),
      };
    })
    .filter((l): l is MaintenanceLog => l !== null);

  const remoteParking: ParkingLog[] = rowsToMaps(sheets.PARKING_LOGS)
    .map((m): ParkingLog | null => {
      const parkingId = m.parkingid || m.id;
      if (!parkingId || effectiveDeletedIds.has(parkingId)) return null;
      return {
        parkingId,
        vehicleId: m.vehicleid || '',
        parkedAt: m.parkedat || new Date().toISOString(),
        locationName: m.locationname || m.floorzonepillar || '',
        floorZonePillar: m.floorzonepillar || '',
        lat: toNum(m.lat, 0),
        lng: toNum(m.lng, 0),
        ...(m.localphotopath ? { localPhotoPath: m.localphotopath } : {}),
        ...(m.driveurl ? { driveUrl: m.driveurl } : {}),
        ...(m.timerminutes ? { timerMinutes: toNum(m.timerminutes, 0) } : {}),
        parkingFee: roundMoney(toNum(m.parkingfee, 0)),
        isActive: toBool(m.isactive, false),
        ...(m.updatedat ? { updatedAt: m.updatedat } : {}),
      };
    })
    .filter((p): p is ParkingLog => p !== null);

  const remoteTolls: TollOtherLog[] = rowsToMaps(sheets.TOLLS_OTHER)
    .map((m): TollOtherLog | null => {
      const tollId = m.tollid || m.id;
      if (!tollId) return null;
      const rawCat = (m.category || 'other').toLowerCase();
      const category: TollOtherLog['category'] =
        rawCat === 'm_pass' ||
        rawCat === 'easy_pass' ||
        rawCat === 'm_flow' ||
        rawCat === 'parking_fee' ||
        rawCat === 'car_wash' ||
        rawCat === 'fine'
          ? rawCat
          : rawCat === 'parking'
            ? 'parking_fee'
            : 'other';
      return {
        tollId,
        vehicleId: m.vehicleid || '',
        date: (m.date || '').slice(0, 10),
        category,
        title: m.title || '',
        amount: roundMoney(toNum(m.amount, 0)),
        ...(m.externalrefid ? { externalRefId: m.externalrefid } : {}),
        ...(m.notes ? { notes: m.notes } : {}),
      };
    })
    .filter((t): t is TollOtherLog => t !== null);

  const remoteDocs: EmergencyDoc[] = rowsToMaps(sheets.EMERGENCY_DOCS)
    .map((m): EmergencyDoc | null => {
      const docId = m.docid || m.id;
      if (!docId || effectiveDeletedIds.has(docId)) return null;
      const dt = (m.doctype || 'insurance').toLowerCase();
      const docType: EmergencyDoc['docType'] =
        dt.includes('prb')
          ? 'prb'
          : dt.includes('roadside')
            ? 'roadside'
            : dt.includes('license')
              ? 'drivers_license'
              : dt.includes('reg')
                ? 'registration'
                : 'insurance';
      return {
        docId,
        ...(m.vehicleid ? { vehicleId: m.vehicleid } : {}),
        docType,
        title: m.title || '',
        policyOrLicenseNo: m.policyorlicenseno || '',
        providerName: m.providername || '',
        hotlinePhone: m.hotlinephone || '',
        expiryDate: m.expirydate || '',
        ...(m.notes ? { notes: m.notes } : {}),
      };
    })
    .filter((e): e is EmergencyDoc => e !== null);

  const remoteGeofences: Geofence[] = rowsToMaps(sheets.GEOFENCES)
    .map((m): Geofence | null => {
      const geofenceId = m.geofenceid || m.id;
      if (!geofenceId) return null;
      const kindRaw = (m.kind || 'other').toLowerCase();
      const kind: Geofence['kind'] =
        kindRaw === 'home' || kindRaw === 'work' || kindRaw === 'frequent' ? kindRaw : 'other';
      return {
        geofenceId,
        name: m.name || 'พื้นที่',
        kind,
        lat: toNum(m.lat, 0),
        lng: toNum(m.lng, 0),
        radiusMeters: toNum(m.radiusmeters, 150),
        suppressParkingAlert: toBool(m.suppressparkingalert, kind !== 'frequent'),
        category: m.category || '',
        note: m.note || '',
        osmSubmittedAt: m.osmsubmittedat || '',
        updatedAt: m.updatedat || '',
      };
    })
    .filter((g): g is Geofence => g !== null);

  const remoteDtcs: DtcLog[] = rowsToMaps(sheets.DTC_LOGS)
    .map((m): DtcLog | null => {
      const dtcId = m.dtcid || m.id;
      if (!dtcId) return null;
      const st = (m.status || 'active').toLowerCase();
      const sev = (m.severity || 'warning').toLowerCase();
      return {
        dtcId,
        vehicleId: m.vehicleid || '',
        code: m.code || '',
        status: st === 'cleared' ? 'cleared' : st === 'pending' ? 'pending' : 'active',
        detectedAt: m.detectedat || new Date().toISOString(),
        ...(m.clearedat ? { clearedAt: m.clearedat } : {}),
        descriptionEn: m.descriptionen || '',
        descriptionTh: m.descriptionth || '',
        severity: sev === 'critical' ? 'critical' : sev === 'info' ? 'info' : 'warning',
      };
    })
    .filter((d): d is DtcLog => d !== null);

  const remoteObd: ObdTelemetry[] = rowsToMaps(sheets.OBD_TELEMETRY)
    .map((m): ObdTelemetry | null => {
      const telemetryId = m.telemetryid || m.id;
      if (!telemetryId) return null;
      return {
        telemetryId,
        vehicleId: m.vehicleid || '',
        timestamp: m.capturedat || new Date().toISOString(),
        rpm: toNum(m.rpm, 0),
        speedKmh: toNum(m.speedkmh, 0),
        coolantTempC: toNum(m.coolanttempc, 0),
        batteryVoltageV: roundMoney(toNum(m.batteryvoltage, 0)),
        fuelLevelPct: toNum(m.fuellevelpct, 0),
        ...(m.obdodokm ? { odometerKm: toNum(m.obdodokm, 0) } : {}),
        engineLoadPct: toNum(m.engineloadpct, 0),
        shortFuelTrimPct: toNum(m.shorttermfueltrimpct, 0),
        longFuelTrimPct: toNum(m.longtermfueltrimpct, 0),
        mafGramsPerSec: toNum(m.mafgps, 0),
        supportedPids: (m.supportedpids || '').split(',').map((s) => s.trim()).filter(Boolean),
      };
    })
    .filter((o): o is ObdTelemetry => o !== null);

  const DEMO_VEHICLE_IDS = new Set(['veh-demo-sedan', 'veh-demo-ev']);
  const DEMO_DOC_IDS = new Set(['doc-1', 'doc-2', 'doc-3', 'doc-4']);
  const DEMO_GEO_IDS = new Set(['geo-home', 'geo-work']);
  const hasRealRemoteVehicle = remoteVehicles.some((v) => !DEMO_VEHICLE_IDS.has(v.vehicleId));

  const baseVehicles = hasRealRemoteVehicle
    ? current.vehicles.filter((v) => !DEMO_VEHICLE_IDS.has(v.vehicleId))
    : current.vehicles;
  const baseFuelLogs = hasRealRemoteVehicle
    ? current.fuelLogs.filter((f) => !DEMO_VEHICLE_IDS.has(f.vehicleId))
    : current.fuelLogs;
  const baseTripLogs = hasRealRemoteVehicle
    ? current.tripLogs.filter((t) => !DEMO_VEHICLE_IDS.has(t.vehicleId))
    : current.tripLogs;
  const baseObd = hasRealRemoteVehicle
    ? current.obdTelemetry.filter((o) => !DEMO_VEHICLE_IDS.has(o.vehicleId))
    : current.obdTelemetry;
  const baseDtcs = hasRealRemoteVehicle
    ? current.dtcLogs.filter((d) => !DEMO_VEHICLE_IDS.has(d.vehicleId))
    : current.dtcLogs;

  const hasValidSchedHeader = Boolean(
    sheets.MAINTENANCE_SCHEDULES?.[0]?.some((h) => {
      const key = h.trim().toLowerCase();
      return key === 'scheduleid' || key === 'id';
    })
  );
  const remoteScheduleIds = new Set(remoteSchedules.map((s) => s.scheduleId));
  const baseSchedules = (
    hasRealRemoteVehicle
      ? current.maintenanceSchedules.filter((s) => !DEMO_VEHICLE_IDS.has(s.vehicleId))
      : current.maintenanceSchedules
  ).filter((s) => {
    if (effectiveDeletedIds.has(s.scheduleId)) return false;
    // Never delete user-created schedules merely because they were absent from a remote tab.
    // Only explicit tombstones delete user records; legacy auto-preset IDs can still prune on valid headers.
    if (
      hasValidSchedHeader &&
      !remoteScheduleIds.has(s.scheduleId) &&
      syncMeta !== undefined &&
      isLegacyAutoPresetScheduleId(s.scheduleId)
    ) {
      return false;
    }
    return true;
  });

  const baseMaintLogs = (
    hasRealRemoteVehicle
      ? current.maintenanceLogs.filter((m) => !DEMO_VEHICLE_IDS.has(m.vehicleId))
      : current.maintenanceLogs
  ).filter((m) => !effectiveDeletedIds.has(m.maintenanceId));

  const baseParking = hasRealRemoteVehicle
    ? current.parkingLogs.filter((p) => !DEMO_VEHICLE_IDS.has(p.vehicleId))
    : current.parkingLogs;
  const baseTolls = hasRealRemoteVehicle
    ? current.tollsOther.filter((t) => !DEMO_VEHICLE_IDS.has(t.vehicleId))
    : current.tollsOther;

  const baseDocs = (
    hasRealRemoteVehicle
      ? current.emergencyDocs.filter(
          (e) => !DEMO_DOC_IDS.has(e.docId) && (!e.vehicleId || !DEMO_VEHICLE_IDS.has(e.vehicleId))
        )
      : current.emergencyDocs
  ).filter((d) => !effectiveDeletedIds.has(d.docId));

  const filteredRemoteGeofences = remoteGeofences.filter((g) => !effectiveDeletedIds.has(g.geofenceId));
  const baseGeofences = (
    hasRealRemoteVehicle && filteredRemoteGeofences.length > 0
      ? current.geofences.filter((g) => !DEMO_GEO_IDS.has(g.geofenceId))
      : current.geofences
  ).filter((g) => !effectiveDeletedIds.has(g.geofenceId));

  const mergedTripsRaw = mergeById(
    baseTripLogs.filter((t) => !effectiveDeletedIds.has(t.tripId)),
    remoteTrips,
    (t) => t.tripId,
    (loc, rem) => {
      const locMs = parseIsoEpochMs(loc.updatedAt);
      const remMs = parseIsoEpochMs(rem.updatedAt);
      if (locMs > 0 && remMs > 0 && locMs !== remMs) {
        return remMs > locMs ? rem : loc;
      }
      if (rem.isReconciled && !loc.isReconciled) return rem;
      if (loc.isReconciled && !rem.isReconciled) return loc;
      return rem;
    }
  );
  const { kept: dedupedTrips } = deduplicateOverlappingTrips(mergedTripsRaw);

  const mergedParkingRaw = mergeById(
    baseParking.filter((p) => !effectiveDeletedIds.has(p.parkingId)),
    remoteParking,
    (p) => p.parkingId,
    (loc, rem) => {
      const locMs = parseIsoEpochMs(loc.updatedAt);
      const remMs = parseIsoEpochMs(rem.updatedAt);
      if (locMs > 0 && remMs > 0 && locMs !== remMs) {
        return remMs > locMs ? rem : loc;
      }
      return rem;
    }
  );
  const { kept: consolidatedParking } = consolidateParkingLogs(mergedParkingRaw);

  const mergedRaw: CarHubYearData = {
    ...current,
    vehicles:
      remoteVehicles.length > 0
        ? mergeById(
            baseVehicles,
            remoteVehicles,
            (v) => v.vehicleId,
            (loc, rem) => {
              const locMs = parseIsoEpochMs(loc.updatedAt);
              const remMs = parseIsoEpochMs(rem.updatedAt);
              const fallbackInitial =
                rem.initialOdoKm && rem.initialOdoKm > 0
                  ? rem.initialOdoKm
                  : loc.initialOdoKm && loc.initialOdoKm > 0
                    ? loc.initialOdoKm
                    : undefined;
              if (locMs > 0 && remMs > 0 && locMs !== remMs) {
                const winner = remMs > locMs ? rem : loc;
                return {
                  ...winner,
                  ...(winner.initialOdoKm && winner.initialOdoKm > 0
                    ? { initialOdoKm: winner.initialOdoKm }
                    : fallbackInitial !== undefined
                      ? { initialOdoKm: fallbackInitial }
                      : {}),
                };
              }
              return {
                ...loc,
                ...rem,
                ...(fallbackInitial !== undefined ? { initialOdoKm: fallbackInitial } : {}),
                currentOdoKm: Math.max(loc.currentOdoKm, rem.currentOdoKm),
              };
            }
          )
        : baseVehicles,
    fuelLogs: mergeById(baseFuelLogs, remoteFuelLogs, (f) => f.fuelLogId),
    tripLogs: dedupedTrips,
    obdTelemetry: mergeById(baseObd, remoteObd, (o) => o.telemetryId),
    dtcLogs: mergeById(baseDtcs, remoteDtcs, (d) => d.dtcId),
    maintenanceSchedules: mergeById(
      baseSchedules,
      remoteSchedules,
      (s) => s.scheduleId,
      (loc, rem) => {
        const locMs = parseIsoEpochMs(loc.updatedAt);
        const remMs = parseIsoEpochMs(rem.updatedAt);
        if (locMs > 0 && remMs > 0 && locMs !== remMs) return remMs > locMs ? rem : loc;
        if (locMs > 0 && remMs === 0) return loc;
        return rem;
      }
    ),
    maintenanceLogs: mergeById(
      baseMaintLogs,
      remoteMaintLogs,
      (m) => m.maintenanceId,
      (loc, rem) => {
        const locMs = parseIsoEpochMs(loc.updatedAt);
        const remMs = parseIsoEpochMs(rem.updatedAt);
        if (locMs > 0 && remMs > 0 && locMs !== remMs) return remMs > locMs ? rem : loc;
        if (locMs > 0 && remMs === 0) return loc;
        return rem;
      }
    ),
    parkingLogs: consolidatedParking,
    tollsOther: mergeById(baseTolls, remoteTolls, (t) => t.tollId),
    emergencyDocs: mergeById(baseDocs, remoteDocs, (e) => e.docId),
    geofences: mergeById(baseGeofences, filteredRemoteGeofences, (g) => g.geofenceId),
  };

  const { cleaned, removedTripIds } = sanitizeInitialOdoYearData(mergedRaw);
  if (removedTripIds.length > 0 && !syncMeta?.deletedIds) {
    addDeletedSyncIds(removedTripIds);
  }
  return cleaned;
}

export interface CarHubCloudSyncResult {
  ok: boolean;
  message: string;
  spreadsheetId: string;
  mergedYearData: CarHubYearData;
  discoveredGasUrl?: string;
}

async function pullSheetsViaGviz(resolvedSheetId: string): Promise<Record<string, string[][]>> {
  const fetchedSheets: Record<string, string[][]> = {};
  const settled = await Promise.allSettled(
    CARHUB_SHEET_TABS.map(async (tab) => {
      const url = `https://docs.google.com/spreadsheets/d/${encodeURIComponent(
        resolvedSheetId
      )}/gviz/tq?tqx=out:csv&sheet=${encodeURIComponent(tab)}`;
      const r = await fetch(url);
      if (!r.ok) throw new Error(`HTTP ${r.status}`);
      const csv = await r.text();
      return { tab, rows: parseCsvToRows(csv) };
    })
  );
  let anyOk = false;
  for (const item of settled) {
    if (item.status === 'fulfilled' && item.value.rows.length > 0) {
      fetchedSheets[item.value.tab] = item.value.rows;
      anyOk = true;
    }
  }
  if (!anyOk) {
    throw new Error('ไม่สามารถอ่าน Google Sheet ได้ (ตรวจสอบการแชร์ลิงก์)');
  }
  return fetchedSheets;
}

function extractGasHtmlError(raw: string): string {
  const clean = raw
    .replace(/<script[\s\S]*?<\/script>/gi, ' ')
    .replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&quot;/g, '"')
    .replace(/\s+/g, ' ')
    .trim();
  const refMatch = clean.match(/(ReferenceError|SyntaxError|TypeError|Exception)[^<]{0,120}/i);
  return refMatch ? refMatch[0] : clean.slice(0, 120) || 'Apps Script ตอบกลับไม่ใช่ JSON';
}

export async function syncCarHubCloud(params: {
  yearData: CarHubYearData;
  spreadsheetId: string;
  gasUrl: string;
  pushOnly?: boolean;
  accessToken?: string;
  autoSaveDriveConfig?: boolean;
}): Promise<CarHubCloudSyncResult> {
  const {
    yearData,
    spreadsheetId,
    gasUrl,
    pushOnly = false,
    accessToken,
    autoSaveDriveConfig = true,
  } = params;
  let resolvedSheetId = isValidSpreadsheetId(spreadsheetId) ? extractSpreadsheetId(spreadsheetId) : '';
  let validGas = isValidGasUrl(gasUrl) ? gasUrl.trim() : '';
  let discoveredGasUrl: string | undefined;

  let workingYearData = yearData;
  let gasWarning = '';
  const syncMeta = {
    deletedIds: getDeletedSyncIds(),
    lastSyncedIds: getLastSyncedIds(),
  };

  if (accessToken && accessToken.trim()) {
    const cleanToken = accessToken.trim();
    try {
      let existingAppCfg: CarHubDriveAppConfig | null = null;
      let existingAppCfgFileId = '';
      try {
        const appCfg = await readDriveAppConfig(cleanToken);
        if (appCfg?.config) {
          existingAppCfg = appCfg.config;
          existingAppCfgFileId = appCfg.fileId;
          if (!resolvedSheetId && isValidSpreadsheetId(appCfg.config.spreadsheetId)) {
            resolvedSheetId = extractSpreadsheetId(appCfg.config.spreadsheetId);
          }
          if (!validGas && isValidGasUrl(appCfg.config.gasUrl)) {
            validGas = appCfg.config.gasUrl.trim();
            discoveredGasUrl = validGas;
          }
          try {
            if (typeof localStorage !== 'undefined') {
              if (appCfg.config.googleClientId && !localStorage.getItem(CARHUB_GOOGLE_CLIENT_ID_KEY)) {
                localStorage.setItem(CARHUB_GOOGLE_CLIENT_ID_KEY, appCfg.config.googleClientId);
              }
              if (appCfg.config.geminiApiKey && !getCarHubGeminiApiKey()) {
                setCarHubGeminiApiKey(appCfg.config.geminiApiKey);
              }
              if (appCfg.config.githubReadToken && !localStorage.getItem('carhub_github_token')) {
                localStorage.setItem('carhub_github_token', appCfg.config.githubReadToken);
              }
            }
          } catch {
            // Ignore storage access errors
          }
        }
      } catch (err) {
        if (err instanceof GoogleAuthExpiredError) throw err;
      }

      if (!resolvedSheetId) {
        resolvedSheetId = (await findCarHubWorkbookInDrive(cleanToken, workingYearData.year)) || '';
      }
      if (!resolvedSheetId) {
        resolvedSheetId = (await createCarHubWorkbookInDrive(cleanToken, workingYearData.year)) || '';
      }
      if (!resolvedSheetId) {
        throw new Error(`ไม่สามารถสร้างหรือค้นหาไฟล์ ${workingYearData.year}_CarHub บน Google Drive ได้`);
      }

      let pulled = await pullTwelveTabsViaSheetsApi(cleanToken, resolvedSheetId);
      if (!pulled) {
        const rediscovered =
          (await findCarHubWorkbookInDrive(cleanToken, workingYearData.year)) ||
          (await createCarHubWorkbookInDrive(cleanToken, workingYearData.year));
        if (!rediscovered) {
          throw new Error(`ไม่พบไฟล์ ${workingYearData.year}_CarHub บน Google Drive`);
        }
        resolvedSheetId = rediscovered;
        pulled = (await pullTwelveTabsViaSheetsApi(cleanToken, resolvedSheetId)) ?? {
          existingTitles: new Set<string>(),
          sheets: {},
        };
      }

      if (!pushOnly) {
        workingYearData = mergeRemoteSheetsIntoYearData(workingYearData, pulled.sheets, syncMeta);
      }

      const sheetsPayload = buildTwelveTabPayload(workingYearData, getDeletedSyncIds());
      const previousRowCounts: Record<string, number> = {};
      for (const [tab, rows] of Object.entries(pulled.sheets)) {
        previousRowCounts[tab] = rows.length;
      }
      await pushTwelveTabsViaSheetsApi(
        cleanToken,
        resolvedSheetId,
        pulled.existingTitles,
        sheetsPayload,
        previousRowCounts
      );

      setLastSyncedIds([
        ...workingYearData.maintenanceSchedules.map((s) => s.scheduleId),
        ...workingYearData.maintenanceLogs.map((m) => m.maintenanceId),
        ...workingYearData.emergencyDocs.map((d) => d.docId),
        ...workingYearData.geofences.map((g) => g.geofenceId),
      ]);

      if (autoSaveDriveConfig) {
        try {
          const lsGet = (k: string) => {
            try {
              return typeof localStorage !== 'undefined' ? (localStorage.getItem(k) || '').trim() : '';
            } catch {
              return '';
            }
          };
          const googleClientId = lsGet(CARHUB_GOOGLE_CLIENT_ID_KEY);
          const geminiApiKey = getCarHubGeminiApiKey().trim();
          const githubReadToken = lsGet('carhub_github_token');

          await saveDriveAppConfig(
            cleanToken,
            mergeDriveAppConfig(
              {
                schemaVersion: 1,
                spreadsheetId: resolvedSheetId,
                gasUrl: validGas,
                activeYear: workingYearData.year,
                autoCloudSync: true,
                updatedAt: new Date().toISOString(),
                updatedBy: 'desktop',
                ...(googleClientId ? { googleClientId } : {}),
                ...(geminiApiKey ? { geminiApiKey } : {}),
                ...(githubReadToken ? { githubReadToken } : {}),
              },
              existingAppCfg,
            ),
            existingAppCfgFileId,
          );
        } catch (err) {
          if (err instanceof GoogleAuthExpiredError) throw err;
        }
      }

      return {
        ok: true,
        spreadsheetId: resolvedSheetId,
        mergedYearData: workingYearData,
        discoveredGasUrl,
        message: `ซิงค์ Google Drive / Sheets สำเร็จ (Gmail OAuth • ${workingYearData.year}_CarHub • รถ ${workingYearData.vehicles.length} คัน • ทริป ${workingYearData.tripLogs.length})`,
      };
    } catch (err) {
      if (err instanceof GoogleAuthExpiredError) {
        clearStoredGoogleAuth();
        if (!validGas && !resolvedSheetId) {
          throw err;
        }
      } else if (!validGas && !resolvedSheetId) {
        throw err;
      }
    }
  }

  if (!resolvedSheetId && !validGas) {
    return {
      ok: false,
      message: 'บันทึกข้อมูลในเครื่องแล้ว (เข้าสู่ระบบ Gmail หรือวาง Apps Script URL ในตั้งค่าเพื่อซิงค์กับมือถือ)',
      spreadsheetId: '',
      mergedYearData: yearData,
    };
  }

  // Step 1: Pull & Merge
  if (!pushOnly) {
    if (validGas) {
      const sep = validGas.includes('?') ? '&' : '?';
      const sheetParam = resolvedSheetId ? `&spreadsheetId=${encodeURIComponent(resolvedSheetId)}` : '';
      const res = await fetch(`${validGas}${sep}year=${yearData.year}${sheetParam}`, { method: 'GET' });
      if (!res.ok) {
        if (resolvedSheetId) {
          const fallbackSheets = await pullSheetsViaGviz(resolvedSheetId);
          workingYearData = mergeRemoteSheetsIntoYearData(workingYearData, fallbackSheets, syncMeta);
          gasWarning = `Apps Script HTTP ${res.status}`;
        } else {
          throw new Error(`ดึงข้อมูลจาก Apps Script ไม่สำเร็จ (HTTP ${res.status})`);
        }
      } else {
        const rawText = await res.text();
        let json: { ok?: boolean; spreadsheetId?: string; sheets?: Record<string, string[][]>; error?: string } | null = null;
        try {
          json = JSON.parse(rawText) as {
            ok?: boolean;
            spreadsheetId?: string;
            sheets?: Record<string, string[][]>;
            error?: string;
          };
        } catch {
          gasWarning = extractGasHtmlError(rawText);
        }

        if (json && json.ok && json.sheets) {
          if (json.spreadsheetId) resolvedSheetId = json.spreadsheetId;
          workingYearData = mergeRemoteSheetsIntoYearData(workingYearData, json.sheets, syncMeta);
        } else if (resolvedSheetId) {
          const fallbackSheets = await pullSheetsViaGviz(resolvedSheetId);
          workingYearData = mergeRemoteSheetsIntoYearData(workingYearData, fallbackSheets, syncMeta);
          if (!gasWarning) gasWarning = json?.error || 'Apps Script ตอบกลับไม่ถูกต้อง';
        } else {
          throw new Error(`Apps Script ขัดข้อง (${gasWarning || json?.error || 'ไม่พบ Spreadsheet ID'})`);
        }
      }
    } else if (resolvedSheetId) {
      const fetchedSheets = await pullSheetsViaGviz(resolvedSheetId);
      workingYearData = mergeRemoteSheetsIntoYearData(workingYearData, fetchedSheets, syncMeta);
    }
  }

  // Step 2: Push merged 12-tab state to GAS Web App (skip push if GAS already threw a script error on GET)
  if (validGas && !gasWarning) {
    const sheetsPayload = buildTwelveTabPayload(workingYearData, getDeletedSyncIds());
    const postRes = await fetch(validGas, {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain;charset=utf-8' },
      body: JSON.stringify({
        year: workingYearData.year,
        workbookName: `${workingYearData.year}_CarHub`,
        ...(resolvedSheetId ? { spreadsheetId: resolvedSheetId } : {}),
        sheets: sheetsPayload,
      }),
    });
    if (!postRes.ok) {
      throw new Error(`Apps Script HTTP ${postRes.status}`);
    }
    const postRaw = await postRes.text();
    let postJson: { ok?: boolean; spreadsheetId?: string; error?: string } | null = null;
    try {
      postJson = JSON.parse(postRaw) as { ok?: boolean; spreadsheetId?: string; error?: string };
    } catch {
      gasWarning = extractGasHtmlError(postRaw);
    }
    if (postJson) {
      if (!postJson.ok) {
        throw new Error(postJson.error || 'Apps Script ส่งข้อมูลกลับไม่สำเร็จ');
      }
      if (postJson.spreadsheetId) {
        resolvedSheetId = postJson.spreadsheetId;
      }
    }
  }

  setLastSyncedIds([
    ...workingYearData.maintenanceSchedules.map((s) => s.scheduleId),
    ...workingYearData.maintenanceLogs.map((m) => m.maintenanceId),
    ...workingYearData.emergencyDocs.map((d) => d.docId),
    ...workingYearData.geofences.map((g) => g.geofenceId),
  ]);

  return {
    ok: true,
    spreadsheetId: resolvedSheetId,
    mergedYearData: workingYearData,
    message: gasWarning
      ? `เชื่อมต่อชีต ${workingYearData.year}_CarHub สำเร็จ (ขาเขียน GAS รอแก้: ${gasWarning})`
      : validGas
        ? `ซิงค์ 2 ทางสำเร็จ (${workingYearData.year}_CarHub • รถ ${workingYearData.vehicles.length} คัน • ทริป ${workingYearData.tripLogs.length})`
        : `ดึงข้อมูลจาก Google Sheets สำเร็จ (${workingYearData.year}_CarHub)`,
  };
}
