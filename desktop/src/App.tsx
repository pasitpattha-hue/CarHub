import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Header } from './components/Header';
import { ToastContainer } from './components/ToastContainer';
import { AddFuelModal } from './components/modals/AddFuelModal';
import { FuelioImportModal } from './components/modals/FuelioImportModal';
import { SettingsModal } from './components/modals/SettingsModal';
import { FuelView } from './components/views/FuelView';
import { MaintenanceView } from './components/views/MaintenanceView';
import { ObdView } from './components/views/ObdView';
import { OverviewView } from './components/views/OverviewView';
import { ParkingEmergencyView } from './components/views/ParkingEmergencyView';
import { TripsView } from './components/views/TripsView';
import { createDummyDataset } from './data/dummySeed';
import type { FuelioImportPreview } from './engines/fuelioImporter';
import {
  listAvailableYears,
  performYearlyRollover,
  shouldPromptYearlyRollover,
  switchActiveYear,
} from './engines/yearlyRollover';
import type {
  CarHubDataset,
  CarHubYearData,
  DtcLog,
  FuelLog,
  MaintenanceLog,
  MaintenanceSchedule,
  ObdTelemetry,
  ToastItem,
  ToastType,
  TripLog,
  WorkspaceView,
} from './types/carhub';
import { DEFAULT_GAS_URL, DEFAULT_SPREADSHEET_ID, STORAGE_KEYS } from './utils/constants';

function loadInitialDataset(): CarHubDataset {
  try {
    const raw = localStorage.getItem(STORAGE_KEYS.dataset);
    if (raw) {
      const parsed = JSON.parse(raw) as CarHubDataset;
      if (parsed && parsed.yearArchives && parsed.yearArchives[parsed.activeYear]) {
        return parsed;
      }
    }
  } catch {
    // fallback to dummy seed
  }
  return createDummyDataset();
}

export function App() {
  const [dataset, setDataset] = useState<CarHubDataset>(loadInitialDataset);
  const [spreadsheetId, setSpreadsheetId] = useState<string>(
    () => localStorage.getItem(STORAGE_KEYS.sheetId) || DEFAULT_SPREADSHEET_ID
  );
  const [gasUrl, setGasUrl] = useState<string>(
    () => localStorage.getItem(STORAGE_KEYS.gasUrl) || DEFAULT_GAS_URL
  );
  const [lastSyncLabel, setLastSyncLabel] = useState<string>('Local Telemetry Ready');
  const [isSyncing, setIsSyncing] = useState(false);

  const [activeView, setActiveView] = useState<WorkspaceView>('overview');
  const [selectedVehicleId, setSelectedVehicleId] = useState<string>(
    () => localStorage.getItem(STORAGE_KEYS.selectedVehicleId) || ''
  );

  const [isAddFuelOpen, setIsAddFuelOpen] = useState(false);
  const [isFuelioOpen, setIsFuelioOpen] = useState(false);
  const [isSettingsOpen, setIsSettingsOpen] = useState(false);

  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const toastCounterRef = useRef(0);

  const showToast = useCallback((message: string, type: ToastType = 'info') => {
    const id = ++toastCounterRef.current;
    setToasts((prev) => [...prev, { id, message, type }]);
    window.setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== id));
    }, 4000);
  }, []);

  // Persist dataset locally
  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEYS.dataset, JSON.stringify(dataset));
    } catch {
      // ignore storage quota errors
    }
  }, [dataset]);

  // Load gitignored local config via Electron endpoint /carhub-local-config.json
  useEffect(() => {
    let cancelled = false;
    const bootstrapConfig = async () => {
      try {
        const res = await fetch('/carhub-local-config.json', { cache: 'no-store' });
        if (!res.ok) return;
        const cfg = (await res.json()) as { spreadsheetId?: string; gasUrl?: string };
        if (cancelled) return;
        const localId = typeof cfg.spreadsheetId === 'string' ? cfg.spreadsheetId.trim() : '';
        const localGas = typeof cfg.gasUrl === 'string' ? cfg.gasUrl.trim() : '';
        if (localId && localId !== DEFAULT_SPREADSHEET_ID) {
          setSpreadsheetId(localId);
          localStorage.setItem(STORAGE_KEYS.sheetId, localId);
        }
        if (localGas) {
          setGasUrl(localGas);
          localStorage.setItem(STORAGE_KEYS.gasUrl, localGas);
        }
      } catch {
        // ignore when running Vite dev without Electron local config endpoint
      }
    };
    void bootstrapConfig();
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setIsAddFuelOpen(false);
        setIsFuelioOpen(false);
        setIsSettingsOpen(false);
      }
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, []);

  const currentYearData: CarHubYearData = useMemo(() => {
    return dataset.yearArchives[dataset.activeYear] || Object.values(dataset.yearArchives)[0];
  }, [dataset]);

  const vehicles = currentYearData.vehicles;
  const activeVehicle = useMemo(() => {
    return vehicles.find((v) => v.vehicleId === selectedVehicleId) || vehicles[0];
  }, [vehicles, selectedVehicleId]);

  const availableYears = useMemo(() => listAvailableYears(dataset), [dataset]);
  const calendarYear = new Date().getFullYear();
  const targetRolloverYear = Math.max(calendarYear, dataset.activeYear + 1);
  const showRolloverBanner = shouldPromptYearlyRollover(dataset, Math.max(calendarYear, 2027));

  const mutateActiveYear = useCallback(
    (updater: (prev: CarHubYearData) => CarHubYearData) => {
      setDataset((prev) => {
        const cur = prev.yearArchives[prev.activeYear];
        if (!cur) return prev;
        return {
          ...prev,
          yearArchives: {
            ...prev.yearArchives,
            [prev.activeYear]: updater(cur),
          },
        };
      });
    },
    []
  );

  const handleSync = useCallback(async () => {
    setIsSyncing(true);
    try {
      if (spreadsheetId && spreadsheetId !== DEFAULT_SPREADSHEET_ID) {
        const gvizUrl = `https://docs.google.com/spreadsheets/d/${spreadsheetId}/gviz/tq?tqx=out:json&sheet=VEHICLES`;
        const res = await fetch(gvizUrl);
        if (!res.ok) {
          throw new Error(`HTTP ${res.status}`);
        }
      }
      const nowStr = new Date().toLocaleTimeString('th-TH', {
        hour: '2-digit',
        minute: '2-digit',
      });
      setLastSyncLabel(`ซิงค์ล่าสุด: ${nowStr}`);
      showToast(
        spreadsheetId === DEFAULT_SPREADSHEET_ID
          ? 'บันทึกและตรวจสอบข้อมูลในเครื่องเรียบร้อย (Local Mode)'
          : `เชื่อมต่อ Google Sheets (${dataset.activeYear}_CarHub) สำเร็จ`,
        'success'
      );
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      showToast(`ไม่สามารถเชื่อมต่อ Google Sheets (${msg}) — ใช้ข้อมูลในเครื่องต่อได้`, 'info');
    } finally {
      setIsSyncing(false);
    }
  }, [spreadsheetId, dataset.activeYear, showToast]);

  const handleAddFuelLog = (log: FuelLog) => {
    mutateActiveYear((yr) => ({
      ...yr,
      fuelLogs: [...yr.fuelLogs, log],
      vehicles: yr.vehicles.map((v) =>
        v.vehicleId === log.vehicleId && log.odoKm > v.currentOdoKm
          ? { ...v, currentOdoKm: log.odoKm }
          : v
      ),
    }));
    setIsAddFuelOpen(false);
    showToast(`บันทึกการเติมเชื้อเพลิง @ ${log.odoKm.toLocaleString()} km แล้ว`, 'success');
  };

  const handleReconcileTrips = (newConfirmedOdo: number, reconciledTrips: TripLog[]) => {
    mutateActiveYear((yr) => {
      const otherTrips = yr.tripLogs.filter((t) => t.vehicleId !== activeVehicle.vehicleId);
      return {
        ...yr,
        tripLogs: [...otherTrips, ...reconciledTrips],
        vehicles: yr.vehicles.map((v) =>
          v.vehicleId === activeVehicle.vehicleId
            ? { ...v, currentOdoKm: Math.max(v.currentOdoKm, newConfirmedOdo) }
            : v
        ),
      };
    });
  };

  const handleAddManualTrip = (trip: TripLog) => {
    mutateActiveYear((yr) => ({
      ...yr,
      tripLogs: [...yr.tripLogs, trip],
    }));
  };

  const handleAddMaintenanceLog = (log: MaintenanceLog) => {
    mutateActiveYear((yr) => ({
      ...yr,
      maintenanceLogs: [...yr.maintenanceLogs, log],
      maintenanceSchedules: yr.maintenanceSchedules.map((s) =>
        s.scheduleId === log.scheduleId
          ? {
              ...s,
              lastDoneOdo: Math.max(s.lastDoneOdo, log.odoKm),
              lastDoneDate: log.date,
              frontPsiRecorded: log.frontPsiAfter ?? s.frontPsiRecorded,
              rearPsiRecorded: log.rearPsiAfter ?? s.rearPsiRecorded,
            }
          : s
      ),
      vehicles: yr.vehicles.map((v) =>
        v.vehicleId === log.vehicleId && log.odoKm > v.currentOdoKm
          ? { ...v, currentOdoKm: log.odoKm }
          : v
      ),
    }));
  };

  const handleGeneratePresets = (presets: MaintenanceSchedule[]) => {
    mutateActiveYear((yr) => ({
      ...yr,
      maintenanceSchedules: [...yr.maintenanceSchedules, ...presets],
    }));
  };

  const handleAppendObdTelemetry = (sample: ObdTelemetry) => {
    mutateActiveYear((yr) => ({
      ...yr,
      obdTelemetry: [...yr.obdTelemetry, sample],
    }));
  };

  const handleAddDtcLog = (dtc: DtcLog) => {
    mutateActiveYear((yr) => ({
      ...yr,
      dtcLogs: [dtc, ...yr.dtcLogs],
    }));
  };

  const handleClearDtcLog = (dtcId: string) => {
    mutateActiveYear((yr) => ({
      ...yr,
      dtcLogs: yr.dtcLogs.map((d) =>
        d.dtcId === dtcId ? { ...d, status: 'cleared', clearedAt: new Date().toISOString() } : d
      ),
    }));
    showToast('ล้างสถานะ DTC เรียบร้อยแล้ว', 'success');
  };

  const handleApplyFuelioImport = (resolved: FuelioImportPreview) => {
    setDataset((prev) => {
      const nextArchives = { ...prev.yearArchives };
      const cur = nextArchives[prev.activeYear];
      if (!cur) return prev;

      const highestImportedOdo = resolved.fuelLogsActive.reduce(
        (m, f) => Math.max(m, f.odoKm),
        cur.vehicles.find((v) => v.vehicleId === activeVehicle.vehicleId)?.currentOdoKm || 0
      );

      nextArchives[prev.activeYear] = {
        ...cur,
        vehicles: cur.vehicles.map((v) =>
          v.vehicleId === activeVehicle.vehicleId
            ? {
                ...v,
                ...resolved.vehiclePatch,
                currentOdoKm: Math.max(v.currentOdoKm, highestImportedOdo),
              }
            : v
        ),
        fuelLogs: [...cur.fuelLogs, ...resolved.fuelLogsActive],
        maintenanceLogs: [...cur.maintenanceLogs, ...resolved.maintenanceLogsActive],
        maintenanceSchedules: [
          ...cur.maintenanceSchedules.filter((s) => s.vehicleId !== activeVehicle.vehicleId),
          ...resolved.mergedReminders,
        ],
      };

      // Save archived years cleanly
      const archiveYears = new Set([
        ...Object.keys(resolved.fuelLogsArchive).map(Number),
        ...Object.keys(resolved.maintenanceLogsArchive).map(Number),
      ]);
      for (const yr of archiveYears) {
        const existingYr = nextArchives[yr] || {
          ...cur,
          year: yr,
          fuelLogs: [],
          tripLogs: [],
          obdTelemetry: [],
          dtcLogs: [],
          maintenanceLogs: [],
          parkingLogs: [],
          tollsOther: [],
        };
        nextArchives[yr] = {
          ...existingYr,
          fuelLogs: [...existingYr.fuelLogs, ...(resolved.fuelLogsArchive[yr] || [])],
          maintenanceLogs: [
            ...existingYr.maintenanceLogs,
            ...(resolved.maintenanceLogsArchive[yr] || []),
          ],
        };
      }

      return {
        ...prev,
        yearArchives: nextArchives,
      };
    });

    showToast(
      `นำเข้า Fuelio สำเร็จ: +${resolved.fuelLogsActive.length} เติมน้ำมัน, +${resolved.maintenanceLogsActive.length} ซ่อมบำรุง (${resolved.stats.archiveRecordCount} Archive)`,
      'success'
    );
  };

  const handleRollover = (targetYear: number) => {
    setDataset((prev) => performYearlyRollover(prev, targetYear));
    showToast(`สร้างสมุดงานปี ${targetYear}_CarHub และยกยอดข้อมูลหลักเรียบร้อยแล้ว!`, 'success');
  };

  if (!activeVehicle) {
    return null;
  }

  const vDtcActiveCount = currentYearData.dtcLogs.filter(
    (d) => d.vehicleId === activeVehicle.vehicleId && d.status === 'active'
  ).length;

  return (
    <div className="min-h-screen flex flex-col">
      <div className="obsidian-canvas" />
      <div className="obsidian-grid" />
      <ToastContainer toasts={toasts} />

      <Header
        spreadsheetId={spreadsheetId}
        lastSyncLabel={lastSyncLabel}
        isSyncing={isSyncing}
        vehicles={vehicles}
        selectedVehicleId={activeVehicle.vehicleId}
        onSelectVehicle={(id) => {
          setSelectedVehicleId(id);
          localStorage.setItem(STORAGE_KEYS.selectedVehicleId, id);
        }}
        activeYear={dataset.activeYear}
        availableYears={availableYears}
        onSwitchYear={(yr) => setDataset((prev) => switchActiveYear(prev, yr))}
        activeView={activeView}
        onSwitchWorkspace={setActiveView}
        counts={{
          fuel: currentYearData.fuelLogs.filter((f) => f.vehicleId === activeVehicle.vehicleId).length,
          trips: currentYearData.tripLogs.filter((t) => t.vehicleId === activeVehicle.vehicleId).length,
          maintenance: currentYearData.maintenanceLogs.filter(
            (m) => m.vehicleId === activeVehicle.vehicleId
          ).length,
          dtcActive: vDtcActiveCount,
          parking: currentYearData.parkingLogs.filter((p) => p.vehicleId === activeVehicle.vehicleId)
            .length,
        }}
        onSync={() => void handleSync()}
        onOpenAddFuel={() => setIsAddFuelOpen(true)}
        onOpenFuelioImport={() => setIsFuelioOpen(true)}
        onOpenSettings={() => setIsSettingsOpen(true)}
      />

      <main className="flex-1 max-w-7xl w-full mx-auto px-4 sm:px-6 py-5 space-y-5">
        {activeView === 'overview' && (
          <OverviewView
            yearData={currentYearData}
            vehicle={activeVehicle}
            showRolloverBanner={showRolloverBanner}
            targetRolloverYear={targetRolloverYear}
            onTriggerRollover={() => handleRollover(targetRolloverYear)}
            onDismissRolloverBanner={() =>
              setDataset((prev) => ({
                ...prev,
                dismissedRolloverPromptYear: targetRolloverYear,
              }))
            }
            onSwitchWorkspace={setActiveView}
          />
        )}

        {activeView === 'fuel' && (
          <FuelView
            vehicle={activeVehicle}
            fuelLogs={currentYearData.fuelLogs}
            onOpenAddFuel={() => setIsAddFuelOpen(true)}
          />
        )}

        {activeView === 'trips' && (
          <TripsView
            vehicle={activeVehicle}
            trips={currentYearData.tripLogs}
            onReconcileTrips={handleReconcileTrips}
            onAddManualTrip={handleAddManualTrip}
            onToast={showToast}
          />
        )}

        {activeView === 'maintenance' && (
          <MaintenanceView
            vehicle={activeVehicle}
            schedules={currentYearData.maintenanceSchedules}
            logs={currentYearData.maintenanceLogs}
            trips={currentYearData.tripLogs}
            onAddMaintenanceLog={handleAddMaintenanceLog}
            onGeneratePresets={handleGeneratePresets}
            onToast={showToast}
          />
        )}

        {activeView === 'obd' && (
          <ObdView
            vehicle={activeVehicle}
            telemetryList={currentYearData.obdTelemetry}
            dtcLogs={currentYearData.dtcLogs}
            onAppendObdTelemetry={handleAppendObdTelemetry}
            onAddDtcLog={handleAddDtcLog}
            onClearDtcLog={handleClearDtcLog}
            onToast={showToast}
          />
        )}

        {activeView === 'parking' && (
          <ParkingEmergencyView
            vehicle={activeVehicle}
            parkingLogs={currentYearData.parkingLogs}
            emergencyDocs={currentYearData.emergencyDocs}
            geofences={currentYearData.geofences}
          />
        )}
      </main>

      <footer className="border-t border-white/[0.06] py-5 px-6 text-center text-[11px] text-slate-500">
        CarHub Desktop v1.0.0 &bull; 12-Tab YYYY_CarHub Schema &bull; 0.5-Tick Partial Fuel &bull;
        100% Proportional ODO &bull; OBD-II Diagnostics &bull; Money Hub Outbox Ready
      </footer>

      <AddFuelModal
        isOpen={isAddFuelOpen}
        vehicle={activeVehicle}
        lastOdoKm={activeVehicle.currentOdoKm}
        onClose={() => setIsAddFuelOpen(false)}
        onSubmit={handleAddFuelLog}
      />

      <FuelioImportModal
        isOpen={isFuelioOpen}
        vehicle={activeVehicle}
        activeYear={dataset.activeYear}
        existingSchedules={currentYearData.maintenanceSchedules.filter(
          (s) => s.vehicleId === activeVehicle.vehicleId
        )}
        onClose={() => setIsFuelioOpen(false)}
        onApplyImport={handleApplyFuelioImport}
        onToast={showToast}
      />

      <SettingsModal
        isOpen={isSettingsOpen}
        spreadsheetId={spreadsheetId}
        gasUrl={gasUrl}
        dataset={dataset}
        yearData={currentYearData}
        availableYears={availableYears}
        onClose={() => setIsSettingsOpen(false)}
        onSave={(newId, newGas) => {
          setSpreadsheetId(newId);
          setGasUrl(newGas);
          localStorage.setItem(STORAGE_KEYS.sheetId, newId);
          localStorage.setItem(STORAGE_KEYS.gasUrl, newGas);
          setIsSettingsOpen(false);
          void handleSync();
        }}
        onSwitchYear={(yr) => setDataset((prev) => switchActiveYear(prev, yr))}
        onTriggerRollover={handleRollover}
        onResetDemoData={() => {
          setDataset(createDummyDataset());
          showToast('รีเซ็ตเป็นข้อมูล Dummy เริ่มต้นแล้ว', 'info');
        }}
        onToast={showToast}
      />
    </div>
  );
}

export default App;
