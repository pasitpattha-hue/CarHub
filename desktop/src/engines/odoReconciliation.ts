import type { CarHubDataset, CarHubYearData, FuelLog, PowertrainType, TripLog, Vehicle } from '../types/carhub';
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
  inferredInitialOdoKm?: number;
}

export const MAX_NORMAL_ODO_JUMP_KM = 2500;

/**
 * Detects legacy corrupted trip buckets created when a vehicle started at 0 km
 * and was later reconciled against its actual dashboard odometer (e.g. 0 -> 240,042 km).
 */
export function isInitialOdoSpikeTrip(trip: TripLog): boolean {
  if (trip.checkpointStartOdo > 0 || trip.adjustedOdoKm <= MAX_NORMAL_ODO_JUMP_KM) {
    return false;
  }
  if (trip.triggerSource === 'unlogged_gap' || trip.scaleFactor > 5) {
    return true;
  }
  const baseKm = trip.obdDistanceKm && trip.obdDistanceKm > 0 ? trip.obdDistanceKm : trip.rawGpsKm;
  return baseKm <= 0 || trip.adjustedOdoKm / baseKm > 5;
}

/**
 * Resolves the effective Starting ODO baseline (km) for a vehicle using explicit
 * `initialOdoKm`, earliest positive fuel/trip checkpoint, or current confirmed ODO.
 */
export function resolveVehicleInitialOdoKm(
  vehicle: Vehicle,
  fuelLogs: FuelLog[] = [],
  tripLogs: TripLog[] = []
): number {
  if (vehicle.initialOdoKm !== undefined && vehicle.initialOdoKm > 0) {
    return round2(vehicle.initialOdoKm);
  }
  const vFuelOdos = fuelLogs
    .filter((f) => f.vehicleId === vehicle.vehicleId && f.odoKm > 0)
    .map((f) => f.odoKm);
  if (vFuelOdos.length > 0) {
    return round2(Math.min(...vFuelOdos));
  }
  const vTripStarts = tripLogs
    .filter((t) => t.vehicleId === vehicle.vehicleId && !isInitialOdoSpikeTrip(t) && t.checkpointStartOdo > 0)
    .map((t) => t.checkpointStartOdo);
  if (vTripStarts.length > 0) {
    return round2(Math.min(...vTripStarts));
  }
  return round2(Math.max(0, vehicle.currentOdoKm));
}

/**
 * Heals legacy `0 -> ODO` spike trips inside a CarHubYearData object, moving the
 * baseline odometer onto `vehicle.initialOdoKm` and removing/normalizing spike rows.
 */
export function sanitizeInitialOdoYearData(yearData: CarHubYearData): {
  cleaned: CarHubYearData;
  removedTripIds: string[];
} {
  const removedTripIds: string[] = [];
  const inferredInitialByVehicle = new Map<string, number>();
  const nextTrips: TripLog[] = [];

  for (const trip of yearData.tripLogs) {
    if (!isInitialOdoSpikeTrip(trip)) {
      nextTrips.push(trip);
      continue;
    }
    const baseKm = trip.obdDistanceKm && trip.obdDistanceKm > 0 ? trip.obdDistanceKm : trip.rawGpsKm;
    const endOdo = trip.checkpointEndOdo ?? trip.adjustedOdoKm;
    if (trip.triggerSource === 'unlogged_gap' || baseKm <= 0) {
      if (endOdo > 0 && !inferredInitialByVehicle.has(trip.vehicleId)) {
        inferredInitialByVehicle.set(trip.vehicleId, round2(endOdo));
      }
      removedTripIds.push(trip.tripId);
    } else {
      const fixedStart = round2(Math.max(0, endOdo - baseKm));
      if (fixedStart > 0 && !inferredInitialByVehicle.has(trip.vehicleId)) {
        inferredInitialByVehicle.set(trip.vehicleId, fixedStart);
      }
      nextTrips.push({
        ...trip,
        adjustedOdoKm: round2(baseKm),
        scaleFactor: 1,
        checkpointStartOdo: fixedStart,
        checkpointEndOdo: endOdo > 0 ? round2(endOdo) : round2(fixedStart + baseKm),
      });
    }
  }

  const nextVehicles = yearData.vehicles.map((v) => {
    const inferred = inferredInitialByVehicle.get(v.vehicleId);
    if (v.initialOdoKm !== undefined && v.initialOdoKm > 0) return v;
    if (inferred !== undefined && inferred > 0) {
      return { ...v, initialOdoKm: inferred };
    }
    const resolved = resolveVehicleInitialOdoKm(v, yearData.fuelLogs, nextTrips);
    return resolved > 0 ? { ...v, initialOdoKm: resolved } : v;
  });

  return {
    cleaned: {
      ...yearData,
      vehicles: nextVehicles,
      tripLogs: nextTrips,
    },
    removedTripIds,
  };
}

export function sanitizeInitialOdoDataset(dataset: CarHubDataset): CarHubDataset {
  let changed = false;
  const nextArchives: Record<number, CarHubYearData> = {};
  for (const [yrStr, yrData] of Object.entries(dataset.yearArchives)) {
    const yr = Number(yrStr);
    const { cleaned, removedTripIds } = sanitizeInitialOdoYearData(yrData);
    if (removedTripIds.length > 0 || cleaned !== yrData) {
      changed = true;
    }
    nextArchives[yr] = cleaned;
  }
  return changed ? { ...dataset, yearArchives: nextArchives } : dataset;
}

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
  const targetTrips = pendingTrips.filter((t) => t.vehicleId === vehicleId);
  const sumRawGpsKm = round2(targetTrips.reduce((s, t) => s + Math.max(0, t.rawGpsKm), 0));
  const cleanNewOdo = round2(newConfirmedOdoKm);

  // If starting ODO was 0 / unanchored, treat first dashboard ODO confirmation as Starting ODO baseline.
  if (lastConfirmedOdoKm <= 0 && cleanNewOdo > 0) {
    if (sumRawGpsKm <= 0) {
      return {
        deltaOdoKm: 0,
        sumRawGpsKm: 0,
        scaleFactor: 1,
        unloggedBucketKm: 0,
        reconciledTrips: targetTrips,
        alerts: [],
        inferredInitialOdoKm: cleanNewOdo,
      };
    }
    const isUnanchoredExistingCar =
      cleanNewOdo - sumRawGpsKm > MAX_NORMAL_ODO_JUMP_KM ||
      (cleanNewOdo > 100 && cleanNewOdo / sumRawGpsKm > 3);
    if (isUnanchoredExistingCar) {
      const inferredStart = round2(Math.max(0, cleanNewOdo - sumRawGpsKm));
      let running = inferredStart;
      const rebased = targetTrips.map((trip, idx) => {
        const g = round2(Math.max(0, trip.rawGpsKm));
        const startOdo = running;
        const endOdo = idx === targetTrips.length - 1 ? cleanNewOdo : round2(startOdo + g);
        running = endOdo;
        return {
          ...trip,
          adjustedOdoKm: g,
          scaleFactor: 1,
          checkpointStartOdo: startOdo,
          checkpointEndOdo: endOdo,
          isReconciled: true,
        };
      });
      return {
        deltaOdoKm: sumRawGpsKm,
        sumRawGpsKm,
        scaleFactor: 1,
        unloggedBucketKm: 0,
        reconciledTrips: rebased,
        alerts: [],
        inferredInitialOdoKm: inferredStart,
      };
    }
  }

  const deltaOdoKm = round2(newConfirmedOdoKm - lastConfirmedOdoKm);
  const baseAlerts = checkOdoSanity({
    lastOdoKm: lastConfirmedOdoKm,
    newOdoKm: newConfirmedOdoKm,
  });

  if (deltaOdoKm <= 0) {
    return {
      deltaOdoKm,
      sumRawGpsKm,
      scaleFactor: 0,
      unloggedBucketKm: 0,
      reconciledTrips: pendingTrips,
      alerts: baseAlerts,
    };
  }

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
