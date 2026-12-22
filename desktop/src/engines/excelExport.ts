import type { CarHubDataset, CarHubYearData } from '../types/carhub';
import { CARHUB_SHEET_TABS, getWorkbookNameForYear } from '../utils/constants';
import { round2, roundMoney } from '../utils/formatters';
import { buildHubOutbox, buildUpcomingObligations } from './maintenanceForecast';

export type CellValue = string | number | boolean | null | undefined;

export interface ExportSheetTab {
  name: string;
  headers: string[];
  rows: CellValue[][];
}

export function escapeXml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;');
}

export function escapeCsvCell(value: CellValue): string {
  if (value === null || value === undefined) return '';
  const str = String(value);
  if (/[",\r\n]/.test(str)) {
    return `"${str.replace(/"/g, '""')}"`;
  }
  return str;
}

/**
 * Builds all 12 tabs matching the YYYY_CarHub Google Sheets & Excel schema.
 */
export function buildCarHubExportTabs(
  yearData: CarHubYearData,
  asOfDate: string = new Date().toISOString().slice(0, 10),
  options?: { includeUpcomingObligations?: boolean; deletedIds?: Iterable<string> }
): ExportSheetTab[] {
  const nowIso = new Date().toISOString();
  const tombstoneIds = [...new Set([...(options?.deletedIds ?? [])].map((id) => id.trim()).filter(Boolean))];
  const hubOutbox = buildHubOutbox({
    year: yearData.year,
    vehicles: yearData.vehicles,
    fuelLogs: yearData.fuelLogs,
    maintenanceLogs: yearData.maintenanceLogs,
    tollsOther: yearData.tollsOther,
  });

  const upcomingObligations =
    options?.includeUpcomingObligations === false
      ? []
      : buildUpcomingObligations({
          vehicles: yearData.vehicles,
          schedules: yearData.maintenanceSchedules,
          history: yearData.maintenanceLogs,
          pendingTrips: yearData.tripLogs,
          asOfDate,
        });

  const tabs: ExportSheetTab[] = [
    {
      name: CARHUB_SHEET_TABS[0], // VEHICLES
      headers: [
        'vehicleId',
        'name',
        'makeModel',
        'year',
        'plateNumber',
        'powertrain',
        'tankCapacityLiters',
        'batteryCapacityKwh',
        'gaugeTotalTicks',
        'currentOdoKm',
        'calibrationFactor',
        'frontPsiTarget',
        'rearPsiTarget',
        'btDeviceName',
        'obdDeviceAddress',
        'obdProtocol',
        'suggestedWalletId',
        'updatedAt',
        'initialOdoKm',
        'lastConfirmedOdoKm',
        'gaugeAllowHalfTicks',
      ],
      rows: yearData.vehicles.map((v) => [
        v.vehicleId,
        v.name,
        v.makeModel,
        v.year,
        v.plateNumber,
        v.powertrain,
        v.tankCapacityLiters,
        v.batteryCapacityKwh ?? '',
        v.gaugeTotalTicks,
        round2(v.currentOdoKm),
        v.calibrationFactor,
        v.frontPsiTarget,
        v.rearPsiTarget,
        v.btDeviceName,
        v.obdDeviceAddress,
        v.obdProtocol,
        v.suggestedWalletId ?? '',
        v.updatedAt ?? '',
        round2(v.initialOdoKm && v.initialOdoKm > 0 ? v.initialOdoKm : v.currentOdoKm),
        round2(v.currentOdoKm),
        v.gaugeAllowHalfTicks === false ? 'FALSE' : 'TRUE',
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[1], // FUEL_LOGS
      headers: [
        'fuelLogId',
        'vehicleId',
        'date',
        'odoKm',
        'liters',
        'energyKwh',
        'pricePerUnit',
        'totalCost',
        'isFullTank',
        'ticksBefore',
        'ticksAfter',
        'station',
        'fuelGrade',
        'missedPrevious',
        'externalRefId',
        'notes',
      ],
      rows: yearData.fuelLogs.map((f) => [
        f.fuelLogId,
        f.vehicleId,
        f.date,
        round2(f.odoKm),
        round2(f.liters),
        f.energyKwh ?? '',
        roundMoney(f.pricePerUnit),
        roundMoney(f.totalCost),
        f.isFullTank ? 'TRUE' : 'FALSE',
        f.ticksBefore,
        f.ticksAfter,
        f.station,
        f.fuelGrade,
        f.missedPrevious ? 'TRUE' : 'FALSE',
        f.externalRefId ?? '',
        f.notes ?? '',
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[2], // TRIP_LOGS
      headers: [
        'tripId',
        'vehicleId',
        'date',
        'startTime',
        'endTime',
        'originLabel',
        'destinationLabel',
        'rawGpsKm',
        'obdDistanceKm',
        'adjustedOdoKm',
        'scaleFactor',
        'checkpointStartOdo',
        'checkpointEndOdo',
        'triggerSource',
        'isReconciled',
        'updatedAt',
      ],
      rows: yearData.tripLogs.map((t) => [
        t.tripId,
        t.vehicleId,
        t.date,
        t.startTime,
        t.endTime,
        t.originLabel,
        t.destinationLabel,
        round2(t.rawGpsKm),
        t.obdDistanceKm ?? '',
        round2(t.adjustedOdoKm),
        t.scaleFactor,
        t.checkpointStartOdo,
        t.checkpointEndOdo ?? '',
        t.triggerSource,
        t.isReconciled ? 'TRUE' : 'FALSE',
        t.updatedAt ?? '',
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[3], // OBD_TELEMETRY
      headers: [
        'telemetryId',
        'vehicleId',
        'timestamp',
        'rpm',
        'speedKmh',
        'coolantTempC',
        'batteryVoltageV',
        'fuelLevelPct',
        'odometerKm',
        'engineLoadPct',
        'shortFuelTrimPct',
        'longFuelTrimPct',
        'mafGramsPerSec',
        'supportedPids',
      ],
      rows: yearData.obdTelemetry.map((o) => [
        o.telemetryId,
        o.vehicleId,
        o.timestamp,
        o.rpm,
        o.speedKmh,
        o.coolantTempC,
        o.batteryVoltageV,
        o.fuelLevelPct,
        o.odometerKm ?? '',
        o.engineLoadPct,
        o.shortFuelTrimPct,
        o.longFuelTrimPct,
        o.mafGramsPerSec,
        o.supportedPids.join(','),
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[4], // DTC_LOGS
      headers: [
        'dtcId',
        'vehicleId',
        'code',
        'status',
        'severity',
        'detectedAt',
        'clearedAt',
        'descriptionEn',
        'descriptionTh',
      ],
      rows: yearData.dtcLogs.map((d) => [
        d.dtcId,
        d.vehicleId,
        d.code,
        d.status,
        d.severity,
        d.detectedAt,
        d.clearedAt ?? '',
        d.descriptionEn,
        d.descriptionTh,
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[5], // MAINTENANCE_SCHEDULES
      headers: [
        'scheduleId',
        'vehicleId',
        'title',
        'category',
        'intervalKm',
        'intervalDays',
        'lastDoneOdo',
        'lastDoneDate',
        'baselineCost',
        'isExactFixedCost',
        'frontPsiRecorded',
        'rearPsiRecorded',
        'active',
        'notes',
        'updatedAt',
      ],
      rows: yearData.maintenanceSchedules.map((s) => [
        s.scheduleId,
        s.vehicleId,
        s.title,
        s.category,
        s.intervalKm,
        s.intervalDays,
        s.lastDoneOdo,
        s.lastDoneDate,
        roundMoney(s.baselineCost),
        s.isExactFixedCost ? 'TRUE' : 'FALSE',
        s.frontPsiRecorded ?? '',
        s.rearPsiRecorded ?? '',
        s.active ? 'TRUE' : 'FALSE',
        s.notes ?? '',
        s.updatedAt ?? '',
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[6], // MAINTENANCE_LOGS
      headers: [
        'maintenanceId',
        'vehicleId',
        'scheduleId',
        'date',
        'odoKm',
        'title',
        'category',
        'partsCost',
        'laborCost',
        'totalCost',
        'linkedPartsTxRefId',
        'linkedLaborTxRefId',
        'partsPreBought',
        'workshop',
        'frontPsiAfter',
        'rearPsiAfter',
        'taxDeductible',
        'taxCategory',
        'notes',
        'updatedAt',
      ],
      rows: yearData.maintenanceLogs.map((m) => [
        m.maintenanceId,
        m.vehicleId,
        m.scheduleId ?? '',
        m.date,
        round2(m.odoKm),
        m.title,
        m.category,
        roundMoney(m.partsCost),
        roundMoney(m.laborCost),
        roundMoney(m.totalCost),
        m.linkedPartsTxRefId ?? '',
        m.linkedLaborTxRefId ?? '',
        m.partsPreBought ? 'TRUE' : 'FALSE',
        m.workshop,
        m.frontPsiAfter ?? '',
        m.rearPsiAfter ?? '',
        m.taxDeductible ? 'TRUE' : 'FALSE',
        m.taxCategory ?? 'other',
        m.notes ?? '',
        m.updatedAt ?? '',
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[7], // PARKING_LOGS
      headers: [
        'parkingId',
        'vehicleId',
        'parkedAt',
        'locationName',
        'floorZonePillar',
        'lat',
        'lng',
        'localPhotoPath',
        'driveUrl',
        'timerMinutes',
        'parkingFee',
        'isActive',
        'updatedAt',
      ],
      rows: yearData.parkingLogs.map((p) => [
        p.parkingId,
        p.vehicleId,
        p.parkedAt,
        p.locationName,
        p.floorZonePillar,
        p.lat,
        p.lng,
        p.localPhotoPath ?? '',
        p.driveUrl ?? '',
        p.timerMinutes ?? '',
        roundMoney(p.parkingFee),
        p.isActive ? 'TRUE' : 'FALSE',
        p.updatedAt ?? '',
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[8], // TOLLS_OTHER
      headers: ['tollId', 'vehicleId', 'date', 'category', 'title', 'amount', 'externalRefId', 'notes'],
      rows: yearData.tollsOther.map((t) => [
        t.tollId,
        t.vehicleId,
        t.date,
        t.category,
        t.title,
        roundMoney(t.amount),
        t.externalRefId ?? '',
        t.notes ?? '',
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[9], // EMERGENCY_DOCS
      headers: [
        'docId',
        'vehicleId',
        'docType',
        'title',
        'policyOrLicenseNo',
        'providerName',
        'hotlinePhone',
        'expiryDate',
        'notes',
      ],
      rows: yearData.emergencyDocs.map((e) => [
        e.docId,
        e.vehicleId ?? '',
        e.docType,
        e.title,
        e.policyOrLicenseNo,
        e.providerName,
        e.hotlinePhone,
        e.expiryDate,
        e.notes ?? '',
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[10], // GEOFENCES
      headers: [
        'geofenceId',
        'name',
        'kind',
        'lat',
        'lng',
        'radiusMeters',
        'suppressParkingAlert',
        'updatedAt',
        'category',
        'note',
        'osmSubmittedAt',
      ],
      rows: yearData.geofences.map((g) => [
        g.geofenceId,
        g.name,
        g.kind,
        g.lat,
        g.lng,
        g.radiusMeters,
        g.suppressParkingAlert ? 'TRUE' : 'FALSE',
        g.updatedAt || '',
        g.category || '',
        g.note || '',
        g.osmSubmittedAt || '',
      ]),
    },
    {
      name: CARHUB_SHEET_TABS[11], // ANALYTICS_HUB_OUTBOX
      headers: [
        'recordKind',
        'refOrObligationId',
        'sourceApp',
        'sourceYear',
        'typeOrConfidence',
        'subCategoryOrHint',
        'amount',
        'dateOrDueDate',
        'title',
        'noteOrRemaining',
        'suggestedWalletId',
        'taxDeductible',
        'taxCategory',
        'linkedEntityId',
        'status',
        'updatedAt',
      ],
      rows: [
        ...hubOutbox.map((ev) => [
          'HUB_OUTBOX',
          ev.externalRefId,
          ev.sourceApp,
          ev.sourceYear,
          ev.type,
          ev.subCategory,
          roundMoney(ev.amount),
          ev.date,
          ev.title,
          ev.note,
          ev.suggestedWalletId ?? '',
          ev.taxDeductible ? 'TRUE' : 'FALSE',
          ev.taxCategory,
          ev.linkedEntityId,
          ev.status,
          ev.updatedAt,
        ]),
        ...upcomingObligations.map((ob) => [
          'UPCOMING_OBLIGATIONS',
          ob.obligationId,
          ob.sourceApp,
          yearData.year,
          ob.confidence,
          ob.categoryHint,
          roundMoney(ob.estimatedAmount),
          ob.dueDate,
          ob.title,
          `km=${ob.remainingKm ?? 'N/A'}, days=${ob.remainingDays ?? 'N/A'}`,
          '',
          'FALSE',
          'other',
          ob.obligationId,
          'pending_review',
          ob.updatedAt,
        ]),
        ...tombstoneIds.map((id) => [
          'TOMBSTONE',
          `tombstone_${id}`,
          'car_hub',
          yearData.year,
          'deleted',
          '',
          '0.00',
          '',
          '',
          '',
          '',
          'FALSE',
          '',
          id,
          'deleted',
          nowIso,
        ]),
      ],
    },
  ];

  return tabs;
}

/**
 * Generates an Excel 2003 SpreadsheetML (.xml / .xls) workbook with all 12 tabs.
 */
export function buildExcelWorkbookXml(
  yearData: CarHubYearData,
  asOfDate: string = new Date().toISOString().slice(0, 10)
): string {
  const tabs = buildCarHubExportTabs(yearData, asOfDate);

  const worksheets = tabs
    .map((tab) => {
      const headerRow = `<Row ss:StyleID="Header">${tab.headers
        .map((h) => `<Cell><Data ss:Type="String">${escapeXml(h)}</Data></Cell>`)
        .join('')}</Row>`;

      const dataRows = tab.rows
        .map(
          (row) =>
            `<Row>${row
              .map((cell) => {
                if (typeof cell === 'number' && Number.isFinite(cell)) {
                  return `<Cell><Data ss:Type="Number">${cell}</Data></Cell>`;
                }
                return `<Cell><Data ss:Type="String">${escapeXml(cell === null || cell === undefined ? '' : String(cell))}</Data></Cell>`;
              })
              .join('')}</Row>`
        )
        .join('\n');

      return `<Worksheet ss:Name="${escapeXml(tab.name.slice(0, 31))}">
  <Table>
    ${headerRow}
    ${dataRows}
  </Table>
</Worksheet>`;
    })
    .join('\n');

  return `<?xml version="1.0" encoding="UTF-8"?>
<?mso-application progid="Excel.Sheet"?>
<Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet"
 xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet">
 <Styles>
  <Style ss:ID="Default" ss:Name="Normal">
   <Font ss:FontName="Calibri" ss:Size="11"/>
  </Style>
  <Style ss:ID="Header">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Bold="1"/>
   <Interior ss:Color="#1E293B" ss:Pattern="Solid"/>
  </Style>
 </Styles>
 ${worksheets}
</Workbook>`;
}

// --- Pure-TS zero-dependency OOXML (.xlsx) uncompressed ZIP builder ---

function crc32(bytes: Uint8Array): number {
  let crc = 0xffffffff;
  for (let i = 0; i < bytes.length; i++) {
    crc ^= bytes[i];
    for (let j = 0; j < 8; j++) {
      crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0);
    }
  }
  return (crc ^ 0xffffffff) >>> 0;
}

function createZipStore(files: Array<{ path: string; content: string }>): Uint8Array {
  const encoder = new TextEncoder();
  const localParts: Uint8Array[] = [];
  const centralParts: Uint8Array[] = [];
  let offset = 0;

  for (const file of files) {
    const nameBytes = encoder.encode(file.path);
    const dataBytes = encoder.encode(file.content);
    const crc = crc32(dataBytes);

    const localHeader = new Uint8Array(30 + nameBytes.length);
    const lv = new DataView(localHeader.buffer);
    lv.setUint32(0, 0x04034b50, true);
    lv.setUint16(4, 20, true);
    lv.setUint16(6, 0x0800, true); // UTF-8
    lv.setUint16(8, 0, true); // STORE
    lv.setUint16(10, 0, true);
    lv.setUint16(12, 0, true);
    lv.setUint32(14, crc, true);
    lv.setUint32(18, dataBytes.length, true);
    lv.setUint32(22, dataBytes.length, true);
    lv.setUint16(26, nameBytes.length, true);
    lv.setUint16(28, 0, true);
    localHeader.set(nameBytes, 30);

    localParts.push(localHeader, dataBytes);

    const centralHeader = new Uint8Array(46 + nameBytes.length);
    const cv = new DataView(centralHeader.buffer);
    cv.setUint32(0, 0x02014b50, true);
    cv.setUint16(4, 20, true);
    cv.setUint16(6, 20, true);
    cv.setUint16(8, 0x0800, true);
    cv.setUint16(10, 0, true);
    cv.setUint16(12, 0, true);
    cv.setUint16(14, 0, true);
    cv.setUint32(16, crc, true);
    cv.setUint32(20, dataBytes.length, true);
    cv.setUint32(24, dataBytes.length, true);
    cv.setUint16(28, nameBytes.length, true);
    cv.setUint16(30, 0, true);
    cv.setUint16(32, 0, true);
    cv.setUint16(34, 0, true);
    cv.setUint16(36, 0, true);
    cv.setUint32(38, 0, true);
    cv.setUint32(42, offset, true);
    centralHeader.set(nameBytes, 46);

    centralParts.push(centralHeader);
    offset += localHeader.length + dataBytes.length;
  }

  const centralSize = centralParts.reduce((s, p) => s + p.length, 0);
  const eocd = new Uint8Array(22);
  const ev = new DataView(eocd.buffer);
  ev.setUint32(0, 0x06054b50, true);
  ev.setUint16(4, 0, true);
  ev.setUint16(6, 0, true);
  ev.setUint16(8, files.length, true);
  ev.setUint16(10, files.length, true);
  ev.setUint32(12, centralSize, true);
  ev.setUint32(16, offset, true);
  ev.setUint16(20, 0, true);

  const totalLen = offset + centralSize + eocd.length;
  const output = new Uint8Array(totalLen);
  let cursor = 0;
  for (const part of [...localParts, ...centralParts, eocd]) {
    output.set(part, cursor);
    cursor += part.length;
  }
  return output;
}

function colLetter(idx: number): string {
  let n = idx + 1;
  let letters = '';
  while (n > 0) {
    const rem = (n - 1) % 26;
    letters = String.fromCharCode(65 + rem) + letters;
    n = Math.floor((n - 1) / 26);
  }
  return letters;
}

function buildWorksheetOoxml(tab: ExportSheetTab): string {
  const allRows: CellValue[][] = [tab.headers, ...tab.rows];
  const rowsXml = allRows
    .map((row, rIdx) => {
      const rNum = rIdx + 1;
      const cellsXml = row
        .map((cell, cIdx) => {
          const ref = `${colLetter(cIdx)}${rNum}`;
          if (typeof cell === 'number' && Number.isFinite(cell)) {
            return `<c r="${ref}"><v>${cell}</v></c>`;
          }
          const txt = cell === null || cell === undefined ? '' : String(cell);
          return `<c r="${ref}" t="inlineStr"><is><t>${escapeXml(txt)}</t></is></c>`;
        })
        .join('');
      return `<row r="${rNum}">${cellsXml}</row>`;
    })
    .join('');

  return `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>${rowsXml}</sheetData>
</worksheet>`;
}

/**
 * Generates a real multi-tab `.xlsx` (OOXML ZIP) workbook binary containing all 12 CarHub tabs.
 */
export function buildXlsxBinary(
  yearData: CarHubYearData,
  asOfDate: string = new Date().toISOString().slice(0, 10)
): Uint8Array {
  const tabs = buildCarHubExportTabs(yearData, asOfDate);

  const contentTypes = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  ${tabs
    .map(
      (_, i) =>
        `<Override PartName="/xl/worksheets/sheet${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>`
    )
    .join('\n  ')}
</Types>`;

  const rootRels = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>`;

  const workbookXml = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
  xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    ${tabs
      .map(
        (t, i) =>
          `<sheet name="${escapeXml(t.name.slice(0, 31))}" sheetId="${i + 1}" r:id="rId${i + 1}"/>`
      )
      .join('\n    ')}
  </sheets>
</workbook>`;

  const workbookRels = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  ${tabs
    .map(
      (_, i) =>
        `<Relationship Id="rId${i + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${i + 1}.xml"/>`
    )
    .join('\n  ')}
</Relationships>`;

  const files: Array<{ path: string; content: string }> = [
    { path: '[Content_Types].xml', content: contentTypes },
    { path: '_rels/.rels', content: rootRels },
    { path: 'xl/workbook.xml', content: workbookXml },
    { path: 'xl/_rels/workbook.xml.rels', content: workbookRels },
    ...tabs.map((tab, i) => ({
      path: `xl/worksheets/sheet${i + 1}.xml`,
      content: buildWorksheetOoxml(tab),
    })),
  ];

  return createZipStore(files);
}

export function buildMultiTabCsv(
  yearData: CarHubYearData,
  asOfDate: string = new Date().toISOString().slice(0, 10)
): string {
  const tabs = buildCarHubExportTabs(yearData, asOfDate);
  const blocks = tabs.map((tab) => {
    const header = tab.headers.map(escapeCsvCell).join(',');
    const rows = tab.rows.map((r) => r.map(escapeCsvCell).join(',')).join('\n');
    return `### ${tab.name}\n${header}\n${rows}`;
  });
  return '\uFEFF' + blocks.join('\n\n');
}

export function serializeDatasetBackup(dataset: CarHubDataset): string {
  return JSON.stringify(
    {
      schemaVersion: 1,
      app: 'CarHub',
      workbookName: getWorkbookNameForYear(dataset.activeYear),
      exportedAt: new Date().toISOString(),
      dataset,
    },
    null,
    2
  );
}

export function triggerDownload(
  data: string | Uint8Array,
  filename: string,
  mimeType: string
): void {
  const part: BlobPart = typeof data === 'string' ? data : new Uint8Array(data);
  const blob = new Blob([part], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  URL.revokeObjectURL(url);
}
