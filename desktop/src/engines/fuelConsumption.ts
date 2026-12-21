import type { FuelLog, Vehicle } from '../types/carhub';
import { round2, roundMoney } from '../utils/formatters';

export interface FuelSegmentMetric {
  fuelLogId: string;
  date: string;
  odoKm: number;
  distanceKm: number;
  estimatedConsumedUnits: number; // liters for ICE/Hybrid, kWh for EV
  kmPerUnit: number; // km/L or km/kWh
  litersPer100Km: number; // L/100km or kWh/100km
  bahtPerKm: number;
  method: 'full_to_full' | 'ticks_partial' | 'ev_charge' | 'initial';
  calibrationRatio?: number;
}

export interface FuelSummaryStats {
  totalDistanceKm: number;
  totalUnitsConsumed: number;
  totalFuelCost: number;
  avgKmPerUnit: number;
  avgBahtPerKm: number;
  recommendedCalibrationFactor: number;
  segments: FuelSegmentMetric[];
}

export function snapTickStep(
  ticks: number,
  maxTicks: number,
  allowHalfTicks = true
): number {
  const clamped = Math.max(0, Math.min(maxTicks, Number.isFinite(ticks) ? ticks : 0));
  return allowHalfTicks ? Math.round(clamped * 2) / 2 : Math.round(clamped);
}

export function snapTickHalf(ticks: number, maxTicks: number): number {
  return snapTickStep(ticks, maxTicks, true);
}

export function ticksToLiters(
  ticks: number,
  tankCapacityLiters: number,
  gaugeTotalTicks: number,
  calibrationFactor = 1,
  allowHalfTicks = true
): number {
  if (gaugeTotalTicks <= 0 || tankCapacityLiters <= 0) return 0;
  const snapped = snapTickStep(ticks, gaugeTotalTicks, allowHalfTicks);
  return round2((snapped / gaugeTotalTicks) * tankCapacityLiters * calibrationFactor);
}

export function percentToTicks(
  percent: number,
  gaugeTotalTicks: number,
  allowHalfTicks = true
): number {
  if (gaugeTotalTicks <= 0) return 0;
  const clampedPct = Math.max(0, Math.min(100, Number.isFinite(percent) ? percent : 0));
  return snapTickStep((clampedPct / 100) * gaugeTotalTicks, gaugeTotalTicks, allowHalfTicks);
}

export function computeCalibrationRatio(
  actualLitersAdded: number,
  ticksBefore: number,
  ticksAfter: number,
  tankCapacityLiters: number,
  gaugeTotalTicks: number
): number | undefined {
  if (actualLitersAdded <= 0 || tankCapacityLiters <= 0 || gaugeTotalTicks <= 0) {
    return undefined;
  }
  const tickDelta = snapTickHalf(ticksAfter, gaugeTotalTicks) - snapTickHalf(ticksBefore, gaugeTotalTicks);
  if (tickDelta <= 0.25) return undefined;
  const theoreticalLiters = (tickDelta / gaugeTotalTicks) * tankCapacityLiters;
  if (theoreticalLiters <= 0) return undefined;
  const ratio = actualLitersAdded / theoreticalLiters;
  // Clamp unreasonable noise outside 0.5..1.6
  if (ratio < 0.5 || ratio > 1.6) return undefined;
  return round2(ratio);
}

/**
 * Computes full-tank, partial fill-up (0.5-step ticks), and EV kWh consumption metrics.
 */
export function calculateFuelConsumption(
  logs: FuelLog[],
  vehicle: Vehicle
): FuelSummaryStats {
  const sorted = [...logs]
    .filter((l) => l.vehicleId === vehicle.vehicleId)
    .sort((a, b) => a.odoKm - b.odoKm || a.date.localeCompare(b.date));

  if (sorted.length === 0) {
    return {
      totalDistanceKm: 0,
      totalUnitsConsumed: 0,
      totalFuelCost: 0,
      avgKmPerUnit: 0,
      avgBahtPerKm: 0,
      recommendedCalibrationFactor: vehicle.calibrationFactor || 1,
      segments: [],
    };
  }

  const isEv = vehicle.powertrain === 'ev';
  const totalTicks = vehicle.gaugeTotalTicks > 0 ? vehicle.gaugeTotalTicks : 8;
  const capacity = isEv
    ? vehicle.batteryCapacityKwh || vehicle.tankCapacityLiters || 60
    : vehicle.tankCapacityLiters || 45;
  const calFactor = vehicle.calibrationFactor > 0 ? vehicle.calibrationFactor : 1;

  const segments: FuelSegmentMetric[] = [];
  const calibrationSamples: number[] = [];

  let pendingFullChainLiters = 0;
  let pendingFullChainCost = 0;
  let lastFullOdo: number | null = sorted[0].isFullTank ? sorted[0].odoKm : null;

  for (let i = 0; i < sorted.length; i++) {
    const curr = sorted[i];
    const unitsAdded = isEv ? curr.energyKwh ?? curr.liters : curr.liters;
    const cal = !isEv
      ? computeCalibrationRatio(
          unitsAdded,
          curr.ticksBefore,
          curr.isFullTank ? totalTicks : curr.ticksAfter,
          capacity,
          totalTicks
        )
      : undefined;
    if (cal !== undefined) {
      calibrationSamples.push(cal);
    }

    if (i === 0) {
      segments.push({
        fuelLogId: curr.fuelLogId,
        date: curr.date,
        odoKm: curr.odoKm,
        distanceKm: 0,
        estimatedConsumedUnits: 0,
        kmPerUnit: 0,
        litersPer100Km: 0,
        bahtPerKm: 0,
        method: 'initial',
        calibrationRatio: cal,
      });
      continue;
    }

    const prev = sorted[i - 1];
    const deltaKm = Math.max(0, round2(curr.odoKm - prev.odoKm));

    if (prev.odoKm <= 0 && deltaKm > 2500) {
      pendingFullChainLiters = 0;
      pendingFullChainCost = 0;
      lastFullOdo = curr.isFullTank ? curr.odoKm : null;
      segments.push({
        fuelLogId: curr.fuelLogId,
        date: curr.date,
        odoKm: curr.odoKm,
        distanceKm: 0,
        estimatedConsumedUnits: round2(unitsAdded),
        kmPerUnit: 0,
        litersPer100Km: 0,
        bahtPerKm: 0,
        method: 'initial',
        calibrationRatio: cal,
      });
      continue;
    }

    if (curr.missedPrevious) {
      pendingFullChainLiters = 0;
      pendingFullChainCost = 0;
      lastFullOdo = curr.isFullTank ? curr.odoKm : null;
      segments.push({
        fuelLogId: curr.fuelLogId,
        date: curr.date,
        odoKm: curr.odoKm,
        distanceKm: deltaKm,
        estimatedConsumedUnits: round2(unitsAdded),
        kmPerUnit: 0,
        litersPer100Km: 0,
        bahtPerKm: 0,
        method: 'initial',
        calibrationRatio: cal,
      });
      continue;
    }

    if (isEv) {
      const kwh = Math.max(0, unitsAdded);
      const kmPerKwh = kwh > 0 && deltaKm > 0 ? round2(deltaKm / kwh) : 0;
      const kwhPer100 = deltaKm > 0 && kwh > 0 ? round2((kwh / deltaKm) * 100) : 0;
      const bahtPerKm = deltaKm > 0 ? roundMoney(curr.totalCost / deltaKm) : 0;
      segments.push({
        fuelLogId: curr.fuelLogId,
        date: curr.date,
        odoKm: curr.odoKm,
        distanceKm: deltaKm,
        estimatedConsumedUnits: round2(kwh),
        kmPerUnit: kmPerKwh,
        litersPer100Km: kwhPer100,
        bahtPerKm,
        method: 'ev_charge',
      });
      continue;
    }

    if (curr.isFullTank && lastFullOdo !== null) {
      const chainKm = Math.max(0, round2(curr.odoKm - lastFullOdo));
      const chainLiters = round2(pendingFullChainLiters + unitsAdded);
      const chainCost = roundMoney(pendingFullChainCost + curr.totalCost);

      const kmPerL = chainLiters > 0 && chainKm > 0 ? round2(chainKm / chainLiters) : 0;
      const lPer100 = chainKm > 0 && chainLiters > 0 ? round2((chainLiters / chainKm) * 100) : 0;
      const bahtPerKm = chainKm > 0 ? roundMoney(chainCost / chainKm) : 0;

      segments.push({
        fuelLogId: curr.fuelLogId,
        date: curr.date,
        odoKm: curr.odoKm,
        distanceKm: deltaKm,
        estimatedConsumedUnits: round2(unitsAdded),
        kmPerUnit: kmPerL,
        litersPer100Km: lPer100,
        bahtPerKm,
        method: 'full_to_full',
        calibrationRatio: cal,
      });

      pendingFullChainLiters = 0;
      pendingFullChainCost = 0;
      lastFullOdo = curr.odoKm;
    } else {
      // Partial fill-up using fuel gauge ticksBefore / ticksAfter (0.5 step)
      const prevEndTicks = prev.isFullTank ? totalTicks : prev.ticksAfter;
      const prevEndLiters = ticksToLiters(prevEndTicks, capacity, totalTicks, calFactor);
      const currBeforeLiters = ticksToLiters(curr.ticksBefore, capacity, totalTicks, calFactor);
      const currEndTicks = curr.isFullTank ? totalTicks : curr.ticksAfter;
      const currEndLiters = ticksToLiters(currEndTicks, capacity, totalTicks, calFactor);

      // Primary estimate from gauge drop between prevEnd and currBefore; fallback to tank balance
      const dropFromGauge = prevEndLiters - currBeforeLiters;
      const balanceLiters = prevEndLiters + unitsAdded - currEndLiters;
      const consumed = round2(
        Math.max(0.1, dropFromGauge > 0.25 ? dropFromGauge : balanceLiters > 0.25 ? balanceLiters : unitsAdded)
      );

      if (lastFullOdo !== null) {
        pendingFullChainLiters = round2(pendingFullChainLiters + unitsAdded);
        pendingFullChainCost = roundMoney(pendingFullChainCost + curr.totalCost);
      }
      if (curr.isFullTank) {
        lastFullOdo = curr.odoKm;
        pendingFullChainLiters = 0;
        pendingFullChainCost = 0;
      }

      const kmPerL = consumed > 0 && deltaKm > 0 ? round2(deltaKm / consumed) : 0;
      const lPer100 = deltaKm > 0 && consumed > 0 ? round2((consumed / deltaKm) * 100) : 0;
      const bahtPerKm = deltaKm > 0 ? roundMoney(curr.totalCost / deltaKm) : 0;

      segments.push({
        fuelLogId: curr.fuelLogId,
        date: curr.date,
        odoKm: curr.odoKm,
        distanceKm: deltaKm,
        estimatedConsumedUnits: consumed,
        kmPerUnit: kmPerL,
        litersPer100Km: lPer100,
        bahtPerKm,
        method: 'ticks_partial',
        calibrationRatio: cal,
      });
    }
  }

  const positiveLogs = sorted.filter((l) => l.odoKm > 0);
  const validDistance =
    positiveLogs.length >= 2
      ? Math.max(0, round2(positiveLogs[positiveLogs.length - 1].odoKm - positiveLogs[0].odoKm))
      : 0;
  // Total fuel used from index after initial baseline tank fill
  const baselineIndex = sorted.findIndex((l) => l.odoKm > 0);
  const consumeStartIdx = baselineIndex >= 0 ? baselineIndex + 1 : 1;
  const unitsAfterFirst = sorted
    .slice(consumeStartIdx)
    .reduce((acc, row) => acc + (isEv ? row.energyKwh ?? row.liters : row.liters), 0);
  const costAfterFirst = sorted.slice(consumeStartIdx).reduce((acc, row) => acc + row.totalCost, 0);

  const recommendedCal =
    calibrationSamples.length > 0
      ? round2(calibrationSamples.reduce((a, b) => a + b, 0) / calibrationSamples.length)
      : calFactor;

  return {
    totalDistanceKm: validDistance,
    totalUnitsConsumed: round2(unitsAfterFirst),
    totalFuelCost: roundMoney(costAfterFirst),
    avgKmPerUnit: unitsAfterFirst > 0 && validDistance > 0 ? round2(validDistance / unitsAfterFirst) : 0,
    avgBahtPerKm: validDistance > 0 ? roundMoney(costAfterFirst / validDistance) : 0,
    recommendedCalibrationFactor: recommendedCal,
    segments,
  };
}
