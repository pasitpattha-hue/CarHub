import type { CarHubDataset, CarHubYearData } from '../types/carhub';
import { computeLiveEstimatedOdo } from './maintenanceForecast';

export function shouldPromptYearlyRollover(
  dataset: CarHubDataset,
  calendarYear: number = new Date().getFullYear()
): boolean {
  if (calendarYear <= dataset.activeYear) return false;
  if (dataset.dismissedRolloverPromptYear === calendarYear) return false;
  return !dataset.yearArchives[calendarYear];
}

/**
 * Carries over Vehicles (with latest Live ODO), MaintenanceSchedules, Geofences, and EmergencyDocs
 * from sourceYear to targetYear while starting fresh transactional logs for the new year.
 */
export function performYearlyRollover(
  dataset: CarHubDataset,
  targetYear: number
): CarHubDataset {
  const sourceYear = dataset.activeYear;
  const sourceData = dataset.yearArchives[sourceYear];

  if (!sourceData) {
    throw new Error(`Source year ${sourceYear} archive not found for rollover.`);
  }

  if (dataset.yearArchives[targetYear]) {
    return {
      ...dataset,
      activeYear: targetYear,
    };
  }

  const carriedVehicles = sourceData.vehicles.map((v) => {
    const liveOdo = computeLiveEstimatedOdo(v.currentOdoKm, sourceData.tripLogs, v.vehicleId);
    return {
      ...v,
      initialOdoKm: Math.max(v.currentOdoKm, liveOdo),
      currentOdoKm: Math.max(v.currentOdoKm, liveOdo),
    };
  });

  const carriedSchedules = sourceData.maintenanceSchedules.map((s) => ({ ...s }));
  const carriedGeofences = sourceData.geofences.map((g) => ({ ...g }));
  const carriedEmergencyDocs = sourceData.emergencyDocs.map((d) => ({ ...d }));

  const nextYearData: CarHubYearData = {
    year: targetYear,
    vehicles: carriedVehicles,
    fuelLogs: [],
    tripLogs: [],
    obdTelemetry: [],
    dtcLogs: sourceData.dtcLogs
      .filter((d) => d.status === 'active')
      .map((d) => ({ ...d })),
    maintenanceSchedules: carriedSchedules,
    maintenanceLogs: [],
    parkingLogs: [],
    tollsOther: [],
    emergencyDocs: carriedEmergencyDocs,
    geofences: carriedGeofences,
  };

  return {
    ...dataset,
    activeYear: targetYear,
    yearArchives: {
      ...dataset.yearArchives,
      [targetYear]: nextYearData,
    },
    dismissedRolloverPromptYear: undefined,
  };
}

export function switchActiveYear(dataset: CarHubDataset, year: number): CarHubDataset {
  if (!dataset.yearArchives[year]) return dataset;
  return {
    ...dataset,
    activeYear: year,
  };
}

export function listAvailableYears(dataset: CarHubDataset): number[] {
  return Object.keys(dataset.yearArchives)
    .map((y) => Number(y))
    .filter((y) => Number.isFinite(y))
    .sort((a, b) => a - b);
}
