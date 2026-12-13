import { describe, expect, it } from 'vitest';
import { createDummyDataset } from '../data/dummySeed';
import {
  buildTwelveTabPayload,
  CARHUB_APPS_SCRIPT_TEMPLATE,
  mergeRemoteSheetsIntoYearData,
  parseCsvToRows,
} from './carhubCloudSync';

describe('carhubCloudSync 12-tab bidirectional engine', () => {
  it('round-trips all 12 tabs including mobile GPS Ratio (calibrationFactor) and trips', () => {
    const seed = createDummyDataset();
    const yearData = seed.yearArchives[seed.activeYear];
    const sheets = buildTwelveTabPayload(yearData);

    expect(Object.keys(sheets)).toHaveLength(12);
    expect(sheets.ANALYTICS_HUB_OUTBOX[0]).toContain('recordKind');

    // Simulate mobile adding a Bluetooth trip + updating calibrationFactor after Home arrival ODO check-in
    const mobileSheets: Record<string, string[][]> = {
      ...sheets,
      VEHICLES: [
        sheets.VEHICLES[0],
        sheets.VEHICLES[1].map((cell, idx) =>
          sheets.VEHICLES[0][idx] === 'calibrationFactor'
            ? '1.0425'
            : sheets.VEHICLES[0][idx] === 'currentOdoKm'
              ? '99500'
              : cell
        ),
      ],
      TRIP_LOGS: [
        ...sheets.TRIP_LOGS,
        [
          'trip_mobile_home_01',
          yearData.vehicles[0].vehicleId,
          '2026-12-12T18:00:00Z',
          '2026-12-12T18:40:00Z',
          'Office',
          'Home',
          '24.00',
          '0.00',
          '25.02',
          '1.0425',
          '99474.98',
          '99500.00',
          'bt_stereo',
          'TRUE',
          'Calibrated at Home Geofence',
        ],
      ],
    };

    const merged = mergeRemoteSheetsIntoYearData(yearData, mobileSheets);
    expect(merged.vehicles[0].calibrationFactor).toBeCloseTo(1.0425, 4);
    expect(merged.vehicles[0].currentOdoKm).toBe(99500);
    expect(merged.tripLogs.some((t) => t.tripId === 'trip_mobile_home_01')).toBe(true);
  });

  it('strips unedited demo seed records when real remote vehicles arrive from cloud', () => {
    const seed = createDummyDataset();
    const yearData = seed.yearArchives[seed.activeYear];
    const templateHeaders = buildTwelveTabPayload(yearData);

    const remoteSheets: Record<string, string[][]> = {
      VEHICLES: [
        templateHeaders.VEHICLES[0],
        [
          'veh-user-march',
          'Primary Car',
          'Demo Compact',
          '2015',
          'กข-9999',
          'gasoline',
          '41',
          '',
          '10',
          '120500',
          '1.0',
          '33',
          '32',
          'CAR-BT',
          '',
          'MOCK',
          'wallet_car_main',
          '120500',
          '',
          'TRUE',
          '2026-12-13T06:00:00Z',
        ],
      ],
    };

    const merged = mergeRemoteSheetsIntoYearData(yearData, remoteSheets);
    expect(merged.vehicles.map((v) => v.vehicleId)).toEqual(['veh-user-march']);
    expect(merged.fuelLogs.some((f) => f.vehicleId === 'veh-demo-sedan')).toBe(false);
    expect(merged.tripLogs.some((t) => t.vehicleId === 'veh-demo-sedan')).toBe(false);
    expect(merged.emergencyDocs.some((d) => d.docId === 'doc-1')).toBe(false);
  });

  it('parses RFC 4180 CSV and embeds a valid doGet/doPost Apps Script template', () => {
    const rows = parseCsvToRows('vehicleId,name\nveh_1,"Honda, Civic"\n');
    expect(rows).toEqual([
      ['vehicleId', 'name'],
      ['veh_1', 'Honda, Civic'],
    ]);
    expect(CARHUB_APPS_SCRIPT_TEMPLATE).toContain('function doGet');
    expect(CARHUB_APPS_SCRIPT_TEMPLATE).toContain('function doPost');
  });

  it('prunes locally deleted items and cleared remote preset schedules without resurrection', () => {
    const seed = createDummyDataset();
    const baseYear = seed.yearArchives[seed.activeYear];
    const yearWithSchedules = {
      ...baseYear,
      maintenanceSchedules: [
        {
          scheduleId: 'veh-demo-sedan_engine_oil',
          vehicleId: 'veh-demo-sedan',
          title: 'Engine Oil',
          category: 'pm_scheduled' as const,
          intervalKm: 10000,
          intervalDays: 180,
          lastDoneOdo: 40000,
          lastDoneDate: '2026-06-01',
          baselineCost: 1850,
          active: true,
        },
        {
          scheduleId: 'sched_custom_1',
          vehicleId: 'veh-demo-sedan',
          title: 'Custom Coolant',
          category: 'pm_scheduled' as const,
          intervalKm: 40000,
          intervalDays: 720,
          lastDoneOdo: 40000,
          lastDoneDate: '2026-06-01',
          baselineCost: 950,
          active: true,
        },
      ],
    };

    const sheets = buildTwelveTabPayload(yearWithSchedules);
    const merged = mergeRemoteSheetsIntoYearData(
      yearWithSchedules,
      {
        ...sheets,
        // Simulate remote Google Sheet wiped clean of MAINTENANCE_SCHEDULES except custom one deleted locally
        MAINTENANCE_SCHEDULES: [sheets.MAINTENANCE_SCHEDULES[0]],
      },
      {
        deletedIds: new Set(['sched_custom_1']),
        lastSyncedIds: new Set(['sched_custom_1']),
      }
    );

    expect(merged.maintenanceSchedules).toHaveLength(0);
  });
});
