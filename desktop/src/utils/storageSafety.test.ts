import { afterEach, describe, expect, it, vi } from 'vitest';
import { createDummyDataset } from '../data/dummySeed';
import { compactDatasetForStorage, persistDatasetSafely } from './storageSafety';

describe('storageSafety local-first scaling', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('compactDatasetForStorage caps high-frequency obdTelemetry while preserving core logs', () => {
    const dataset = createDummyDataset();
    const year = dataset.activeYear;
    const baseArchive = dataset.yearArchives[year];

    const syntheticObd = Array.from({ length: 620 }, (_, idx) => ({
      ...baseArchive.obdTelemetry[0],
      obdId: `obd_sample_${idx}`,
      timestamp: `2026-12-17T00:00:${String(idx % 60).padStart(2, '0')}Z`,
    }));

    const bloated = {
      ...dataset,
      yearArchives: {
        ...dataset.yearArchives,
        [year]: {
          ...baseArchive,
          obdTelemetry: syntheticObd,
        },
      },
    };

    const compacted = compactDatasetForStorage(bloated, 500);
    expect(compacted.yearArchives[year].obdTelemetry).toHaveLength(500);
    expect(compacted.yearArchives[year].vehicles).toEqual(baseArchive.vehicles);
    expect(compacted.yearArchives[year].fuelLogs).toEqual(baseArchive.fuelLogs);
    expect(compacted.yearArchives[year].tripLogs).toEqual(baseArchive.tripLogs);
    expect(compacted.yearArchives[year].maintenanceLogs).toEqual(baseArchive.maintenanceLogs);
  });

  it('persistDatasetSafely falls back cleanly when localStorage throws QuotaExceededError', () => {
    const dataset = createDummyDataset();
    const setItem = vi
      .fn()
      .mockImplementationOnce(() => {
        throw new Error('QuotaExceededError');
      })
      .mockImplementationOnce(() => undefined);

    vi.stubGlobal('localStorage', {
      getItem: vi.fn(),
      setItem,
      removeItem: vi.fn(),
    });

    const result = persistDatasetSafely('carhub_test_key', dataset, 500);
    expect(result.ok).toBe(true);
    expect(setItem).toHaveBeenCalledTimes(2);
  });
});
