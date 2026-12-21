import { describe, expect, it } from 'vitest';
import type { FuelLog, Vehicle } from '../types/carhub';
import {
  calculateFuelConsumption,
  computeCalibrationRatio,
  percentToTicks,
  snapTickHalf,
  snapTickStep,
  ticksToLiters,
} from './fuelConsumption';

const demoGasVehicle: Vehicle = {
  vehicleId: 'v-gas',
  name: 'Demo Sedan',
  makeModel: 'Sedan 1.8',
  year: 2023,
  plateNumber: '1กข-1234',
  powertrain: 'gasoline',
  tankCapacityLiters: 48,
  gaugeTotalTicks: 8,
  currentOdoKm: 20000,
  calibrationFactor: 1,
  frontPsiTarget: 33,
  rearPsiTarget: 32,
  btDeviceName: 'CAR-DEMO',
  obdDeviceAddress: '00:11:22:33:44:55',
  obdProtocol: 'mock',
};

const demoEvVehicle: Vehicle = {
  ...demoGasVehicle,
  vehicleId: 'v-ev',
  name: 'Demo EV',
  powertrain: 'ev',
  tankCapacityLiters: 0,
  batteryCapacityKwh: 60,
};

describe('fuelConsumption', () => {
  it('snaps fuel gauge ticks to 0.5 step and converts ticks to liters', () => {
    expect(snapTickHalf(3.3, 8)).toBe(3.5);
    expect(snapTickHalf(9.2, 8)).toBe(8);
    expect(ticksToLiters(4, 48, 8)).toBe(24);
    expect(ticksToLiters(2.5, 48, 8)).toBe(15);
    expect(percentToTicks(50, 8)).toBe(4);
    expect(percentToTicks(44, 8)).toBe(3.5);
  });

  it('snaps digital whole-tick gauges to whole integers when half ticks are disabled', () => {
    expect(snapTickStep(3.3, 8, false)).toBe(3);
    expect(snapTickStep(3.6, 8, false)).toBe(4);
    expect(snapTickStep(9.2, 8, false)).toBe(8);
    expect(percentToTicks(44, 8, false)).toBe(4);
    expect(ticksToLiters(3.3, 48, 8, 1, false)).toBe(18);
  });

  it('computes calibration ratio from actual liters vs tick delta', () => {
    // 2 to 8 ticks = 6/8 * 48 = 36L theoretical; actual 39.6L => ratio 1.1
    expect(computeCalibrationRatio(39.6, 2, 8, 48, 8)).toBe(1.1);
  });

  it('calculates full-tank and partial 0.5-tick segments accurately', () => {
    const logs: FuelLog[] = [
      {
        fuelLogId: 'f1',
        vehicleId: 'v-gas',
        date: '2026-10-01',
        odoKm: 10000,
        liters: 36,
        pricePerUnit: 38,
        totalCost: 1368,
        isFullTank: true,
        ticksBefore: 2,
        ticksAfter: 8,
        station: 'Demo A',
        fuelGrade: 'G95',
      },
      {
        fuelLogId: 'f2',
        vehicleId: 'v-gas',
        date: '2026-10-10',
        odoKm: 10300,
        liters: 15,
        pricePerUnit: 38,
        totalCost: 570,
        isFullTank: false,
        ticksBefore: 4.5, // dropped 3.5 ticks = 21L
        ticksAfter: 7,
        station: 'Demo B',
        fuelGrade: 'G95',
      },
      {
        fuelLogId: 'f3',
        vehicleId: 'v-gas',
        date: '2026-10-20',
        odoKm: 10660,
        liters: 29, // total chain since f1 = 15 + 29 = 44L over 660 km => 15.00 km/L
        pricePerUnit: 38,
        totalCost: 1102,
        isFullTank: true,
        ticksBefore: 2,
        ticksAfter: 8,
        station: 'Demo C',
        fuelGrade: 'G95',
      },
    ];

    const stats = calculateFuelConsumption(logs, demoGasVehicle);
    expect(stats.totalDistanceKm).toBe(660);
    expect(stats.totalUnitsConsumed).toBe(44);
    expect(stats.avgKmPerUnit).toBe(15);
    expect(stats.segments[1].method).toBe('ticks_partial');
    expect(stats.segments[1].estimatedConsumedUnits).toBe(21);
    expect(stats.segments[2].method).toBe('full_to_full');
    expect(stats.segments[2].kmPerUnit).toBe(15);
  });

  it('supports EV kWh charging logs', () => {
    const evLogs: FuelLog[] = [
      {
        fuelLogId: 'e1',
        vehicleId: 'v-ev',
        date: '2026-11-01',
        odoKm: 5000,
        liters: 0,
        energyKwh: 30,
        pricePerUnit: 7.5,
        totalCost: 225,
        isFullTank: true,
        ticksBefore: 3,
        ticksAfter: 9,
        station: 'EV A',
        fuelGrade: 'DC',
      },
      {
        fuelLogId: 'e2',
        vehicleId: 'v-ev',
        date: '2026-11-08',
        odoKm: 5280,
        liters: 0,
        energyKwh: 40,
        pricePerUnit: 7.5,
        totalCost: 300,
        isFullTank: true,
        ticksBefore: 2,
        ticksAfter: 10,
        station: 'EV B',
        fuelGrade: 'DC',
      },
    ];

    const stats = calculateFuelConsumption(evLogs, demoEvVehicle);
    expect(stats.totalDistanceKm).toBe(280);
    expect(stats.segments[1].method).toBe('ev_charge');
    expect(stats.segments[1].kmPerUnit).toBe(7); // 280 / 40 kWh
    expect(stats.segments[1].bahtPerKm).toBe(1.07);
  });
});
