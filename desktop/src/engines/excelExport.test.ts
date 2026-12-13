import { describe, expect, it } from 'vitest';
import { createDummyDataset } from '../data/dummySeed';
import { CARHUB_SHEET_TABS } from '../utils/constants';
import {
  buildCarHubExportTabs,
  buildExcelWorkbookXml,
  buildMultiTabCsv,
  buildXlsxBinary,
} from './excelExport';

describe('excelExport (12-tab YYYY_CarHub)', () => {
  it('builds all 12 tabs including ANALYTICS_HUB_OUTBOX with HUB_OUTBOX and UPCOMING_OBLIGATIONS', () => {
    const ds = createDummyDataset();
    const baseY2026 = ds.yearArchives[2026];
    const y2026 = {
      ...baseY2026,
      maintenanceSchedules: [
        {
          scheduleId: 'sched-test-upcoming',
          vehicleId: baseY2026.vehicles[0].vehicleId,
          title: 'ประกันภัยรถยนต์ (Test)',
          category: 'tax_insurance' as const,
          intervalKm: 0,
          intervalDays: 365,
          lastDoneOdo: 40000,
          lastDoneDate: '2026-01-15',
          baselineCost: 14500,
          isExactFixedCost: true,
          active: true,
        },
      ],
    };
    const tabs = buildCarHubExportTabs(y2026, '2026-12-01');

    expect(tabs).toHaveLength(12);
    expect(tabs.map((t) => t.name)).toEqual([...CARHUB_SHEET_TABS]);

    const outboxTab = tabs.find((t) => t.name === 'ANALYTICS_HUB_OUTBOX');
    expect(outboxTab).toBeDefined();
    expect(outboxTab!.rows.some((r) => r[0] === 'HUB_OUTBOX')).toBe(true);
    expect(outboxTab!.rows.some((r) => r[0] === 'UPCOMING_OBLIGATIONS')).toBe(true);
  });

  it('generates valid SpreadsheetML XML, Multi-Tab CSV, and ZIP-framed OOXML .xlsx binary', () => {
    const ds = createDummyDataset();
    const y2026 = ds.yearArchives[2026];

    const xml = buildExcelWorkbookXml(y2026, '2026-12-01');
    expect(xml).toContain('<?mso-application progid="Excel.Sheet"?>');
    for (const tabName of CARHUB_SHEET_TABS) {
      expect(xml).toContain(`ss:Name="${tabName}"`);
    }

    const csv = buildMultiTabCsv(y2026, '2026-12-01');
    expect(csv).toContain('### VEHICLES');
    expect(csv).toContain('### ANALYTICS_HUB_OUTBOX');

    const xlsx = buildXlsxBinary(y2026, '2026-12-01');
    // ZIP magic bytes PK\x03\x04
    expect(xlsx[0]).toBe(0x50);
    expect(xlsx[1]).toBe(0x4b);
    expect(xlsx[2]).toBe(0x03);
    expect(xlsx[3]).toBe(0x04);
    const decodedText = new TextDecoder().decode(xlsx);
    expect(decodedText).toContain('xl/workbook.xml');
    expect(decodedText).toContain('xl/worksheets/sheet12.xml');
  });
});
