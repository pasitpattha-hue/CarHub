import { describe, expect, it } from 'vitest';
import {
  calculateEvBreakeven,
  calculateTcoResaleSignal,
  evaluateTireAndBatteryAge,
} from './vehicleEconomics';
import type { MaintenanceLog } from '../types/carhub';

const log = (date: string, title: string): MaintenanceLog => ({
  maintenanceId: date + title,
  vehicleId: 'v1',
  date,
  category: 'parts_repair',
  title,
  odoKm: 50000,
  partsCost: 2500,
  laborCost: 500,
  totalCost: 3000,
  workshop: 'Test Garage',
});

describe('vehicleEconomics', () => {
  it('calculates EV switching breakeven accurately', () => {
    const res = calculateEvBreakeven({
      currentFuelBahtPerKm: 2.75,
      annualKm: 20_000,
      currentAnnualMaintenance: 12_000,
      evPriceGapThb: 200_000,
      evElectricityBahtPerKwh: 4.5,
      evEfficiencyKmPerKwh: 6.0,
      evAnnualMaintenance: 4_000,
    });
    expect(res.evBahtPerKm).toBe(0.75);
    expect(res.annualFuelSaving).toBe(40_000);
    expect(res.annualMaintenanceSaving).toBe(8_000);
    expect(res.totalAnnualSaving).toBe(48_000);
    expect(res.breakevenYears).toBe(4.17);
    expect(res.verdictTh).toContain('คุ้มเปลี่ยน EV');
  });

  it('evaluates battery and tire age alerts across ok, warning, and critical thresholds', () => {
    const alerts = evaluateTireAndBatteryAge(
      [log('2024-11-01', 'เปลี่ยนแบตเตอรี่ 12V'), log('2022-06-01', 'เปลี่ยนยาง Michelin 4 เส้น')],
      new Date('2026-12-24T00:00:00')
    );
    const bat = alerts.find((a) => a.component === 'battery')!;
    const tire = alerts.find((a) => a.component === 'tire')!;
    expect(bat.status).toBe('critical'); // 25m
    expect(tire.status).toBe('warning'); // 54m
  });

  it('classifies TCO resale timing into keep, watch, and consider_sell tiers', () => {
    expect(calculateTcoResaleSignal(20_000, 400_000).signal).toBe('keep');
    expect(calculateTcoResaleSignal(50_000, 400_000).signal).toBe('watch');
    expect(calculateTcoResaleSignal(90_000, 400_000).signal).toBe('consider_sell');
  });
});
