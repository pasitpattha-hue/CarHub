import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AnimatePresence, MotionConfig, motion } from 'motion/react';
import {
  Activity,
  Car,
  Cloud,
  CloudOff,
  FileSpreadsheet,
  Fuel,
  LayoutDashboard,
  MapPin,
  Moon,
  Plus,
  RefreshCw,
  Route,
  Settings,
  SlidersHorizontal,
  Sun,
  Wrench,
} from 'lucide-react';
import { ToastContainer } from './components/ToastContainer';
import { AnimatedNumber, BENTO_SPRING } from './components/motion/MotionPrimitives';
import { AddFuelModal } from './components/modals/AddFuelModal';
import { FuelioImportModal } from './components/modals/FuelioImportModal';
import { SettingsModal } from './components/modals/SettingsModal';
import { VehicleFormModal } from './components/modals/VehicleFormModal';
import { FuelView } from './components/views/FuelView';
import { MaintenanceView } from './components/views/MaintenanceView';
import { ObdView } from './components/views/ObdView';
import { OverviewView } from './components/views/OverviewView';
import { ParkingEmergencyView } from './components/views/ParkingEmergencyView';
import { TripsView } from './components/views/TripsView';
import { createDummyDataset } from './data/dummySeed';
import type { FuelioImportPreview } from './engines/fuelioImporter';
import { sanitizeInitialOdoDataset } from './engines/odoReconciliation';
import {
  listAvailableYears,
  performYearlyRollover,
  shouldPromptYearlyRollover,
  switchActiveYear,
} from './engines/yearlyRollover';
import {
  buildHubOutbox,
  computeLiveEstimatedOdo,
  evaluateScheduleStatus,
} from './engines/maintenanceForecast';
import { formatThb } from './utils/formatters';
import { persistDatasetSafely } from './utils/storageSafety';
import {
  addDeletedSyncIds,
  isValidGasUrl,
  isValidSpreadsheetId,
  syncCarHubCloud,
} from './services/carhubCloudSync';
import { setCarHubGeminiApiKey } from './services/carhubGeminiService';
import {
  ensureFreshGoogleAccessToken,
  getDesktopGoogleAuthStatus,
  getStoredGoogleAuthState,
  getStoredGoogleClientId,
  saveDesktopGoogleClientSecret,
  setStoredGoogleClientId,
  signInWithGoogleDrive,
  signOutGoogleDrive,
  type DesktopGoogleAuthStatus,
  type GoogleDriveAuthState,
} from './services/googleDriveAuth';
import { PersonalOsSwitcher } from './components/PersonalOsSwitcher';
import type {
  CarHubDataset,
  CarHubYearData,
  DtcLog,
  EmergencyDoc,
  FuelLog,
  Geofence,
  MaintenanceLog,
  MaintenanceSchedule,
  ObdTelemetry,
  ParkingLog,
  ToastItem,
  ToastType,
  TollOtherLog,
  TripLog,
  Vehicle,
  WorkspaceView,
} from './types/carhub';
import { DEFAULT_GAS_URL, DEFAULT_SPREADSHEET_ID, STORAGE_KEYS } from './utils/constants';

function loadInitialDataset(): CarHubDataset {
  try {
    const raw = localStorage.getItem(STORAGE_KEYS.dataset);
    if (raw) {
      const parsed = JSON.parse(raw) as CarHubDataset;
      if (parsed && parsed.yearArchives && parsed.yearArchives[parsed.activeYear]) {
        return sanitizeInitialOdoDataset(parsed);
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
  const [lastSyncLabel, setLastSyncLabel] = useState<string>(
    () => localStorage.getItem(STORAGE_KEYS.lastSync) || 'พร้อมซิงค์ข้อมูล'
  );
  const [googleAuth, setGoogleAuth] = useState<GoogleDriveAuthState>(() => getStoredGoogleAuthState());
  const [desktopAuthStatus, setDesktopAuthStatus] = useState<DesktopGoogleAuthStatus>({
    hasRefreshToken: false,
    hasClientSecret: false,
  });

  useEffect(() => {
    void getDesktopGoogleAuthStatus().then(setDesktopAuthStatus);
  }, []);
  const [isGoogleAuthBusy, setIsGoogleAuthBusy] = useState(false);
  const [isSyncing, setIsSyncing] = useState(false);
  const [theme, setTheme] = useState<'light' | 'dark'>(() => {
    return localStorage.getItem('money-expense-theme') === 'light' ? 'light' : 'dark';
  });

  useEffect(() => {
    const root = document.documentElement;
    if (theme === 'dark') root.classList.add('dark');
    else root.classList.remove('dark');
    localStorage.setItem('money-expense-theme', theme);
  }, [theme]);

  const [activeView, setActiveView] = useState<WorkspaceView>('overview');
  const [selectedVehicleId, setSelectedVehicleId] = useState<string>(
    () => localStorage.getItem(STORAGE_KEYS.selectedVehicleId) || ''
  );

  const [isAddFuelOpen, setIsAddFuelOpen] = useState(false);
  const [isFuelioOpen, setIsFuelioOpen] = useState(false);
  const [isSettingsOpen, setIsSettingsOpen] = useState(false);
  const [vehicleModalMode, setVehicleModalMode] = useState<'add' | 'edit' | null>(null);

  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const toastCounterRef = useRef(0);

  const showToast = useCallback((message: string, type: ToastType = 'info') => {
    const id = ++toastCounterRef.current;
    setToasts((prev) => [...prev, { id, message, type }]);
    window.setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== id));
    }, 4000);
  }, []);

  // Persist dataset locally with quota-safe OBD telemetry compaction
  useEffect(() => {
    persistDatasetSafely(STORAGE_KEYS.dataset, dataset);
  }, [dataset]);

  // Load gitignored local config via Electron endpoint /carhub-local-config.json
  useEffect(() => {
    let cancelled = false;
    const bootstrapConfig = async () => {
      try {
        const res = await fetch('/carhub-local-config.json', { cache: 'no-store' });
        if (!res.ok) return;
        const cfg = (await res.json()) as {
          spreadsheetId?: string;
          gasUrl?: string;
          geminiApiKey?: string;
          googleClientId?: string;
        };
        if (cancelled) return;
        const localId = typeof cfg.spreadsheetId === 'string' ? cfg.spreadsheetId.trim() : '';
        const localGas = typeof cfg.gasUrl === 'string' ? cfg.gasUrl.trim() : '';
        const localGemini = typeof cfg.geminiApiKey === 'string' ? cfg.geminiApiKey.trim() : '';
        const localClientId = typeof cfg.googleClientId === 'string' ? cfg.googleClientId.trim() : '';
        if (localGemini) {
          setCarHubGeminiApiKey(localGemini);
        }
        if (localClientId && !getStoredGoogleClientId()) {
          setStoredGoogleClientId(localClientId);
          setGoogleAuth(getStoredGoogleAuthState());
        }
        if (localId && isValidSpreadsheetId(localId)) {
          setSpreadsheetId(localId);
          localStorage.setItem(STORAGE_KEYS.sheetId, localId);
        } else if (!isValidSpreadsheetId(spreadsheetId)) {
          setSpreadsheetId(DEFAULT_SPREADSHEET_ID);
          localStorage.removeItem(STORAGE_KEYS.sheetId);
        }
        if (localGas) {
          setGasUrl(localGas);
          localStorage.setItem(STORAGE_KEYS.gasUrl, localGas);
        }
        const activeToken = await ensureFreshGoogleAccessToken();
        if (activeToken) {
          setGoogleAuth(getStoredGoogleAuthState());
        }
        if (activeToken || (localId && localId !== DEFAULT_SPREADSHEET_ID) || isValidGasUrl(localGas)) {
          void handleSync(localId || undefined, localGas || undefined, false, undefined, activeToken || undefined);
        }
      } catch {
        // ignore when running Vite dev without Electron local config endpoint
      }
    };
    void bootstrapConfig();
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setIsAddFuelOpen(false);
        setIsFuelioOpen(false);
        setIsSettingsOpen(false);
        setVehicleModalMode(null);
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

  const handleSync = useCallback(
    async (
      overrideSheetId?: string,
      overrideGasUrl?: string,
      pushOnly = false,
      overrideYearData?: CarHubYearData,
      overrideAccessToken?: string
    ) => {
      const targetSheet = overrideSheetId ?? spreadsheetId;
      const targetGas = overrideGasUrl ?? gasUrl;
      const targetToken =
        overrideAccessToken ?? (await ensureFreshGoogleAccessToken()) ?? undefined;
      if (!overrideAccessToken && targetToken) {
        setGoogleAuth(getStoredGoogleAuthState());
      }
      if (!targetToken && !isValidSpreadsheetId(targetSheet) && !isValidGasUrl(targetGas)) {
        if (!pushOnly) {
          showToast('กรุณาเข้าสู่ระบบ Gmail หรือวาง Apps Script URL / Spreadsheet ID ในตั้งค่าเพื่อซิงค์กับมือถือ', 'info');
          setIsSettingsOpen(true);
        }
        return;
      }

      setIsSyncing(true);
      try {
        const res = await syncCarHubCloud({
          yearData: overrideYearData ?? currentYearData,
          spreadsheetId: targetSheet,
          gasUrl: targetGas,
          pushOnly,
          accessToken: targetToken,
        });
        if (res.ok) {
          if (res.spreadsheetId && res.spreadsheetId !== targetSheet) {
            setSpreadsheetId(res.spreadsheetId);
            localStorage.setItem(STORAGE_KEYS.sheetId, res.spreadsheetId);
          }
          if (res.discoveredGasUrl && isValidGasUrl(res.discoveredGasUrl) && !isValidGasUrl(targetGas)) {
            setGasUrl(res.discoveredGasUrl);
            localStorage.setItem(STORAGE_KEYS.gasUrl, res.discoveredGasUrl);
          }
          if (!pushOnly) {
            setDataset((prev) => ({
              ...prev,
              yearArchives: {
                ...prev.yearArchives,
                [prev.activeYear]: res.mergedYearData,
              },
            }));
          }
          const nowStr = new Date().toLocaleTimeString('th-TH', {
            hour: '2-digit',
            minute: '2-digit',
          });
          const label = `ซิงค์ล่าสุด ${nowStr}`;
          setLastSyncLabel(label);
          localStorage.setItem(STORAGE_KEYS.lastSync, label);
          if (!pushOnly) {
            showToast(res.message, 'success');
          }
        }
      } catch (err) {
        const msg = err instanceof Error ? err.message : String(err);
        setGoogleAuth(getStoredGoogleAuthState());
        if (!pushOnly) {
          showToast(`ซิงค์ไม่สำเร็จ (${msg}) — ใช้ข้อมูลในเครื่องต่อได้`, 'error');
        }
      } finally {
        setIsSyncing(false);
      }
    },
    [spreadsheetId, gasUrl, currentYearData, showToast]
  );

  const handleGoogleSignIn = useCallback(
    async (clientIdInput?: string) => {
      setIsGoogleAuthBusy(true);
      try {
        const nextAuth = await signInWithGoogleDrive(clientIdInput);
        setGoogleAuth(nextAuth);
        void getDesktopGoogleAuthStatus().then(setDesktopAuthStatus);
        if (nextAuth.accessToken) {
          await handleSync(undefined, undefined, false, undefined, nextAuth.accessToken);
        }
      } catch (err) {
        const msg = err instanceof Error ? err.message : String(err);
        showToast(msg, 'error');
      } finally {
        setIsGoogleAuthBusy(false);
      }
    },
    [handleSync, showToast]
  );

  const handleGoogleSignOut = useCallback(async () => {
    setIsGoogleAuthBusy(true);
    try {
      const nextAuth = await signOutGoogleDrive();
      setGoogleAuth(nextAuth);
      void getDesktopGoogleAuthStatus().then(setDesktopAuthStatus);
      showToast('ออกจากระบบบัญชี Gmail แล้ว (ยังใช้ Apps Script URL แบบเดิมได้)', 'info');
    } finally {
      setIsGoogleAuthBusy(false);
    }
  }, [showToast]);

  const handleAddFuelLog = (log: FuelLog) => {
    mutateActiveYear((yr) => ({
      ...yr,
      fuelLogs: [...yr.fuelLogs, log],
      vehicles: yr.vehicles.map((v) =>
        v.vehicleId === log.vehicleId && log.odoKm > v.currentOdoKm
          ? {
              ...v,
              initialOdoKm: v.initialOdoKm && v.initialOdoKm > 0 ? v.initialOdoKm : log.odoKm,
              currentOdoKm: log.odoKm,
            }
          : v
      ),
    }));
    setIsAddFuelOpen(false);
    showToast(`บันทึกการเติมเชื้อเพลิง @ ${log.odoKm.toLocaleString()} km แล้ว`, 'success');
  };

  const handleReconcileTrips = (
    newConfirmedOdo: number,
    reconciledTrips: TripLog[],
    inferredInitialOdoKm?: number
  ) => {
    mutateActiveYear((yr) => {
      const otherTrips = yr.tripLogs.filter((t) => t.vehicleId !== activeVehicle.vehicleId);
      return {
        ...yr,
        tripLogs: [...otherTrips, ...reconciledTrips],
        vehicles: yr.vehicles.map((v) =>
          v.vehicleId === activeVehicle.vehicleId
            ? {
                ...v,
                initialOdoKm:
                  inferredInitialOdoKm && inferredInitialOdoKm > 0
                    ? inferredInitialOdoKm
                    : v.initialOdoKm && v.initialOdoKm > 0
                      ? v.initialOdoKm
                      : newConfirmedOdo,
                currentOdoKm: Math.max(v.currentOdoKm, newConfirmedOdo),
              }
            : v
        ),
      };
    });
  };

  const handleSaveVehicleForm = (saved: Vehicle) => {
    if (vehicleModalMode === 'add') {
      mutateActiveYear((yr) => ({
        ...yr,
        vehicles: [...yr.vehicles, saved],
      }));
      setSelectedVehicleId(saved.vehicleId);
      localStorage.setItem(STORAGE_KEYS.selectedVehicleId, saved.vehicleId);
      showToast(
        `เพิ่มรถ "${saved.name}" (ODO เริ่มต้น ${(saved.initialOdoKm ?? saved.currentOdoKm).toLocaleString()} km) แล้ว`,
        'success'
      );
    } else if (vehicleModalMode === 'edit') {
      mutateActiveYear((yr) => ({
        ...yr,
        vehicles: yr.vehicles.map((v) => (v.vehicleId === saved.vehicleId ? saved : v)),
      }));
      showToast(`อัปเดตข้อมูลรถ "${saved.name}" แล้ว`, 'success');
    }
    setVehicleModalMode(null);
  };

  const handleAddManualTrip = (trip: TripLog) => {
    mutateActiveYear((yr) => ({
      ...yr,
      tripLogs: [...yr.tripLogs, trip],
    }));
  };

  const handleQuickSaveParking = (spot: Omit<ParkingLog, 'parkingId' | 'vehicleId'>) => {
    const newSpot: ParkingLog = {
      ...spot,
      parkingId: `park_${Date.now()}`,
      vehicleId: activeVehicle.vehicleId,
    };
    mutateActiveYear((yr) => ({
      ...yr,
      parkingLogs: [
        newSpot,
        ...yr.parkingLogs.map((p) =>
          p.vehicleId === activeVehicle.vehicleId ? { ...p, isActive: false } : p
        ),
      ],
    }));
  };

  const handleAddMaintenanceLog = (log: MaintenanceLog) => {
    const nowIso = new Date().toISOString();
    const stampedLog: MaintenanceLog = { ...log, updatedAt: log.updatedAt || nowIso };
    const apply = (yr: CarHubYearData): CarHubYearData => ({
      ...yr,
      maintenanceLogs: [...yr.maintenanceLogs, stampedLog],
      maintenanceSchedules: yr.maintenanceSchedules.map((s) =>
        s.scheduleId === stampedLog.scheduleId
          ? {
              ...s,
              lastDoneOdo: Math.max(s.lastDoneOdo, stampedLog.odoKm),
              lastDoneDate: stampedLog.date,
              frontPsiRecorded: stampedLog.frontPsiAfter ?? s.frontPsiRecorded,
              rearPsiRecorded: stampedLog.rearPsiAfter ?? s.rearPsiRecorded,
              updatedAt: nowIso,
            }
          : s
      ),
      vehicles: yr.vehicles.map((v) =>
        v.vehicleId === stampedLog.vehicleId && stampedLog.odoKm > v.currentOdoKm
          ? { ...v, currentOdoKm: stampedLog.odoKm, updatedAt: nowIso }
          : v
      ),
    });
    const nextYear = apply(currentYearData);
    mutateActiveYear(apply);
    if (isCloudConfigured) {
      void handleSync(undefined, undefined, false, nextYear);
    }
  };

  const handleBatchAddMaintenance = (newLogs: MaintenanceLog[], newSchedules: MaintenanceSchedule[]) => {
    const nowIso = new Date().toISOString();
    const stampedLogs = newLogs.map((l) => ({ ...l, updatedAt: l.updatedAt || nowIso }));
    const stampedSchedules = newSchedules.map((s) => ({ ...s, updatedAt: s.updatedAt || nowIso }));
    const apply = (yr: CarHubYearData): CarHubYearData => {
      const highestOdo = stampedLogs.reduce((m, l) => Math.max(m, l.odoKm), 0);
      return {
        ...yr,
        maintenanceLogs: [...yr.maintenanceLogs, ...stampedLogs],
        maintenanceSchedules: [...yr.maintenanceSchedules, ...stampedSchedules],
        vehicles: yr.vehicles.map((v) =>
          v.vehicleId === activeVehicle.vehicleId && highestOdo > v.currentOdoKm
            ? { ...v, currentOdoKm: highestOdo, updatedAt: nowIso }
            : v
        ),
      };
    };
    const nextYear = apply(currentYearData);
    mutateActiveYear(apply);
    if (isCloudConfigured) {
      void handleSync(undefined, undefined, false, nextYear);
    }
  };

  const handleDeleteMaintenanceSchedule = (scheduleId: string) => {
    addDeletedSyncIds([scheduleId]);
    const nextYear: CarHubYearData = {
      ...currentYearData,
      maintenanceSchedules: currentYearData.maintenanceSchedules.filter(
        (s) => s.scheduleId !== scheduleId
      ),
    };
    mutateActiveYear((yr) => ({
      ...yr,
      maintenanceSchedules: yr.maintenanceSchedules.filter((s) => s.scheduleId !== scheduleId),
    }));
    showToast('ลบรายการแจ้งเตือนซ่อมบำรุงแล้ว', 'info');
    if (isCloudConfigured) {
      void handleSync(undefined, undefined, false, nextYear);
    }
  };

  const handleClearAllMaintenanceSchedules = () => {
    const idsToClear = currentYearData.maintenanceSchedules
      .filter((s) => s.vehicleId === activeVehicle.vehicleId)
      .map((s) => s.scheduleId);
    addDeletedSyncIds(idsToClear);
    const nextYear: CarHubYearData = {
      ...currentYearData,
      maintenanceSchedules: currentYearData.maintenanceSchedules.filter(
        (s) => s.vehicleId !== activeVehicle.vehicleId
      ),
    };
    mutateActiveYear((yr) => ({
      ...yr,
      maintenanceSchedules: yr.maintenanceSchedules.filter(
        (s) => s.vehicleId !== activeVehicle.vehicleId
      ),
    }));
    showToast('ล้างรายการแจ้งเตือนซ่อมบำรุงของรถคันนี้ทั้งหมดแล้ว', 'info');
    if (isCloudConfigured) {
      void handleSync(undefined, undefined, false, nextYear);
    }
  };

  const handleDeleteMaintenanceLog = (maintenanceId: string) => {
    addDeletedSyncIds([maintenanceId]);
    const nextYear: CarHubYearData = {
      ...currentYearData,
      maintenanceLogs: currentYearData.maintenanceLogs.filter(
        (m) => m.maintenanceId !== maintenanceId
      ),
    };
    mutateActiveYear((yr) => ({
      ...yr,
      maintenanceLogs: yr.maintenanceLogs.filter((m) => m.maintenanceId !== maintenanceId),
    }));
    showToast('ลบประวัติซ่อมบำรุงแล้ว', 'info');
    if (isCloudConfigured) {
      void handleSync(undefined, undefined, false, nextYear);
    }
  };

  const handleAddTravelExpense = (toll: TollOtherLog) => {
    mutateActiveYear((yr) => ({
      ...yr,
      tollsOther: [...yr.tollsOther, toll],
    }));
  };

  const handleAddEmergencyDoc = (doc: EmergencyDoc) => {
    mutateActiveYear((yr) => ({
      ...yr,
      emergencyDocs: [...yr.emergencyDocs, doc],
    }));
  };

  const handleSaveGeofence = (geo: Geofence) => {
    const stamped: Geofence = { ...geo, updatedAt: new Date().toISOString() };
    const nextGeos = currentYearData.geofences.some((g) => g.geofenceId === stamped.geofenceId)
      ? currentYearData.geofences.map((g) => (g.geofenceId === stamped.geofenceId ? stamped : g))
      : [...currentYearData.geofences, stamped];
    const nextYear: CarHubYearData = { ...currentYearData, geofences: nextGeos };
    mutateActiveYear((yr) => ({
      ...yr,
      geofences: yr.geofences.some((g) => g.geofenceId === stamped.geofenceId)
        ? yr.geofences.map((g) => (g.geofenceId === stamped.geofenceId ? stamped : g))
        : [...yr.geofences, stamped],
    }));
    if (isCloudConfigured) {
      void handleSync(undefined, undefined, false, nextYear);
    }
  };

  const handleDeleteGeofence = (geofenceId: string) => {
    addDeletedSyncIds([geofenceId]);
    const nextYear: CarHubYearData = {
      ...currentYearData,
      geofences: currentYearData.geofences.filter((g) => g.geofenceId !== geofenceId),
    };
    mutateActiveYear((yr) => ({
      ...yr,
      geofences: yr.geofences.filter((g) => g.geofenceId !== geofenceId),
    }));
    showToast('ลบสถานที่แล้ว', 'info');
    if (isCloudConfigured) {
      void handleSync(undefined, undefined, false, nextYear);
    }
  };

  const handleDeleteEmergencyDoc = (docId: string) => {
    addDeletedSyncIds([docId]);
    const nextYear: CarHubYearData = {
      ...currentYearData,
      emergencyDocs: currentYearData.emergencyDocs.filter((d) => d.docId !== docId),
    };
    mutateActiveYear((yr) => ({
      ...yr,
      emergencyDocs: yr.emergencyDocs.filter((d) => d.docId !== docId),
    }));
    showToast('ลบเอกสารฉุกเฉินแล้ว', 'info');
    if (isCloudConfigured) {
      void handleSync(undefined, undefined, false, nextYear);
    }
  };

  const handleAddTaxInsuranceReminder = (sched: MaintenanceSchedule, log?: MaintenanceLog) => {
    const nowIso = new Date().toISOString();
    const stampedSched: MaintenanceSchedule = { ...sched, updatedAt: sched.updatedAt || nowIso };
    const stampedLog: MaintenanceLog | undefined = log ? { ...log, updatedAt: log.updatedAt || nowIso } : undefined;
    const apply = (yr: CarHubYearData): CarHubYearData => ({
      ...yr,
      maintenanceSchedules: stampedSched.active
        ? [...yr.maintenanceSchedules, stampedSched]
        : yr.maintenanceSchedules,
      maintenanceLogs: stampedLog ? [...yr.maintenanceLogs, stampedLog] : yr.maintenanceLogs,
    });
    const nextYear = apply(currentYearData);
    mutateActiveYear(apply);
    if (isCloudConfigured) {
      void handleSync(undefined, undefined, false, nextYear);
    }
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

  const isCloudConfigured = Boolean(
    googleAuth.isSignedIn || isValidGasUrl(gasUrl) || isValidSpreadsheetId(spreadsheetId)
  );
  const navItems: Array<{
    id: WorkspaceView;
    label: string;
    shortLabel: string;
    icon: typeof LayoutDashboard;
    badge?: number;
  }> = [
    { id: 'overview', label: 'ภาพรวม & TCO', shortLabel: 'ภาพรวม', icon: LayoutDashboard },
    {
      id: 'fuel',
      label: 'เติมน้ำมัน / ชาร์จไฟ',
      shortLabel: 'เชื้อเพลิง',
      icon: Fuel,
      badge: currentYearData.fuelLogs.filter((f) => f.vehicleId === activeVehicle.vehicleId).length,
    },
    {
      id: 'trips',
      label: 'เดินทาง & ค่าทางด่วน',
      shortLabel: 'เดินทาง',
      icon: Route,
      badge: currentYearData.tripLogs.filter((t) => t.vehicleId === activeVehicle.vehicleId).length,
    },
    {
      id: 'maintenance',
      label: 'ซ่อมบำรุง & ลมยาง',
      shortLabel: 'ซ่อมบำรุง',
      icon: Wrench,
      badge: currentYearData.maintenanceLogs.filter((m) => m.vehicleId === activeVehicle.vehicleId).length,
    },
    {
      id: 'obd',
      label: 'OBD-II & DTC',
      shortLabel: 'OBD-II',
      icon: Activity,
      badge: vDtcActiveCount || undefined,
    },
    {
      id: 'parking',
      label: 'จอดรถ & ฉุกเฉิน',
      shortLabel: 'จอดรถ',
      icon: MapPin,
      badge: currentYearData.parkingLogs.filter((p) => p.vehicleId === activeVehicle.vehicleId).length,
    },
  ];
  const mobileNavItems = navItems.filter((i) => i.id !== 'obd');

  // Contextual Right Inspector metrics (Total Vehicle Spend + Pending-Review Money Expense Outbox)
  const vFuelAll = currentYearData.fuelLogs.filter((f) => f.vehicleId === activeVehicle.vehicleId);
  const vMaintAll = currentYearData.maintenanceLogs.filter((m) => m.vehicleId === activeVehicle.vehicleId);
  const vTollsAll = currentYearData.tollsOther.filter((t) => t.vehicleId === activeVehicle.vehicleId);
  const vTripsAll = currentYearData.tripLogs.filter((t) => t.vehicleId === activeVehicle.vehicleId);
  const vFuelSpent = vFuelAll.reduce((acc, f) => acc + f.totalCost, 0);
  const vMaintSpent = vMaintAll.reduce((acc, m) => acc + m.totalCost, 0);
  const vTollsSpent = vTollsAll.reduce((acc, t) => acc + t.amount, 0);
  const vTotalInvested = vFuelSpent + vMaintSpent + vTollsSpent;
  const vLiveOdo = computeLiveEstimatedOdo(activeVehicle.currentOdoKm, vTripsAll, activeVehicle.vehicleId);
  const vPendingTripsCount = vTripsAll.filter((t) => !t.isReconciled).length;

  const pendingMoneyHubOutbox = buildHubOutbox({
    year: currentYearData.year,
    vehicles: [activeVehicle],
    fuelLogs: vFuelAll,
    maintenanceLogs: vMaintAll,
    tollsOther: vTollsAll,
  }).slice(-6).reverse();

  const asOfToday = new Date().toISOString().slice(0, 10);
  const dueShadowCount = currentYearData.maintenanceSchedules
    .filter(
      (s) =>
        s.vehicleId === activeVehicle.vehicleId &&
        s.active &&
        (s.category === 'pm_scheduled' ||
          ['oil', 'น้ำมันเครื่อง', 'brake', 'เบรก', 'เกียร์', 'กรอง', 'หล่อเย็น'].some((k) =>
            s.title.toLowerCase().includes(k)
          ))
    )
    .map((s) => evaluateScheduleStatus(s, vLiveOdo, asOfToday, vMaintAll))
    .filter((st) => st.progressPct >= 71).length;

  return (
    <MotionConfig reducedMotion="user">
    <div className="min-h-screen overflow-x-clip bg-[var(--surface-canvas)] text-slate-900 dark:text-slate-100 flex flex-col md:flex-row transition-colors duration-200">
      <ToastContainer toasts={toasts} />

      {/* Col 1 + Col 2: Unified Mintday Bento Dual-Rail Desktop Dock */}
      <aside className="hidden md:flex md:w-72 md:fixed md:inset-y-0 z-30 border-r border-[var(--surface-border)] bg-[var(--surface-card)]">
        {/* Col 1: 4-App Personal Suite Icon Rail (64px) */}
        <div className="w-16 shrink-0 flex flex-col items-center py-4 justify-between bg-[var(--surface-elevated)] border-r border-[var(--surface-border)]">
          <div className="flex flex-col items-center gap-3 w-full">
            <div className="flex items-center gap-1.5 mb-1" aria-hidden="true">
              <span className="w-2.5 h-2.5 rounded-full bg-rose-400/80" />
              <span className="w-2.5 h-2.5 rounded-full bg-amber-400/80" />
              <span className="w-2.5 h-2.5 rounded-full bg-emerald-400/80" />
            </div>

            <div
              title="Money Expense (Central Financial Hub)"
              className="w-10 h-10 rounded-2xl bg-slate-200/80 dark:bg-white/[0.06] text-slate-500 dark:text-slate-400 flex items-center justify-center text-xs font-bold select-none"
            >
              ฿
            </div>
            <div
              title="HealthHub"
              className="w-10 h-10 rounded-2xl bg-slate-200/80 dark:bg-white/[0.06] text-slate-500 dark:text-slate-400 flex items-center justify-center text-[11px] font-bold select-none"
            >
              HH
            </div>
            <button
              type="button"
              onClick={() => setActiveView('overview')}
              title="CarHub (Active — Audit & Maintenance Console)"
              className="relative w-10 h-10 rounded-xl bg-emerald-600 text-white flex items-center justify-center shadow-md cursor-pointer"
            >
              <span className="absolute -left-3 w-1 h-6 rounded-r-full bg-sky-400" />
              <Car className="w-5 h-5" />
            </button>
            <div
              title="CondoProp-Manager"
              className="w-10 h-10 rounded-2xl bg-slate-200/80 dark:bg-white/[0.06] text-slate-500 dark:text-slate-400 flex items-center justify-center text-[11px] font-bold select-none"
            >
              CP
            </div>
          </div>

          <div className="flex flex-col items-center gap-2.5">
            <button
              type="button"
              onClick={() => void handleSync()}
              disabled={isSyncing}
              title="ซิงค์ข้อมูล 2 ทางกับมือถือ & จอรถ"
              className="w-10 h-10 rounded-xl bg-slate-200/80 dark:bg-white/[0.07] hover:bg-emerald-500/20 text-emerald-600 dark:text-emerald-300 flex items-center justify-center transition-colors cursor-pointer"
            >
              <RefreshCw className={`w-4 h-4 ${isSyncing ? 'animate-spin' : ''}`} />
            </button>
            <PersonalOsSwitcher currentApp="car_hub" />

            <button
              type="button"
              onClick={() => setIsSettingsOpen(true)}
              title="ตั้งค่าระบบ / Google Drive / Rollover"
              className="w-10 h-10 rounded-xl bg-slate-200/80 dark:bg-white/[0.07] hover:bg-white/15 text-slate-600 dark:text-slate-300 flex items-center justify-center transition-colors cursor-pointer"
            >
              <SlidersHorizontal className="w-4 h-4" />
            </button>
          </div>
        </div>

        {/* Col 2: Frosted Category Navigation Sidebar + Bottom User/Sync Dock */}
        <div className="flex-1 min-w-0 flex flex-col justify-between">
          <div className="p-4 border-b border-slate-100 dark:border-white/10">
            <div className="flex items-center justify-between">
              <div>
                <h1 className="font-bold text-sm text-slate-900 dark:text-white leading-tight">
                  CarHub Desktop
                </h1>
                <p className="text-[11px] text-slate-500 dark:text-slate-400">
                  ตรวจข้อมูล &bull; เงารอบอะไหล่
                </p>
              </div>
              <span className="px-2 py-0.5 rounded-md text-[10px] font-bold bg-emerald-500/15 text-emerald-600 dark:text-emerald-300 tabular-nums">
                {dataset.activeYear}
              </span>
            </div>

            <div className="bento-sky mt-3 p-3 rounded-2xl shadow-2xs">
              <p className="text-[11px] font-semibold text-[var(--bento-sky-muted)] truncate">
                {activeVehicle.name} ({activeVehicle.plateNumber})
              </p>
              <p className="text-base font-extrabold tracking-tight text-[var(--bento-sky-text)] mt-0.5 tabular-nums">
                <AnimatedNumber value={Math.round(vLiveOdo)} format={(n) => `${Math.round(n).toLocaleString()} km`} />
              </p>
              <div className="flex justify-between text-[10px] text-[var(--bento-sky-muted)] mt-1.5 pt-1.5 border-t border-black/10 dark:border-white/15 tabular-nums">
                <span>ยืนยัน {activeVehicle.currentOdoKm.toLocaleString()}</span>
                <span>&times;{(activeVehicle.calibrationFactor || 1).toFixed(3)}</span>
              </div>
              <div className="flex items-center gap-1.5 mt-2">
                <button
                  type="button"
                  onClick={() => setVehicleModalMode('edit')}
                  className="flex-1 py-1 px-2 rounded-lg text-[10px] font-semibold bg-white/75 dark:bg-black/25 hover:bg-white text-[var(--bento-sky-text)] cursor-pointer"
                >
                  แก้ ODO เริ่มต้น
                </button>
                <button
                  type="button"
                  onClick={() => setVehicleModalMode('add')}
                  className="py-1 px-2 rounded-lg text-[10px] font-bold bg-[var(--cta-primary-bg)] text-[var(--cta-primary-text)] cursor-pointer"
                >
                  + เพิ่มรถ
                </button>
              </div>
            </div>
          </div>

          <nav className="flex-1 p-2.5 space-y-1 overflow-y-auto">
            {navItems.map((item) => {
              const Icon = item.icon;
              const isActive = activeView === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setActiveView(item.id)}
                  className={`relative w-full flex items-center justify-between gap-2 px-3 py-2.5 rounded-2xl text-xs font-semibold transition-colors cursor-pointer ${
                    isActive
                      ? 'text-emerald-900 dark:text-emerald-200'
                      : 'text-slate-600 dark:text-slate-300 hover:bg-slate-100/80 dark:hover:bg-white/[0.06]'
                  }`}
                >
                  {isActive && (
                    <motion.span
                      layoutId="ch-desktop-nav-pill"
                      transition={BENTO_SPRING}
                      className="absolute inset-0 rounded-2xl bg-[var(--bento-mint-from)]/80 dark:bg-emerald-950/80 border border-[var(--bento-mint-border)]"
                    />
                  )}
                  <span className="relative z-10 flex items-center gap-2.5 truncate">
                    <Icon
                      className={`w-4 h-4 shrink-0 ${
                        isActive ? 'text-emerald-800 dark:text-emerald-300' : 'text-slate-400'
                      }`}
                    />
                    <span className="truncate">{item.label}</span>
                  </span>
                  {item.badge !== undefined && item.badge > 0 && (
                    <span className="relative z-10 px-1.5 py-0.5 rounded-full text-[10px] font-bold bg-black/5 dark:bg-white/10 text-slate-700 dark:text-slate-200 tabular-nums">
                      {item.badge}
                    </span>
                  )}
                </button>
              );
            })}
          </nav>

          <div className="p-2.5 border-t border-[var(--surface-border)] space-y-2">
            <button
              type="button"
              onClick={() => setIsAddFuelOpen(true)}
              className="w-full min-h-10 flex items-center justify-center gap-1.5 px-3 py-2 rounded-full bg-[var(--cta-primary-bg)] hover:bg-[var(--cta-primary-hover)] text-[var(--cta-primary-text)] text-xs font-bold shadow-sm transition-colors cursor-pointer"
            >
              <Plus className="w-3.5 h-3.5" />
              <span>บันทึกเติมน้ำมัน</span>
            </button>
            <button
              type="button"
              onClick={() => setIsFuelioOpen(true)}
              className="w-full flex items-center justify-center gap-1.5 px-3 py-1.5 rounded-xl bg-slate-100 dark:bg-white/[0.06] hover:bg-slate-200 dark:hover:bg-white/10 text-slate-700 dark:text-slate-200 text-xs font-medium transition-colors cursor-pointer"
            >
              <FileSpreadsheet className="w-3.5 h-3.5" />
              <span>นำเข้า Fuelio CSV</span>
            </button>

            {/* Anchored User / Drive Sync Status Dock */}
            <div className="rounded-xl px-2.5 py-2 bg-slate-100 dark:bg-[#151827] border border-slate-200 dark:border-white/10 flex items-center justify-between gap-2">
              <div className="min-w-0">
                <div className="text-[11px] font-bold text-slate-800 dark:text-white truncate">
                  {googleAuth.user?.email || 'Local + Cloud Sync'}
                </div>
                <div className="text-[10px] text-slate-500 dark:text-slate-400 truncate">
                  {isCloudConfigured ? 'เชื่อมต่อซิงค์แล้ว' : 'โหมดออฟไลน์ในเครื่อง'}
                </div>
              </div>
              <span
                className={`w-2 h-2 rounded-full shrink-0 ${
                  isCloudConfigured ? 'bg-emerald-400' : 'bg-slate-400'
                }`}
              />
            </div>
          </div>
        </div>
      </aside>

      {/* Col 3 + Col 4: Central Audit Workspace + Right Contextual Inspector */}
      <div className="flex-1 min-w-0 md:pl-72 xl:pr-72 flex flex-col min-h-screen">
        {/* Sticky Top Header (Money Expense Style) */}
        <header className="sticky top-0 z-20 bg-white/90 dark:bg-slate-900/90 backdrop-blur-md border-b border-slate-200 dark:border-slate-800 px-3 sm:px-4 py-3 flex items-center justify-between gap-2">
          <div className="flex items-center gap-2 min-w-0 flex-1 md:hidden">
            <div className="w-8 h-8 shrink-0 rounded-lg bg-emerald-600 text-white flex items-center justify-center">
              <Car className="w-4 h-4" />
            </div>
            <div className="min-w-0">
              <h1 className="font-bold text-[13px] text-slate-900 dark:text-slate-100 leading-tight truncate">
                CarHub
              </h1>
              <p className="text-[11px] text-emerald-600 dark:text-emerald-400 font-medium truncate">
                ปีบัญชี {dataset.activeYear}
              </p>
            </div>
          </div>

          <div className="hidden md:flex items-center gap-3">
            <h2 className="text-lg font-bold text-slate-900 dark:text-slate-100">
              {navItems.find((i) => i.id === activeView)?.label}
            </h2>
            <span className="text-xs text-slate-400">{lastSyncLabel}</span>
          </div>

          <div className="shrink-0 flex items-center gap-1.5 sm:gap-2">
            {vehicles.length > 0 && (
              <select
                aria-label="เลือกรถยนต์"
                value={activeVehicle.vehicleId}
                onChange={(e) => {
                  setSelectedVehicleId(e.target.value);
                  localStorage.setItem(STORAGE_KEYS.selectedVehicleId, e.target.value);
                }}
                className="h-9 px-2.5 rounded-xl text-xs font-medium bg-slate-100 dark:bg-slate-800 text-slate-700 dark:text-slate-200 border border-slate-200 dark:border-slate-700"
              >
                {vehicles.map((v) => (
                  <option key={v.vehicleId} value={v.vehicleId}>
                    {v.name} ({v.plateNumber})
                  </option>
                ))}
              </select>
            )}

            <select
              aria-label="เลือกปีสมุดงาน CarHub"
              value={dataset.activeYear}
              onChange={(e) => setDataset((prev) => switchActiveYear(prev, Number(e.target.value)))}
              className="h-9 px-2 rounded-xl text-xs font-semibold bg-slate-100 dark:bg-slate-800 text-slate-700 dark:text-slate-200 border border-slate-200 dark:border-slate-700"
            >
              {availableYears.map((yr) => (
                <option key={yr} value={yr}>
                  {yr}
                </option>
              ))}
            </select>

            <button
              type="button"
              onClick={() => setTheme((prev) => (prev === 'dark' ? 'light' : 'dark'))}
              title={theme === 'dark' ? 'เปลี่ยนเป็นโหมดสว่าง' : 'เปลี่ยนเป็นโหมดมืด'}
              className="inline-flex items-center justify-center h-9 w-9 rounded-xl bg-slate-100 dark:bg-slate-800 text-slate-700 dark:text-slate-200 hover:bg-slate-200 dark:hover:bg-slate-700 border border-transparent dark:border-slate-700 transition-colors cursor-pointer"
            >
              {theme === 'dark' ? (
                <Sun className="w-4 h-4 text-amber-400" />
              ) : (
                <Moon className="w-4 h-4 text-slate-700 dark:text-slate-200" />
              )}
            </button>

            <button
              type="button"
              onClick={() => void handleSync()}
              disabled={isSyncing}
              className={`inline-flex items-center justify-center gap-1.5 h-9 px-3 rounded-xl text-xs font-medium border transition-colors cursor-pointer ${
                isCloudConfigured
                  ? 'bg-emerald-50 dark:bg-emerald-950/50 text-emerald-700 dark:text-emerald-300 border-emerald-200 dark:border-emerald-800 hover:bg-emerald-100'
                  : 'bg-white dark:bg-slate-800 text-slate-700 dark:text-slate-200 border-slate-200 dark:border-slate-700 hover:bg-slate-50'
              }`}
              title="ซิงค์ข้อมูล 2 ทางกับมือถือและ Google Sheets"
            >
              {isSyncing ? (
                <>
                  <RefreshCw className="w-3.5 h-3.5 animate-spin text-emerald-600 dark:text-emerald-400" />
                  <span className="hidden sm:inline">กำลังซิงค์...</span>
                </>
              ) : isCloudConfigured ? (
                <>
                  <Cloud className="w-3.5 h-3.5 text-emerald-600 dark:text-emerald-400" />
                  <span className="hidden sm:inline">ซิงค์มือถือ</span>
                </>
              ) : (
                <>
                  <CloudOff className="w-3.5 h-3.5 text-slate-400" />
                  <span className="hidden sm:inline">ตั้งค่าซิงค์</span>
                </>
              )}
            </button>

            <PersonalOsSwitcher currentApp="car_hub" />

            <button
              type="button"
              onClick={() => setIsSettingsOpen(true)}
              className="inline-flex items-center justify-center gap-1.5 h-9 px-2.5 sm:px-3 rounded-xl text-xs font-semibold bg-slate-100 dark:bg-slate-800 text-slate-700 dark:text-slate-200 hover:bg-slate-200 dark:hover:bg-slate-700 border border-slate-200 dark:border-slate-700 transition-colors cursor-pointer"
              title="ตั้งค่า / อัปเดตแอป OTA / Drive"
              aria-label="ตั้งค่าและอัปเดตแอป OTA"
            >
              <Settings className="w-4 h-4" />
              <span className="hidden sm:inline">ตั้งค่า / OTA</span>
            </button>
          </div>
        </header>

        <main className="flex-1 p-4 md:p-6 pb-28 md:pb-8 max-w-6xl w-full mx-auto space-y-5">
        <AnimatePresence mode="wait">
          <motion.div
            key={activeView}
            initial={{ opacity: 0, y: 6 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: -4 }}
            transition={{ duration: 0.16, ease: 'easeOut' }}
            className="space-y-5"
          >
        {activeView === 'overview' && (
          <OverviewView
            yearData={currentYearData}
            vehicle={activeVehicle}
            showRolloverBanner={showRolloverBanner}
            targetRolloverYear={targetRolloverYear}
            isSyncing={isSyncing}
            isCloudConfigured={isCloudConfigured}
            onTriggerRollover={() => handleRollover(targetRolloverYear)}
            onDismissRolloverBanner={() =>
              setDataset((prev) => ({
                ...prev,
                dismissedRolloverPromptYear: targetRolloverYear,
              }))
            }
            onSwitchWorkspace={setActiveView}
            onOpenAddFuel={() => setIsAddFuelOpen(true)}
            onOpenEditVehicle={() => setVehicleModalMode('edit')}
            onOpenAddVehicle={() => setVehicleModalMode('add')}
            onQuickSaveParking={handleQuickSaveParking}
            onReconcileTrips={handleReconcileTrips}
            onSyncNow={() => void handleSync()}
            onToast={showToast}
          />
        )}

        {activeView === 'fuel' && (
          <FuelView
            vehicle={activeVehicle}
            fuelLogs={currentYearData.fuelLogs}
            tripLogs={currentYearData.tripLogs}
            onOpenAddFuel={() => setIsAddFuelOpen(true)}
          />
        )}

        {activeView === 'trips' && (
          <TripsView
            vehicle={activeVehicle}
            trips={currentYearData.tripLogs}
            tollsOther={currentYearData.tollsOther}
            onReconcileTrips={handleReconcileTrips}
            onAddManualTrip={handleAddManualTrip}
            onAddTravelExpense={handleAddTravelExpense}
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
            onBatchAddMaintenance={handleBatchAddMaintenance}
            onDeleteSchedule={handleDeleteMaintenanceSchedule}
            onClearAllSchedules={handleClearAllMaintenanceSchedules}
            onDeleteMaintenanceLog={handleDeleteMaintenanceLog}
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
            onAddEmergencyDoc={handleAddEmergencyDoc}
            onDeleteEmergencyDoc={handleDeleteEmergencyDoc}
            onAddTaxInsuranceReminder={handleAddTaxInsuranceReminder}
            onSaveGeofence={handleSaveGeofence}
            onDeleteGeofence={handleDeleteGeofence}
            onToast={showToast}
          />
        )}
          </motion.div>
        </AnimatePresence>
        </main>
      </div>

      {/* Col 4: Right Contextual Audit & Money Expense Pending-Review Inspector (xl+ Desktop) */}
      <aside
        aria-label="แผงตรวจสอบยอดเงินรายคันและรายการรอบันทึก"
        className="hidden xl:flex xl:w-72 xl:fixed xl:inset-y-0 xl:right-0 z-20 flex-col justify-between p-4 border-l border-[var(--surface-border)] bg-[var(--surface-card)] overflow-y-auto"
      >
        <div className="space-y-4">
          {/* Vehicle Total Invested Bento Mint Card */}
          <div className="bento-mint rounded-[24px] p-4 space-y-2.5 shadow-xs">
            <div className="flex items-center justify-between">
              <span className="text-[11px] font-semibold text-[var(--bento-mint-muted)]">
                เงินที่ลงไปในคันนี้ ({dataset.activeYear})
              </span>
              <span className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-[var(--bento-mint-pill)] text-[var(--bento-mint-text)]">
                {activeVehicle.plateNumber}
              </span>
            </div>
            <div className="text-xl font-extrabold tracking-tight text-[var(--bento-mint-text)] tabular-nums">
              <AnimatedNumber value={vTotalInvested} format={formatThb} />
            </div>
            <div className="space-y-1 text-[11px] text-[var(--bento-mint-muted)] pt-1.5 border-t border-black/10 dark:border-white/15 tabular-nums">
              <div className="flex justify-between">
                <span>ค่าน้ำมัน / พลังงาน</span>
                <span className="font-semibold">{formatThb(vFuelSpent)}</span>
              </div>
              <div className="flex justify-between">
                <span>ค่าซ่อมบำรุง / อะไหล่</span>
                <span className="font-semibold">{formatThb(vMaintSpent)}</span>
              </div>
              <div className="flex justify-between">
                <span>ทางด่วน / อื่น ๆ</span>
                <span className="font-semibold">{formatThb(vTollsSpent)}</span>
              </div>
            </div>
          </div>

          {/* Parity & Shadow Quick Status */}
          <div className="rounded-xl p-3.5 bg-slate-100/80 dark:bg-[#191c2b] border border-slate-200 dark:border-white/10 space-y-2 text-xs">
            <div className="font-bold text-slate-900 dark:text-white">สถานะตรวจสอบด่วน</div>
            <div className="flex items-center justify-between text-[11px]">
              <span className="text-slate-500 dark:text-slate-400">ทริปจอรถรอเทียบ ODO</span>
              <button
                type="button"
                onClick={() => setActiveView('trips')}
                className={`font-bold tabular-nums cursor-pointer ${
                  vPendingTripsCount === 0 ? 'text-emerald-500' : 'text-amber-400 underline'
                }`}
              >
                {vPendingTripsCount === 0 ? 'ตรงกันแล้ว' : `${vPendingTripsCount} ทริป`}
              </button>
            </div>
            <div className="flex items-center justify-between text-[11px]">
              <span className="text-slate-500 dark:text-slate-400">เงาอะไหล่ใกล้ถึงรอบ (&ge;71%)</span>
              <button
                type="button"
                onClick={() => setActiveView('maintenance')}
                className={`font-bold tabular-nums cursor-pointer ${
                  dueShadowCount === 0 ? 'text-emerald-500' : 'text-rose-400 underline'
                }`}
              >
                {dueShadowCount} รายการ
              </button>
            </div>
          </div>

          {/* Pending-Review Money Expense Outbox Queue */}
          <div className="space-y-2">
            <div className="flex items-center justify-between gap-2">
              <h3 className="text-xs font-bold text-slate-900 dark:text-white truncate">
                คิวส่งเข้า Money Expense
              </h3>
              <span className="text-[10px] font-bold px-2 py-0.5 rounded-md bg-amber-500/15 text-amber-700 dark:text-amber-300 shrink-0">
                รอบันทึก
              </span>
            </div>
            <p className="text-[11px] text-slate-500 dark:text-slate-400 leading-snug">
              ตั้งต้นจาก CarHub เท่านั้น ไม่ลงบัญชีอัตโนมัติ (รอคุณแนบบิลใน Money Expense)
            </p>

            {pendingMoneyHubOutbox.length === 0 ? (
              <div className="rounded-xl p-3 bg-slate-100 dark:bg-white/[0.04] text-[11px] text-slate-400">
                ยังไม่มีรายการค่าใช้จ่ายที่ส่งรอบันทึก
              </div>
            ) : (
              <div className="space-y-1.5">
                {pendingMoneyHubOutbox.map((ev) => {
                  const cleanDetail = ev.title
                    .replace(`${activeVehicle.name} — `, '')
                    .replace(`${activeVehicle.name} `, '');
                  return (
                    <div
                      key={ev.externalRefId}
                      className="rounded-xl p-2.5 bg-slate-100 dark:bg-[#2d314a] border border-slate-200 dark:border-white/10 text-[11px]"
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span className="font-semibold text-slate-900 dark:text-white truncate">
                          {cleanDetail}
                        </span>
                        <span className="font-bold text-emerald-600 dark:text-emerald-300 tabular-nums shrink-0">
                          {formatThb(ev.amount)}
                        </span>
                      </div>
                      <div className="text-[10px] text-slate-500 dark:text-slate-400 truncate mt-0.5">
                        {ev.date} &bull; {ev.subCategory}
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        </div>

        <div className="pt-3 border-t border-slate-200 dark:border-white/10 text-[10px] text-slate-500 dark:text-slate-400">
          เงาแจ้งเตือนรอบอะไหล่ทำงานเฉพาะใน CarHub ไม่ส่งไปสร้างงบล่วงหน้าใน Money Expense
        </div>
      </aside>

      {/* Mobile Floating Frosted Pill Dock + Integrated Quick Add Fuel Button */}
      <div className="md:hidden fixed bottom-3 inset-x-3 z-30 pointer-events-none flex items-center justify-center gap-2">
        <nav className="pointer-events-auto flex-1 max-w-[340px] rounded-full bg-white/88 dark:bg-slate-900/88 backdrop-blur-xl border border-slate-200/80 dark:border-slate-700/70 shadow-lg shadow-slate-900/10 dark:shadow-black/45 p-1">
          <div className="grid grid-cols-5 h-13">
            {mobileNavItems.map((item) => {
              const Icon = item.icon;
              const isActive = activeView === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setActiveView(item.id)}
                  className={`relative flex flex-col items-center justify-center gap-0.5 rounded-full text-[10px] font-semibold transition-colors cursor-pointer ${
                    isActive
                      ? 'text-emerald-900 dark:text-emerald-200'
                      : 'text-slate-500 dark:text-slate-400'
                  }`}
                >
                  {isActive && (
                    <motion.span
                      layoutId="ch-mobile-nav-pill"
                      transition={BENTO_SPRING}
                      className="absolute inset-0 rounded-full bg-[var(--bento-mint-from)]/90 dark:bg-emerald-900/70 border border-[var(--bento-mint-border)]"
                    />
                  )}
                  <Icon
                    className={`relative z-10 w-4.5 h-4.5 ${
                      isActive ? 'text-emerald-900 dark:text-emerald-200' : 'text-slate-400 dark:text-slate-500'
                    }`}
                  />
                  <span className="relative z-10 truncate max-w-full px-0.5 leading-tight">{item.shortLabel}</span>
                </button>
              );
            })}
          </div>
        </nav>

        <motion.button
          type="button"
          whileTap={{ scale: 0.92 }}
          transition={BENTO_SPRING}
          onClick={() => setIsAddFuelOpen(true)}
          aria-label="บันทึกเติมน้ำมัน"
          className="pointer-events-auto shrink-0 w-13 h-13 rounded-full bg-[var(--cta-primary-bg)] hover:bg-[var(--cta-primary-hover)] text-[var(--cta-primary-text)] shadow-lg shadow-slate-900/20 flex items-center justify-center cursor-pointer"
        >
          <Plus className="w-6 h-6" />
        </motion.button>
      </div>

      <AddFuelModal
        isOpen={isAddFuelOpen}
        vehicle={activeVehicle}
        lastOdoKm={activeVehicle.currentOdoKm}
        onClose={() => setIsAddFuelOpen(false)}
        onSubmit={handleAddFuelLog}
      />

      <VehicleFormModal
        isOpen={vehicleModalMode !== null}
        mode={vehicleModalMode === 'edit' ? 'edit' : 'add'}
        initialVehicle={vehicleModalMode === 'edit' ? activeVehicle : undefined}
        defaultYear={dataset.activeYear}
        onClose={() => setVehicleModalMode(null)}
        onSubmit={handleSaveVehicleForm}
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
        googleAuth={googleAuth}
        desktopAuthStatus={desktopAuthStatus}
        isGoogleAuthBusy={isGoogleAuthBusy}
        isSyncing={isSyncing}
        onClose={() => setIsSettingsOpen(false)}
        onSave={(newId, newGas) => {
          setSpreadsheetId(newId);
          setGasUrl(newGas);
          localStorage.setItem(STORAGE_KEYS.sheetId, newId);
          localStorage.setItem(STORAGE_KEYS.gasUrl, newGas);
          setIsSettingsOpen(false);
          void handleSync(newId, newGas);
        }}
        onGoogleSignIn={(clientIdInput) => void handleGoogleSignIn(clientIdInput)}
        onGoogleSyncNow={() => void handleSync()}
        onGoogleSignOut={() => void handleGoogleSignOut()}
        onSaveGoogleClientSecret={async (secret) => {
          const next = await saveDesktopGoogleClientSecret(secret);
          setDesktopAuthStatus(next);
          showToast(
            secret.trim()
              ? 'บันทึก Google Client Secret แบบเข้ารหัสแล้ว — เข้าสู่ระบบ Gmail เพื่อรับ Refresh Token อัตโนมัติ'
              : 'ล้าง Google Client Secret เรียบร้อยแล้ว',
            'info'
          );
        }}
        onSwitchYear={(yr) => setDataset((prev) => switchActiveYear(prev, yr))}
        onTriggerRollover={handleRollover}
        onOpenFuelioImport={() => setIsFuelioOpen(true)}
        onResetDemoData={() => {
          setDataset(createDummyDataset());
          showToast('รีเซ็ตเป็นข้อมูล Dummy เริ่มต้นแล้ว', 'info');
        }}
        onToast={showToast}
      />
    </div>
    </MotionConfig>
  );
}

export default App;
