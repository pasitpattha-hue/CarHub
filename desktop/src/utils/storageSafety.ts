import type { CarHubDataset, CarHubYearData } from '../types/carhub';

/**
 * Caps high-frequency `obdTelemetry` samples per year archive so local-first Desktop
 * persistence stays well within WebView/Electron `localStorage` (~5–10 MB) limits even
 * after years of driving, while preserving 100% of vehicles, fuel, trips, maintenance,
 * parking, tolls, emergency documents, and geofences.
 */
export function compactDatasetForStorage(
  dataset: CarHubDataset,
  maxObdPerYear = 500
): CarHubDataset {
  const cap = Math.max(0, Math.floor(maxObdPerYear));
  let changed = false;
  const nextArchives: Record<number, CarHubYearData> = {};

  for (const [yearKey, archive] of Object.entries(dataset.yearArchives)) {
    const yearNum = Number(yearKey);
    if (!archive) continue;
    if (archive.obdTelemetry.length > cap) {
      changed = true;
      nextArchives[yearNum] = {
        ...archive,
        obdTelemetry: cap === 0 ? [] : archive.obdTelemetry.slice(0, cap),
      };
    } else {
      nextArchives[yearNum] = archive;
    }
  }

  return changed ? { ...dataset, yearArchives: nextArchives } : dataset;
}

export function persistDatasetSafely(
  storageKey: string,
  dataset: CarHubDataset,
  maxObdPerYear = 500
): { ok: boolean; compacted: boolean } {
  if (typeof localStorage === 'undefined') {
    return { ok: false, compacted: false };
  }

  const tiers = [maxObdPerYear, Math.min(100, maxObdPerYear), 0];
  for (let i = 0; i < tiers.length; i += 1) {
    const candidate = compactDatasetForStorage(dataset, tiers[i]);
    try {
      localStorage.setItem(storageKey, JSON.stringify(candidate));
      return { ok: true, compacted: candidate !== dataset };
    } catch {
      // Retry with tighter OBD sample retention on QuotaExceededError
    }
  }
  return { ok: false, compacted: true };
}
