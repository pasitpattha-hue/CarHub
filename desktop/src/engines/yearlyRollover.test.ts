import { describe, expect, it } from 'vitest';
import { createDummyDataset } from '../data/dummySeed';
import {
  listAvailableYears,
  performYearlyRollover,
  shouldPromptYearlyRollover,
  switchActiveYear,
} from './yearlyRollover';

describe('yearlyRollover', () => {
  it('prompts rollover when calendarYear > activeYear and carries over vehicles/schedules/geofences/docs', () => {
    const ds = createDummyDataset();
    expect(shouldPromptYearlyRollover(ds, 2026)).toBe(false);
    expect(shouldPromptYearlyRollover(ds, 2027)).toBe(true);

    const rolled = performYearlyRollover(ds, 2027);
    expect(rolled.activeYear).toBe(2027);
    expect(listAvailableYears(rolled)).toEqual([2026, 2027]);

    const y2027 = rolled.yearArchives[2027];
    // Vehicles carried over with Live Estimated ODO (42510 + 18.6 + 27.9 = 42556.5)
    expect(y2027.vehicles[0].currentOdoKm).toBe(42556.5);
    expect(y2027.maintenanceSchedules.length).toBe(ds.yearArchives[2026].maintenanceSchedules.length);
    expect(y2027.geofences.length).toBe(ds.yearArchives[2026].geofences.length);
    expect(y2027.emergencyDocs.length).toBe(ds.yearArchives[2026].emergencyDocs.length);

    // Transactional logs start fresh in 2027 while 2026 archive remains intact
    expect(y2027.fuelLogs).toHaveLength(0);
    expect(y2027.tripLogs).toHaveLength(0);
    expect(y2027.maintenanceLogs).toHaveLength(0);
    expect(rolled.yearArchives[2026].fuelLogs.length).toBeGreaterThan(0);

    const switchedBack = switchActiveYear(rolled, 2026);
    expect(switchedBack.activeYear).toBe(2026);
  });
});
