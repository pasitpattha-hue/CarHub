import type { PowertrainType, TripLog } from '../types/carhub';
import { round2 } from '../utils/formatters';

export type SanityAlertCode =
  | 'DECREASING_ODO'
  | 'LARGE_ODO_JUMP'
  | 'UNREALISTIC_CONSUMPTION'
  | 'SCALE_FACTOR_DRIFT';

export interface SanityGuardAlert {
  code: SanityAlertCode;
  severity: 'error' | 'warning';
  messageEn: string;
  messageTh: string;
}

export interface OdoReconciliationResult {
  deltaOdoKm: number;
  sumRawGpsKm: number;
  scaleFactor: number;
  unloggedBucketKm: number;
  reconciledTrips: TripLog[];
  alerts: SanityGuardAlert[];
}

export const MAX_NORMAL_ODO_JUMP_KM = 2500;

/**
 * Checks ODO progression and fuel efficiency for physical plausibility.
 */
export function checkOdoSanity(params: {
  lastOdoKm: number;
  newOdoKm: number;
  litersOrKwh?: number;
  powertrain?: PowertrainType;
  scaleFactor?: number;
}): SanityGuardAlert[] {
  const alerts: SanityGuardAlert[] = [];
  const delta = round2(params.newOdoKm - params.lastOdoKm);

  if (delta < 0) {
    alerts.push({
      code: 'DECREASING_ODO',
      severity: 'error',
      messageEn: `Odometer decreased from ${params.lastOdoKm} km to ${params.newOdoKm} km (Δ ${delta} km).`,
      messageTh: `เลขไมล์ลดลงจาก ${params.lastOdoKm.toLocaleString()} กม. เป็น ${params.newOdoKm.toLocaleString()} กม. (${delta} กม.)`,
    });
    return alerts;
  }

  if (delta > MAX_NORMAL_ODO_JUMP_KM) {
    alerts.push({
      code: 'LARGE_ODO_JUMP',
      severity: 'warning',
      messageEn: `Odometer jumped by ${delta} km (>${MAX_NORMAL_ODO_JUMP_KM} km in one interval).`,
      messageTh: `เลขไมล์กระโดดผิดปกติ +${delta.toLocaleString()} กม. (เกิน ${MAX_NORMAL_ODO_JUMP_KM.toLocaleString()} กม.)`,
    });
  }

  if (params.litersOrKwh && params.litersOrKwh > 0 && delta > 0) {
    const efficiency = delta / params.litersOrKwh;
    if (params.powertrain === 'ev') {
      if (efficiency > 15 || efficiency < 1.5) {
        alerts.push({
          code: 'UNREALISTIC_CONSUMPTION',
          severity: 'warning',
          messageEn: `Unrealistic EV efficiency ${round2(efficiency)} km/kWh (expected 1.5–15 km/kWh).`,
          messageTh: `อัตราสิ้นเปลือง EV ผิดปกติ ${round2(efficiency)} กม./kWh (ปกติ 1.5–15 กม./kWh)`,
        });
      }
    } else if (efficiency > 40 || efficiency < 3) {
      alerts.push({
        code: 'UNREALISTIC_CONSUMPTION',
        severity: 'warning',
        messageEn: `Unrealistic fuel efficiency ${round2(efficiency)} km/L (expected 3–40 km/L).`,
        messageTh: `อัตราสิ้นเปลืองผิดปกติ ${round2(efficiency)} กม./ลิตร (ปกติ 3–40 กม./ลิตร)`,
      });
    }
  }

  if (
    params.scaleFactor !== undefined &&
    params.scaleFactor > 0 &&
    (params.scaleFactor < 0.7 || params.scaleFactor > 1.35)
  ) {
    alerts.push({
      code: 'SCALE_FACTOR_DRIFT',
      severity: 'warning',
      messageEn: `GPS vs ODO scaleFactor (${round2(params.scaleFactor)}) drifted outside 0.70–1.35.`,
      messageTh: `ค่าปรับสเกล GPS/ODO (${round2(params.scaleFactor)}) เบี่ยงเบนเกินช่วง 0.70–1.35`,
    });
  }

  return alerts;
}

/**
 * 100% proportional allocation: d_i = g_i * (ΔODO / ΣGPS)
 * Keeps rawGpsKm & scaleFactor intact; allocates residual 0.01 km rounding to the final trip
 * so the sum of adjustedOdoKm equals ΔODO exactly. If ΣGPS === 0, emits an unlogged bucket.
 */
export function reconcileTripsWithOdo(params: {
  vehicleId: string;
  lastConfirmedOdoKm: number;
  newConfirmedOdoKm: number;
  pendingTrips: TripLog[];
  checkpointDate?: string;
}): OdoReconciliationResult {
  const { vehicleId, lastConfirmedOdoKm, newConfirmedOdoKm, pendingTrips } = params;
  const deltaOdoKm = round2(newConfirmedOdoKm - lastConfirmedOdoKm);
  const baseAlerts = checkOdoSanity({
    lastOdoKm: lastConfirmedOdoKm,
    newOdoKm: newConfirmedOdoKm,
  });

  if (deltaOdoKm <= 0) {
    return {
      deltaOdoKm,
      sumRawGpsKm: round2(pendingTrips.reduce((s, t) => s + Math.max(0, t.rawGpsKm), 0)),
      scaleFactor: 0,
      unloggedBucketKm: 0,
      reconciledTrips: pendingTrips,
      alerts: baseAlerts,
    };
  }

  const targetTrips = pendingTrips.filter((t) => t.vehicleId === vehicleId);
  const sumRawGpsKm = round2(targetTrips.reduce((s, t) => s + Math.max(0, t.rawGpsKm), 0));

  if (sumRawGpsKm <= 0) {
    const unloggedTrip: TripLog = {
      tripId: `unlogged-${vehicleId}-${newConfirmedOdoKm}`,
      vehicleId,
      date: params.checkpointDate || new Date().toISOString().slice(0, 10),
      startTime: '00:00',
      endTime: '23:59',
      originLabel: 'Unlogged Distance Bucket',
      destinationLabel: `Checkpoint ${newConfirmedOdoKm.toLocaleString()} km`,
      rawGpsKm: 0,
      adjustedOdoKm: deltaOdoKm,
      scaleFactor: 1,
      checkpointStartOdo: lastConfirmedOdoKm,
      checkpointEndOdo: newConfirmedOdoKm,
      triggerSource: 'unlogged_gap',
      isReconciled: true,
    };

    return {
      deltaOdoKm,
      sumRawGpsKm: 0,
      scaleFactor: 1,
      unloggedBucketKm: deltaOdoKm,
      reconciledTrips: [...targetTrips, unloggedTrip],
      alerts: baseAlerts,
    };
  }

  const scaleFactor = Number((deltaOdoKm / sumRawGpsKm).toFixed(4));
  let runningTotal = 0;

  const reconciledTrips = targetTrips.map((trip, idx) => {
    const isLast = idx === targetTrips.length - 1;
    const allocated = isLast
      ? round2(deltaOdoKm - runningTotal)
      : round2(Math.max(0, trip.rawGpsKm) * (deltaOdoKm / sumRawGpsKm));
    runningTotal = round2(runningTotal + allocated);

    return {
      ...trip,
      adjustedOdoKm: allocated,
      scaleFactor,
      checkpointStartOdo: lastConfirmedOdoKm,
      checkpointEndOdo: newConfirmedOdoKm,
      isReconciled: true,
    };
  });

  const driftAlerts = checkOdoSanity({
    lastOdoKm: lastConfirmedOdoKm,
    newOdoKm: newConfirmedOdoKm,
    scaleFactor,
  });

  return {
    deltaOdoKm,
    sumRawGpsKm,
    scaleFactor,
    unloggedBucketKm: 0,
    reconciledTrips,
    alerts: driftAlerts,
  };
}
