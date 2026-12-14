import { describe, expect, it } from 'vitest';
import type { MaintenanceLog, MaintenanceSchedule, TripLog, Vehicle } from '../types/carhub';
import {
  buildHubOutbox,
  buildUpcomingObligations,
  computeLiveEstimatedOdo,
  evaluateScheduleStatus,
  forecastMaintenanceBudget,
} from './maintenanceForecast';

const vehicle: Vehicle = {
  vehicleId: 'v1',
  name: 'Demo Sedan',
  makeModel: 'Sedan 1.8',
  year: 2023,
  plateNumber: '1กข-1234',
  powertrain: 'gasoline',
  tankCapacityLiters: 47,
  gaugeTotalTicks: 8,
  currentOdoKm: 40000,
  calibrationFactor: 1,
  frontPsiTarget: 33,
  rearPsiTarget: 32,
  btDeviceName: 'CAR-DEMO',
  obdDeviceAddress: '00:11',
  obdProtocol: 'mock',
  suggestedWalletId: 'wallet_car',
};

describe('maintenanceForecast & HubOutbox', () => {
  it('computes Live Estimated ODO from confirmed ODO plus pending trips', () => {
    const trips: TripLog[] = [
      {
        tripId: 't1',
        vehicleId: 'v1',
        date: '2026-12-01',
        startTime: '08:00',
        endTime: '08:30',
        originLabel: 'A',
        destinationLabel: 'B',
        rawGpsKm: 45.5,
        adjustedOdoKm: 45.5,
        scaleFactor: 1,
        checkpointStartOdo: 40000,
        triggerSource: 'bt_stereo',
        isReconciled: false,
      },
      {
        tripId: 't2',
        vehicleId: 'v1',
        date: '2026-11-20',
        startTime: '08:00',
        endTime: '08:30',
        originLabel: 'A',
        destinationLabel: 'C',
        rawGpsKm: 100,
        adjustedOdoKm: 102,
        scaleFactor: 1.02,
        checkpointStartOdo: 39000,
        checkpointEndOdo: 40000,
        triggerSource: 'bt_stereo',
        isReconciled: true,
      },
    ];
    expect(computeLiveEstimatedOdo(40000, trips, 'v1')).toBe(40045.5);
  });

  it('evaluates Whichever-Comes-First (km vs days) and historical avg vs baseline budget', () => {
    const schedule: MaintenanceSchedule = {
      scheduleId: 's1',
      vehicleId: 'v1',
      title: 'Engine Oil',
      category: 'pm_scheduled',
      intervalKm: 10000,
      intervalDays: 180,
      lastDoneOdo: 31000,
      lastDoneDate: '2026-07-01',
      baselineCost: 2200,
      active: true,
    };

    const history: MaintenanceLog[] = [
      {
        maintenanceId: 'm1',
        vehicleId: 'v1',
        scheduleId: 's1',
        date: '2026-01-01',
        odoKm: 21000,
        title: 'Engine Oil',
        category: 'pm_scheduled',
        partsCost: 1500,
        laborCost: 400,
        totalCost: 1900,
        workshop: 'Demo',
      },
      {
        maintenanceId: 'm2',
        vehicleId: 'v1',
        scheduleId: 's1',
        date: '2026-07-01',
        odoKm: 31000,
        title: 'Engine Oil',
        category: 'pm_scheduled',
        partsCost: 1700,
        laborCost: 400,
        totalCost: 2100,
        workshop: 'Demo',
      },
    ];

    // Live ODO = 40500 => remainingKm = 500 (<= 1000 due_soon!), remainingDays from 2026-12-01 to 2026-12-28 = 27 days
    const status = evaluateScheduleStatus(schedule, 40500, '2026-12-01', history);
    expect(status.remainingKm).toBe(500);
    expect(status.remainingDays).toBe(27);
    expect(status.urgency).toBe('due_soon');
    expect(status.confidence).toBe('historical_avg');
    expect(status.estimatedCost).toBe(2000);

    const forecast = forecastMaintenanceBudget({
      schedules: [schedule],
      history,
      liveOdoKm: 40500,
      asOfDate: '2026-12-01',
    });
    expect(forecast.next30DaysTotal).toBe(2000);
    expect(forecast.next90DaysTotal).toBe(2000);
  });

  it('splits Parts + Labor in HUB_OUTBOX and avoids double-counting pre-bought parts', () => {
    const maintLogs: MaintenanceLog[] = [
      {
        maintenanceId: 'm-split',
        vehicleId: 'v1',
        date: '2026-11-10',
        odoKm: 41000,
        title: 'Brake Pads',
        category: 'parts_repair',
        partsCost: 1800,
        laborCost: 500,
        totalCost: 2300,
        linkedPartsTxRefId: 'car_hub:maint:m-split:parts',
        linkedLaborTxRefId: 'car_hub:maint:m-split:labor',
        partsPreBought: false,
        workshop: 'Demo Workshop',
      },
      {
        maintenanceId: 'm-prebought',
        vehicleId: 'v1',
        date: '2026-11-15',
        odoKm: 41200,
        title: 'Engine Oil (BYO Oil)',
        category: 'pm_scheduled',
        partsCost: 1400,
        laborCost: 350,
        totalCost: 1750,
        linkedPartsTxRefId: 'money_expense:tx:999',
        linkedLaborTxRefId: 'car_hub:maint:m-prebought:labor',
        partsPreBought: true,
        workshop: 'Demo Garage',
      },
    ];

    const outbox = buildHubOutbox({
      year: 2026,
      vehicles: [vehicle],
      fuelLogs: [],
      maintenanceLogs: maintLogs,
      tollsOther: [],
    });

    // m-split produces 2 events (parts + labor); m-prebought produces ONLY labor (1 event)
    expect(outbox).toHaveLength(3);
    expect(outbox.find((e) => e.externalRefId === 'car_hub:maint:m-split:parts')?.amount).toBe(1800);
    expect(outbox.find((e) => e.externalRefId === 'car_hub:maint:m-split:labor')?.amount).toBe(500);
    expect(outbox.find((e) => e.externalRefId === 'car_hub:maint:m-prebought:labor')?.amount).toBe(350);
    expect(outbox.find((e) => e.externalRefId === 'money_expense:tx:999')).toBeUndefined();
  });

  it('builds UPCOMING_OBLIGATIONS for 90-day window', () => {
    const schedules: MaintenanceSchedule[] = [
      {
        scheduleId: 's-ins',
        vehicleId: 'v1',
        title: 'Insurance Renewal',
        category: 'tax_insurance',
        intervalKm: 0,
        intervalDays: 365,
        lastDoneOdo: 30000,
        lastDoneDate: '2026-01-15',
        baselineCost: 14500,
        isExactFixedCost: true,
        active: true,
      },
    ];
    const obs = buildUpcomingObligations({
      vehicles: [vehicle],
      schedules,
      history: [],
      pendingTrips: [],
      asOfDate: '2026-12-01',
    });
    expect(obs).toHaveLength(1);
    expect(obs[0].confidence).toBe('exact');
    expect(obs[0].estimatedAmount).toBe(14500);
    expect(obs[0].sourceApp).toBe('car_hub');
  });

  it('skips historical backdated maintenance logs marked skipHubOutbox and enforces 3-tier wear thresholds', async () => {
    const { resolveDesktopWearTier } = await import('../components/DesktopAnatomyXrayCard');
    const { buildTwelveTabPayload } = await import('../services/carhubCloudSync');
    const { createDummyDataset } = await import('../data/dummySeed');

    expect(resolveDesktopWearTier(0).tier).toBe('green');
    expect(resolveDesktopWearTier(35).tier).toBe('green');
    expect(resolveDesktopWearTier(36).tier).toBe('yellow');
    expect(resolveDesktopWearTier(70).tier).toBe('yellow');
    expect(resolveDesktopWearTier(71).tier).toBe('red');
    expect(resolveDesktopWearTier(120).tier).toBe('red');

    const backdatedOutbox = buildHubOutbox({
      year: 2026,
      vehicles: [vehicle],
      fuelLogs: [],
      maintenanceLogs: [
        {
          maintenanceId: 'm-historical-old',
          vehicleId: 'v1',
          date: '2024-05-12',
          odoKm: 18000,
          title: 'พัดลม Blower แอร์ (ลงย้อนหลัง)',
          category: 'parts_repair',
          partsCost: 2400,
          laborCost: 600,
          totalCost: 3000,
          skipHubOutbox: true,
          workshop: 'อู่แอร์',
        },
      ],
      tollsOther: [],
    });
    expect(backdatedOutbox).toHaveLength(0);

    const ds = createDummyDataset();
    const y2026 = ds.yearArchives[2026];
    const cloudPayload = buildTwelveTabPayload(y2026);
    const analyticsRows = cloudPayload.ANALYTICS_HUB_OUTBOX.slice(1);
    expect(analyticsRows.some((r) => r[0] === 'UPCOMING_OBLIGATIONS')).toBe(false);
  });
});
