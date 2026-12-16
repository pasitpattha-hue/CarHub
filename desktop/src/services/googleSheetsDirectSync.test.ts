import { afterEach, describe, expect, it, vi } from 'vitest';
import { createDummyDataset } from '../data/dummySeed';
import { syncCarHubCloud } from './carhubCloudSync';
import {
  buildDriveConfigPayload,
  parseBatchGetValueRanges,
  parseDriveConfigPayload,
  saveDriveAppConfig,
} from './googleSheetsDirectSync';

describe('googleSheetsDirectSync & Drive restore', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('serializes and parses carhub-config.json payload cleanly', () => {
    const raw = buildDriveConfigPayload({
      schemaVersion: 1,
      spreadsheetId: 'sheet_demo_1234567890',
      gasUrl: 'https://script.google.com/macros/s/AKfycbDemo123/exec',
      activeYear: 2026,
      autoCloudSync: true,
      updatedAt: '2026-12-13T13:00:00Z',
      updatedBy: 'desktop',
    });
    const parsed = parseDriveConfigPayload(raw);
    expect(parsed?.spreadsheetId).toBe('sheet_demo_1234567890');
    expect(parsed?.gasUrl).toBe('https://script.google.com/macros/s/AKfycbDemo123/exec');
    expect(parsed?.updatedBy).toBe('desktop');
    expect(parseDriveConfigPayload('invalid json')).toBeNull();
  });

  it('parses Sheets API batchGet ranges with quoted and empty sheets', () => {
    const parsed = parseBatchGetValueRanges({
      valueRanges: [
        {
          range: "'VEHICLES'!A1:U2",
          values: [
            ['vehicleId', 'name'],
            ['veh_real_1', 'Daily Compact'],
          ],
        },
        {
          range: 'FUEL_LOGS!A1:Q1',
        },
      ],
    });
    expect(parsed.VEHICLES?.[1]).toEqual(['veh_real_1', 'Daily Compact']);
    expect(parsed.FUEL_LOGS).toEqual([]);
  });

  it('discovers workbook from appDataFolder and syncs 2-way directly via Google Sheets API', async () => {
    const dummy = createDummyDataset();
    const yearData = dummy.yearArchives[2026];

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = (init?.method || 'GET').toUpperCase();

      if (url.includes('spaces=appDataFolder') && method === 'GET') {
        return new Response(JSON.stringify({ files: [{ id: 'cfg_file_1' }] }), { status: 200 });
      }
      if (url.includes('/drive/v3/files/cfg_file_1?alt=media') && method === 'GET') {
        return new Response(
          JSON.stringify({
            schemaVersion: 1,
            spreadsheetId: '1RestoredSpreadsheetId12345',
            gasUrl: 'https://script.google.com/macros/s/AKfycbRestored/exec',
            activeYear: 2026,
            autoCloudSync: true,
            updatedAt: '2026-12-13T12:00:00Z',
            updatedBy: 'android',
          }),
          { status: 200 }
        );
      }
      if (url.includes('sheets.googleapis.com/v4/spreadsheets/1RestoredSpreadsheetId12345?fields=')) {
        return new Response(
          JSON.stringify({
            spreadsheetId: '1RestoredSpreadsheetId12345',
            sheets: [
              { properties: { title: 'VEHICLES' } },
              { properties: { title: 'FUEL_LOGS' } },
            ],
          }),
          { status: 200 }
        );
      }
      if (url.includes('/values:batchGet')) {
        return new Response(
          JSON.stringify({
            valueRanges: [
              {
                range: "'VEHICLES'!A1:U2",
                values: [
                  ['vehicleId', 'name', 'makeModel', 'year', 'plateNumber', 'powertrain', 'currentOdoKm', 'lastConfirmedOdoKm'],
                  ['veh_real_1', 'Daily Compact', 'Compact 2023', '2023', 'AB-1234', 'gasoline', '55000', '55000'],
                ],
              },
              { range: "'FUEL_LOGS'!A1:Q1", values: [] },
            ],
          }),
          { status: 200 }
        );
      }
      if (url.includes(':batchUpdate') && method === 'POST') {
        return new Response(JSON.stringify({ spreadsheetId: '1RestoredSpreadsheetId12345' }), { status: 200 });
      }
      if (url.includes('/values:batchClear') && method === 'POST') {
        return new Response(JSON.stringify({ clearedRanges: [] }), { status: 200 });
      }
      if (url.includes('/values:batchUpdate') && method === 'POST') {
        return new Response(JSON.stringify({ totalUpdatedRows: 12 }), { status: 200 });
      }
      if (url.includes('/upload/drive/v3/files/cfg_file_1?uploadType=media') && method === 'PATCH') {
        return new Response(JSON.stringify({ id: 'cfg_file_1' }), { status: 200 });
      }
      return new Response('Unexpected URL: ' + url, { status: 500 });
    });

    vi.stubGlobal('fetch', fetchMock);

    const result = await syncCarHubCloud({
      yearData,
      spreadsheetId: '',
      gasUrl: '',
      accessToken: 'ya29.mock-access-token',
    });

    expect(result.ok).toBe(true);
    expect(result.spreadsheetId).toBe('1RestoredSpreadsheetId12345');
    expect(result.discoveredGasUrl).toBe('https://script.google.com/macros/s/AKfycbRestored/exec');
    expect(result.mergedYearData.vehicles.some((v) => v.vehicleId === 'veh_real_1')).toBe(true);
    expect(result.mergedYearData.vehicles.some((v) => v.vehicleId === 'veh-demo-sedan')).toBe(false);
  });

  it('saveDriveAppConfig skips duplicate readDriveAppConfig lookup when existingFileId is provided', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = (init?.method || 'GET').toUpperCase();
      expect(method).toBe('PATCH');
      expect(url).toContain('/upload/drive/v3/files/known_cfg_id?uploadType=media');
      return new Response(JSON.stringify({ id: 'known_cfg_id' }), { status: 200 });
    });
    vi.stubGlobal('fetch', fetchMock);

    const saved = await saveDriveAppConfig(
      'ya29.mock-token',
      {
        schemaVersion: 1,
        spreadsheetId: 'sheet_123',
        gasUrl: '',
        activeYear: 2026,
        autoCloudSync: true,
        updatedAt: '2026-12-17T01:10:00Z',
        updatedBy: 'desktop',
        geminiApiKey: 'AIzaTestKey',
      },
      'known_cfg_id'
    );

    expect(saved).toBe(true);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});
