import { describe, expect, it } from 'vitest';
import { createDummyDataset } from '../data/dummySeed';
import type { TripLog } from '../types/carhub';
import {
  checkOdoSanity,
  reconcileTripsWithOdo,
  sanitizeInitialOdoDataset,
} from './odoReconciliation';

describe('odoReconciliation & OdoSanityGuard', () => {
  it('allocates 100% of ΔODO proportionally across GPS trips keeping rawGpsKm and scaleFactor', () => {
    const trips: TripLog[] = [
      {
        tripId: 't1',
        vehicleId: 'v1',
        date: '2026-11-01',
        startTime: '08:00',
        endTime: '08:30',
        originLabel: 'A',
        destinationLabel: 'B',
        rawGpsKm: 10,
        adjustedOdoKm: 10,
        scaleFactor: 1,
        checkpointStartOdo: 1000,
        triggerSource: 'bt_stereo',
        isReconciled: false,
      },
      {
        tripId: 't2',
        vehicleId: 'v1',
        date: '2026-11-02',
        startTime: '09:00',
        endTime: '09:45',
        originLabel: 'B',
        destinationLabel: 'C',
        rawGpsKm: 20,
        adjustedOdoKm: 20,
        scaleFactor: 1,
        checkpointStartOdo: 1000,
        triggerSource: 'bt_stereo',
        isReconciled: false,
      },
    ];

    // ΣGPS = 30, ΔODO = 33 => scaleFactor = 1.1
    const result = reconcileTripsWithOdo({
      vehicleId: 'v1',
      lastConfirmedOdoKm: 1000,
      newConfirmedOdoKm: 1033,
      pendingTrips: trips,
    });

    expect(result.deltaOdoKm).toBe(33);
    expect(result.sumRawGpsKm).toBe(30);
    expect(result.scaleFactor).toBe(1.1);
    expect(result.reconciledTrips[0].rawGpsKm).toBe(10);
    expect(result.reconciledTrips[0].adjustedOdoKm).toBe(11);
    expect(result.reconciledTrips[1].adjustedOdoKm).toBe(22);
    const totalAdjusted = result.reconciledTrips.reduce((s, t) => s + t.adjustedOdoKm, 0);
    expect(totalAdjusted).toBe(33);
    expect(result.alerts).toHaveLength(0);
  });

  it('creates an unlogged bucket when ΣGPS === 0 and ΔODO > 0', () => {
    const result = reconcileTripsWithOdo({
      vehicleId: 'v1',
      lastConfirmedOdoKm: 5000,
      newConfirmedOdoKm: 5145,
      pendingTrips: [],
      checkpointDate: '2026-11-15',
    });

    expect(result.unloggedBucketKm).toBe(145);
    expect(result.reconciledTrips).toHaveLength(1);
    expect(result.reconciledTrips[0].triggerSource).toBe('unlogged_gap');
    expect(result.reconciledTrips[0].adjustedOdoKm).toBe(145);
  });

  it('flags decreasing ODO, >2500 km jump, and unrealistic km/L', () => {
    const dec = checkOdoSanity({ lastOdoKm: 10000, newOdoKm: 9950 });
    expect(dec.some((a) => a.code === 'DECREASING_ODO' && a.severity === 'error')).toBe(true);

    const jump = checkOdoSanity({
      lastOdoKm: 10000,
      newOdoKm: 13000,
      litersOrKwh: 30,
      powertrain: 'gasoline',
    });
    expect(jump.some((a) => a.code === 'LARGE_ODO_JUMP')).toBe(true);
    expect(jump.some((a) => a.code === 'UNREALISTIC_CONSUMPTION')).toBe(true);

    const lowEff = checkOdoSanity({
      lastOdoKm: 10000,
      newOdoKm: 10050,
      litersOrKwh: 35,
      powertrain: 'gasoline',
    });
    expect(lowEff.some((a) => a.code === 'UNREALISTIC_CONSUMPTION')).toBe(true);
  });

  it('anchors initialOdoKm on first ODO confirmation from 0 without emitting a 240k unlogged spike', () => {
    const anchor = reconcileTripsWithOdo({
      vehicleId: 'v1',
      lastConfirmedOdoKm: 0,
      newConfirmedOdoKm: 240042,
      pendingTrips: [],
    });
    expect(anchor.inferredInitialOdoKm).toBe(240042);
    expect(anchor.deltaOdoKm).toBe(0);
    expect(anchor.unloggedBucketKm).toBe(0);
    expect(anchor.alerts).toHaveLength(0);

    const showroomTrip: TripLog = {
      tripId: 't_new',
      vehicleId: 'v1',
      date: '2026-12-18',
      startTime: '08:00',
      endTime: '08:25',
      originLabel: 'Showroom',
      destinationLabel: 'Home',
      rawGpsKm: 15,
      adjustedOdoKm: 15,
      scaleFactor: 1,
      checkpointStartOdo: 0,
      triggerSource: 'bt_stereo',
      isReconciled: false,
    };
    const showroom = reconcileTripsWithOdo({
      vehicleId: 'v1',
      lastConfirmedOdoKm: 0,
      newConfirmedOdoKm: 16,
      pendingTrips: [showroomTrip],
    });
    expect(showroom.inferredInitialOdoKm).toBeUndefined();
    expect(showroom.reconciledTrips[0].adjustedOdoKm).toBe(16);
  });

  it('sanitizeInitialOdoDataset heals legacy 0 -> 240042 unlogged spike trips', () => {
    const ds = createDummyDataset();
    const yr = ds.yearArchives[2026];
    ds.yearArchives[2026] = {
      ...yr,
      vehicles: [
        {
          ...yr.vehicles[0],
          vehicleId: 'v_legacy',
          initialOdoKm: undefined,
          currentOdoKm: 240080,
        },
      ],
      fuelLogs: [],
      tripLogs: [
        {
          tripId: 'unlogged-spike',
          vehicleId: 'v_legacy',
          date: '2026-12-18',
          startTime: '00:00',
          endTime: '23:59',
          originLabel: 'Unlogged Distance Bucket',
          destinationLabel: 'Checkpoint 240,042 km',
          rawGpsKm: 0,
          adjustedOdoKm: 240042,
          scaleFactor: 1,
          checkpointStartOdo: 0,
          checkpointEndOdo: 240042,
          triggerSource: 'unlogged_gap',
          isReconciled: true,
        },
        {
          tripId: 't_real',
          vehicleId: 'v_legacy',
          date: '2026-12-18',
          startTime: '09:00',
          endTime: '09:30',
          originLabel: 'Home',
          destinationLabel: 'Work',
          rawGpsKm: 38,
          adjustedOdoKm: 38,
          scaleFactor: 1,
          checkpointStartOdo: 240042,
          checkpointEndOdo: 240080,
          triggerSource: 'bt_stereo',
          isReconciled: true,
        },
      ],
    };

    const cleaned = sanitizeInitialOdoDataset(ds);
    const fixedYr = cleaned.yearArchives[2026];
    expect(fixedYr.vehicles[0].initialOdoKm).toBe(240042);
    expect(fixedYr.tripLogs.map((t) => t.tripId)).toEqual(['t_real']);
  });
});
