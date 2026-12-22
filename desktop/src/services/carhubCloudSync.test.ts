import { describe, expect, it } from 'vitest';
import { createDummyDataset } from '../data/dummySeed';
import {
  buildTwelveTabPayload,
  CARHUB_APPS_SCRIPT_TEMPLATE,
  mergeDriveAppConfig,
  mergeRemoteSheetsIntoYearData,
  parseCsvToRows,
} from './carhubCloudSync';
import { CARHUB_GOOGLE_CLIENT_ID_KEY } from './googleDriveAuth';
import { getCarHubGeminiApiKey, setCarHubGeminiApiKey } from './carhubGeminiService';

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
          'veh-user-compact',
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
    expect(merged.vehicles.map((v) => v.vehicleId)).toEqual(['veh-user-compact']);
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

  it('enforces Last-Write-Wins across devices even when edited ODO decreases, and deduplicates overlapping trips/parking', () => {
    const seed = createDummyDataset();
    const baseYear = seed.yearArchives[seed.activeYear];
    const baseVehicle = baseYear.vehicles[0];
    const yearWithLocalTypo = {
      ...baseYear,
      vehicles: [
        {
          ...baseVehicle,
          currentOdoKm: 99999,
          updatedAt: '2026-12-16T08:00:00Z',
        },
      ],
      tripLogs: [
        {
          tripId: 'trip_bt_local',
          vehicleId: baseVehicle.vehicleId,
          date: '2026-12-16',
          startTime: '2026-12-16T08:00:00Z',
          endTime: '2026-12-16T08:25:00Z',
          originLabel: '',
          destinationLabel: '',
          rawGpsKm: 12.1,
          adjustedOdoKm: 12.1,
          scaleFactor: 1.0,
          checkpointStartOdo: 40000,
          triggerSource: 'bt_stereo' as const,
          isReconciled: false,
          updatedAt: '2026-12-16T08:25:00Z',
        },
      ],
      parkingLogs: [
        {
          parkingId: 'park_phone_local',
          vehicleId: baseVehicle.vehicleId,
          parkedAt: '2026-12-16T08:26:00Z',
          locationName: '2F B4',
          floorZonePillar: '2F B4',
          lat: 13.7563,
          lng: 100.5018,
          localPhotoPath: 'pillar.jpg',
          timerMinutes: 90,
          parkingFee: 0,
          isActive: true,
          updatedAt: '2026-12-16T08:27:00Z',
        },
      ],
    };

    const sheets = buildTwelveTabPayload(yearWithLocalTypo);
    const updatedAtColVeh = sheets.VEHICLES[0].indexOf('updatedAt');
    const odoColVeh = sheets.VEHICLES[0].indexOf('currentOdoKm');
    const remoteVehicleRow = sheets.VEHICLES[1].map((cell, idx) =>
      idx === odoColVeh
        ? '41250'
        : idx === updatedAtColVeh
          ? '2026-12-16T09:00:00.500Z'
          : cell
    );

    const merged = mergeRemoteSheetsIntoYearData(yearWithLocalTypo, {
      ...sheets,
      VEHICLES: [sheets.VEHICLES[0], remoteVehicleRow],
      TRIP_LOGS: [
        ...sheets.TRIP_LOGS,
        [
          'trip_hu_remote',
          baseVehicle.vehicleId,
          '2026-12-16',
          '2026-12-16T08:00:10Z',
          '2026-12-16T08:25:15Z',
          '',
          '',
          '12.30',
          '',
          '12.30',
          '1.0',
          '40000',
          '40012.30',
          'head_unit',
          'FALSE',
          '2026-12-16T08:25:15Z',
        ],
      ],
      PARKING_LOGS: [
        ...sheets.PARKING_LOGS,
        [
          'park_hu_remote',
          baseVehicle.vehicleId,
          '2026-12-16T08:25:50Z',
          'จุดจอด GPS',
          'จุดจอด GPS',
          '13.75632',
          '100.50181',
          '',
          '',
          '',
          '0',
          'TRUE',
          '2026-12-16T08:25:50Z',
        ],
      ],
    });

    // Newer remote timestamp wins even though 41,250 < 99,999
    expect(merged.vehicles[0].currentOdoKm).toBe(41250);
    // Overlapping head_unit vs bt_stereo trips collapse to 1 (head_unit wins default)
    expect(merged.tripLogs.map((t) => t.tripId)).toEqual(['trip_hu_remote']);
    // Concurrent parking spots consolidate into 1 active spot preserving phone pillar & photo
    const activeParks = merged.parkingLogs.filter((p) => p.isActive);
    expect(activeParks).toHaveLength(1);
    expect(activeParks[0].floorZonePillar).toBe('2F B4');
    expect(activeParks[0].localPhotoPath).toBe('pillar.jpg');
  });

  it('mergeDriveAppConfig preserves remote Gemini/Google/GitHub keys and uses canonical storage keys', () => {
    const merged = mergeDriveAppConfig(
      {
        schemaVersion: 1,
        spreadsheetId: 'sheet_desktop',
        gasUrl: '',
        activeYear: 2026,
        autoCloudSync: true,
        updatedAt: '2026-12-17T01:00:00Z',
        updatedBy: 'desktop',
        googleClientId: 'client-new.apps.googleusercontent.com',
      },
      {
        schemaVersion: 1,
        spreadsheetId: 'sheet_old',
        gasUrl: 'https://script.google.com/macros/s/old/exec',
        activeYear: 2026,
        autoCloudSync: true,
        updatedAt: '2026-12-16T01:00:00Z',
        updatedBy: 'desktop',
        geminiApiKey: 'AIzaExistingKey',
        googleClientId: 'client-old.apps.googleusercontent.com',
        githubReadToken: 'ghp_existing',
      },
    );

    expect(merged.spreadsheetId).toBe('sheet_desktop');
    expect(merged.gasUrl).toBe('https://script.google.com/macros/s/old/exec');
    expect(merged.googleClientId).toBe('client-new.apps.googleusercontent.com');
    expect(merged.geminiApiKey).toBe('AIzaExistingKey');
    expect(merged.githubReadToken).toBe('ghp_existing');
    expect(CARHUB_GOOGLE_CLIENT_ID_KEY).toBe('carhub_google_client_id_v1');

    if (typeof localStorage !== 'undefined') {
      setCarHubGeminiApiKey('AIzaRoundTripKey');
      expect(getCarHubGeminiApiKey()).toBe('AIzaRoundTripKey');
      setCarHubGeminiApiKey('');
    }
  });

  it('round-trips initialOdoKm and prunes remote 0-to-high-ODO unlogged spike trips', () => {
    const seed = createDummyDataset();
    const baseYear = seed.yearArchives[seed.activeYear];
    const baseVeh = { ...baseYear.vehicles[0], initialOdoKm: 240000, currentOdoKm: 240120 };
    const sheets = buildTwelveTabPayload({ ...baseYear, vehicles: [baseVeh] });
    expect(sheets.VEHICLES[0]).toContain('initialOdoKm');
    expect(sheets.VEHICLES[0]).toContain('lastConfirmedOdoKm');
    const lastConfIdx = sheets.VEHICLES[0].indexOf('lastConfirmedOdoKm');
    expect(sheets.VEHICLES[1][lastConfIdx]).toBe('240120');

    const merged = mergeRemoteSheetsIntoYearData(baseYear, {
      ...sheets,
      TRIP_LOGS: [
        ...sheets.TRIP_LOGS,
        [
          'trip_remote_spike',
          baseVeh.vehicleId,
          '2026-12-18',
          '00:00',
          '23:59',
          'Unlogged',
          'Checkpoint',
          '0',
          '0',
          '240042',
          '1',
          '0',
          '240042',
          'unlogged_gap',
          'TRUE',
          '2026-12-18T08:00:00Z',
        ],
      ],
    });

    const syncedVeh = merged.vehicles.find((v) => v.vehicleId === baseVeh.vehicleId);
    expect(syncedVeh?.initialOdoKm).toBe(240000);
    expect(merged.tripLogs.some((t) => t.tripId === 'trip_remote_spike')).toBe(false);
  });

  it('round-trips frequent places with category, note, and osmSubmittedAt in GEOFENCES tab', () => {
    const seed = createDummyDataset();
    const baseYear = seed.yearArchives[seed.activeYear];
    const frequentPlace = {
      geofenceId: 'geo_place_demo1',
      name: 'คาเฟ่ตัวอย่าง',
      kind: 'frequent' as const,
      lat: 13.7563,
      lng: 100.5018,
      radiusMeters: 150,
      suppressParkingAlert: false,
      category: 'cafe',
      note: 'จอดหน้าร้านได้',
      osmSubmittedAt: '2026-12-20T09:00:00Z',
      updatedAt: '2026-12-20T09:00:00Z',
    };
    const sheets = buildTwelveTabPayload({ ...baseYear, geofences: [frequentPlace] });
    expect(sheets.GEOFENCES[0]).toContain('category');
    expect(sheets.GEOFENCES[0]).toContain('note');
    expect(sheets.GEOFENCES[0]).toContain('osmSubmittedAt');

    const merged = mergeRemoteSheetsIntoYearData(baseYear, sheets);
    const synced = merged.geofences.find((g) => g.geofenceId === 'geo_place_demo1');
    expect(synced?.kind).toBe('frequent');
    expect(synced?.suppressParkingAlert).toBe(false);
    expect(synced?.category).toBe('cafe');
    expect(synced?.note).toBe('จอดหน้าร้านได้');
    expect(synced?.osmSubmittedAt).toBe('2026-12-20T09:00:00Z');
  });

  it('round-trips gaugeAllowHalfTicks=false in VEHICLES tab', () => {
    const seed = createDummyDataset();
    const baseYear = seed.yearArchives[seed.activeYear];
    const veh = { ...baseYear.vehicles[0], gaugeTotalTicks: 8, gaugeAllowHalfTicks: false };
    const sheets = buildTwelveTabPayload({ ...baseYear, vehicles: [veh] });
    expect(sheets.VEHICLES[0]).toContain('gaugeAllowHalfTicks');

    const merged = mergeRemoteSheetsIntoYearData(baseYear, sheets);
    const synced = merged.vehicles.find((v) => v.vehicleId === veh.vehicleId);
    expect(synced?.gaugeTotalTicks).toBe(8);
    expect(synced?.gaugeAllowHalfTicks).toBe(false);
  });

  it('never deletes user maintenance records on empty/headerless remote tabs even if in lastSyncedIds', () => {
    const seed = createDummyDataset();
    const baseYear = seed.yearArchives[seed.activeYear];
    const vId = baseYear.vehicles[0].vehicleId;
    const yearWithUserMaint = {
      ...baseYear,
      maintenanceSchedules: [
        {
          scheduleId: 'sched_user_custom_1',
          vehicleId: vId,
          title: 'Engine Coolant',
          category: 'pm_scheduled' as const,
          intervalKm: 40000,
          intervalDays: 720,
          lastDoneOdo: 50000,
          lastDoneDate: '2026-12-01',
          baselineCost: 900,
          active: true,
          updatedAt: '2026-12-20T10:00:00Z',
        },
      ],
      maintenanceLogs: [
        {
          maintenanceId: 'maint_user_custom_1',
          vehicleId: vId,
          scheduleId: 'sched_user_custom_1',
          date: '2026-12-01',
          odoKm: 50000,
          title: 'เปลี่ยนน้ำยาหล่อเย็น',
          category: 'pm_scheduled' as const,
          partsCost: 600,
          laborCost: 300,
          totalCost: 900,
          workshop: 'อู่ตัวอย่าง',
          updatedAt: '2026-12-20T10:00:00Z',
        },
      ],
    };

    const merged = mergeRemoteSheetsIntoYearData(
      yearWithUserMaint,
      {
        MAINTENANCE_SCHEDULES: [],
        MAINTENANCE_LOGS: [['maintenanceId', 'title']],
      },
      {
        deletedIds: new Set<string>(),
        lastSyncedIds: new Set(['sched_user_custom_1', 'maint_user_custom_1']),
      }
    );

    expect(merged.maintenanceSchedules.map((s) => s.scheduleId)).toEqual(['sched_user_custom_1']);
    expect(merged.maintenanceLogs.map((m) => m.maintenanceId)).toEqual(['maint_user_custom_1']);
  });

  it('propagates explicit TOMBSTONE deletions and applies updatedAt LWW for maintenance records', () => {
    const seed = createDummyDataset();
    const baseYear = seed.yearArchives[seed.activeYear];
    const vId = baseYear.vehicles[0].vehicleId;
    const localYear = {
      ...baseYear,
      maintenanceSchedules: [
        {
          scheduleId: 'sched_lww_keep',
          vehicleId: vId,
          title: 'Local Newer Title',
          category: 'pm_scheduled' as const,
          intervalKm: 10000,
          intervalDays: 180,
          lastDoneOdo: 51000,
          lastDoneDate: '2026-12-20',
          baselineCost: 1200,
          active: false,
          updatedAt: '2026-12-20T12:00:00Z',
        },
        {
          scheduleId: 'sched_tomb_drop',
          vehicleId: vId,
          title: 'To Be Deleted',
          category: 'parts_repair' as const,
          intervalKm: 0,
          intervalDays: 365,
          lastDoneOdo: 50000,
          lastDoneDate: '2026-12-01',
          baselineCost: 500,
          active: true,
          updatedAt: '2026-12-19T10:00:00Z',
        },
      ],
      maintenanceLogs: [
        {
          maintenanceId: 'maint_lww_keep',
          vehicleId: vId,
          date: '2026-12-20',
          odoKm: 51000,
          title: 'Local Newer Log',
          category: 'pm_scheduled' as const,
          partsCost: 1000,
          laborCost: 200,
          totalCost: 1200,
          workshop: 'Shop A',
          updatedAt: '2026-12-20T12:00:00Z',
        },
        {
          maintenanceId: 'maint_tomb_drop',
          vehicleId: vId,
          date: '2026-12-01',
          odoKm: 50000,
          title: 'Old Deleted Log',
          category: 'parts_repair' as const,
          partsCost: 500,
          laborCost: 0,
          totalCost: 500,
          workshop: 'Shop B',
          updatedAt: '2026-12-19T10:00:00Z',
        },
      ],
    };

    const olderRemoteSheets = buildTwelveTabPayload(
      {
        ...localYear,
        maintenanceSchedules: [
          {
            ...localYear.maintenanceSchedules[0],
            title: 'Older Remote Title',
            active: true,
            updatedAt: '2026-12-20T08:00:00Z',
          },
        ],
        maintenanceLogs: [
          {
            ...localYear.maintenanceLogs[0],
            title: 'Older Remote Log',
            updatedAt: '2026-12-20T08:00:00Z',
          },
        ],
      },
      ['sched_tomb_drop', 'maint_tomb_drop']
    );

    expect(olderRemoteSheets.MAINTENANCE_SCHEDULES[0]).toContain('updatedAt');
    expect(olderRemoteSheets.MAINTENANCE_LOGS[0]).toContain('updatedAt');
    expect(
      olderRemoteSheets.ANALYTICS_HUB_OUTBOX.some(
        (r) => r[0] === 'TOMBSTONE' && r[13] === 'sched_tomb_drop'
      )
    ).toBe(true);

    const merged = mergeRemoteSheetsIntoYearData(localYear, olderRemoteSheets, {
      deletedIds: new Set<string>(),
    });

    expect(merged.maintenanceSchedules).toHaveLength(1);
    expect(merged.maintenanceSchedules[0].title).toBe('Local Newer Title');
    expect(merged.maintenanceSchedules[0].active).toBe(false);
    expect(merged.maintenanceLogs).toHaveLength(1);
    expect(merged.maintenanceLogs[0].title).toBe('Local Newer Log');
  });
});
