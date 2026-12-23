import {
  Activity,
  Calendar,
  Car,
  FileSpreadsheet,
  Fuel,
  LayoutDashboard,
  MapPin,
  Plus,
  RefreshCw,
  Route,
  Settings,
  Wrench,
} from 'lucide-react';
import type { Vehicle, WorkspaceView } from '../types/carhub';
import { CARHUB_DESKTOP_VERSION } from '../services/carhubOtaService';
import { DEFAULT_SPREADSHEET_ID, getWorkbookNameForYear } from '../utils/constants';

interface HeaderProps {
  spreadsheetId: string;
  lastSyncLabel: string;
  isSyncing: boolean;
  vehicles: Vehicle[];
  selectedVehicleId: string;
  onSelectVehicle: (vehicleId: string) => void;
  activeYear: number;
  availableYears: number[];
  onSwitchYear: (year: number) => void;
  activeView: WorkspaceView;
  onSwitchWorkspace: (view: WorkspaceView) => void;
  counts: {
    fuel: number;
    trips: number;
    maintenance: number;
    dtcActive: number;
    parking: number;
  };
  onSync: () => void;
  onOpenAddFuel: () => void;
  onOpenFuelioImport: () => void;
  onOpenSettings: () => void;
}

export function Header({
  spreadsheetId,
  lastSyncLabel,
  isSyncing,
  vehicles,
  selectedVehicleId,
  onSelectVehicle,
  activeYear,
  availableYears,
  onSwitchYear,
  activeView,
  onSwitchWorkspace,
  counts,
  onSync,
  onOpenAddFuel,
  onOpenFuelioImport,
  onOpenSettings,
}: HeaderProps) {
  const isConfigured =
    Boolean(spreadsheetId) && spreadsheetId !== DEFAULT_SPREADSHEET_ID;

  const navItems: Array<{
    id: WorkspaceView;
    label: string;
    icon: typeof LayoutDashboard;
    badge?: number;
  }> = [
    { id: 'overview', label: 'ภาพรวมรถ', icon: LayoutDashboard },
    { id: 'fuel', label: 'เติมน้ำมัน / ชาร์จไฟ', icon: Fuel, badge: counts.fuel },
    { id: 'trips', label: 'เดินทาง & ค่าทางด่วน', icon: Route, badge: counts.trips },
    { id: 'maintenance', label: 'ซ่อมบำรุง & ลมยาง', icon: Wrench, badge: counts.maintenance },
    { id: 'obd', label: 'OBD-II & DTC', icon: Activity, badge: counts.dtcActive || undefined },
    { id: 'parking', label: 'จอดรถ & เอกสารฉุกเฉิน', icon: MapPin, badge: counts.parking },
  ];

  return (
    <header className="sticky top-0 z-40 crystal-header px-4 sm:px-6 py-3">
      <div className="max-w-7xl mx-auto flex flex-col gap-3">
        <div className="flex items-center justify-between gap-3 flex-wrap">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-2xl bg-sky-100 dark:bg-sky-500/20 border border-sky-200 dark:border-sky-300/40 flex items-center justify-center shadow-sm">
              <Car className="w-5 h-5 text-sky-700 dark:text-sky-300" />
            </div>
            <div>
              <div className="flex items-center gap-2 flex-wrap">
                <h1 className="text-base sm:text-lg font-bold tracking-tight text-slate-900 dark:text-white">
                  CarHub Crystal
                </h1>
                <span className="text-[10px] font-semibold uppercase tracking-wider px-2 py-0.5 rounded-full bg-sky-100 dark:bg-sky-400/15 text-sky-800 dark:text-sky-300 border border-sky-200 dark:border-sky-400/30 tabular-nums">
                  v{CARHUB_DESKTOP_VERSION}
                </span>
                <span className="text-[10px] font-semibold px-2 py-0.5 rounded-full bg-emerald-100 dark:bg-emerald-400/15 text-emerald-800 dark:text-emerald-300 border border-emerald-200 dark:border-emerald-400/30">
                  {getWorkbookNameForYear(activeYear)}
                </span>
              </div>
              <p className="text-[11px] text-slate-600 dark:text-slate-400">
                {lastSyncLabel} &bull;{' '}
                <span className={isConfigured ? 'text-emerald-700 dark:text-emerald-300' : 'text-amber-700 dark:text-amber-300'}>
                  {isConfigured ? 'Google Sheets Connected' : 'Local / Demo Mode'}
                </span>
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2 flex-wrap">
            {vehicles.length > 0 && (
              <select
                aria-label="เลือกรถยนต์"
                value={selectedVehicleId}
                onChange={(e) => onSelectVehicle(e.target.value)}
                className="crystal-input rounded-xl px-2.5 py-1.5 text-xs font-medium"
              >
                {vehicles.map((v) => (
                  <option key={v.vehicleId} value={v.vehicleId}>
                    {v.name} ({v.plateNumber})
                  </option>
                ))}
              </select>
            )}

            <div className="flex items-center gap-1 crystal-well rounded-xl px-2 py-1">
              <Calendar className="w-3.5 h-3.5 text-sky-700 dark:text-sky-300" />
              <select
                aria-label="เลือกปีสมุดงาน CarHub"
                value={activeYear}
                onChange={(e) => onSwitchYear(Number(e.target.value))}
                className="bg-transparent text-xs font-semibold text-slate-800 dark:text-slate-100 focus:outline-none cursor-pointer"
              >
                {availableYears.map((yr) => (
                  <option key={yr} value={yr} className="bg-white dark:bg-slate-900 text-slate-900 dark:text-slate-100">
                    {yr}
                  </option>
                ))}
              </select>
            </div>

            <button
              type="button"
              onClick={onOpenAddFuel}
              className="crystal-btn-primary rounded-xl px-3 py-1.5 text-xs font-semibold flex items-center gap-1.5 cursor-pointer"
            >
              <Plus className="w-3.5 h-3.5" />
              <span>บันทึกเติมน้ำมัน</span>
            </button>

            <button
              type="button"
              onClick={onOpenFuelioImport}
              className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-medium flex items-center gap-1.5 cursor-pointer"
            >
              <FileSpreadsheet className="w-3.5 h-3.5 text-emerald-700 dark:text-emerald-300" />
              <span>นำเข้า Fuelio CSV</span>
            </button>

            <button
              type="button"
              onClick={onSync}
              disabled={isSyncing}
              className="crystal-btn-ghost rounded-xl px-2.5 py-1.5 text-xs font-medium flex items-center gap-1.5 cursor-pointer disabled:opacity-50"
              title="ซิงค์ข้อมูล"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${isSyncing ? 'animate-spin text-sky-300' : ''}`} />
            </button>

            <button
              type="button"
              onClick={onOpenSettings}
              className="crystal-btn-ghost rounded-xl px-2.5 py-1.5 text-xs font-semibold flex items-center gap-1.5 cursor-pointer"
              title="ตั้งค่า & อัปเดตแอป OTA"
              aria-label="ตั้งค่าและอัปเดตแอป OTA"
            >
              <Settings className="w-3.5 h-3.5" />
              <span>ตั้งค่า / OTA</span>
            </button>
          </div>
        </div>

        <nav className="flex items-center gap-1.5 overflow-x-auto pb-0.5">
          {navItems.map((item) => {
            const Icon = item.icon;
            const active = activeView === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => onSwitchWorkspace(item.id)}
                className={`px-3 py-1.5 rounded-xl text-xs font-medium flex items-center gap-1.5 whitespace-nowrap transition cursor-pointer ${
                  active
                    ? 'bg-emerald-100 dark:bg-sky-400/20 text-emerald-900 dark:text-sky-200 border border-emerald-300 dark:border-sky-400/40 shadow-sm'
                    : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-slate-200 hover:bg-slate-100 dark:hover:bg-white/[0.04] border border-transparent'
                }`}
              >
                <Icon className="w-3.5 h-3.5" />
                <span>{item.label}</span>
                {item.badge !== undefined && item.badge > 0 && (
                  <span className="px-1.5 py-0.2 rounded-full text-[10px] bg-slate-200/70 dark:bg-white/10 text-slate-700 dark:text-slate-200 tabular-nums">
                    {item.badge}
                  </span>
                )}
              </button>
            );
          })}
        </nav>
      </div>
    </header>
  );
}
