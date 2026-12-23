import { useEffect, useState } from 'react';
import { motion } from 'motion/react';
import {
  AlertTriangle,
  ArrowRight,
  Car,
  ExternalLink,
  Fuel,
  Gauge,
  Loader2,
  MapPin,
  RefreshCw,
  ShieldCheck,
  Sparkles,
  Wallet,
  Wrench,
} from 'lucide-react';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { calculateFuelConsumption } from '../../engines/fuelConsumption';
import {
  buildHubOutbox,
  computeLiveEstimatedOdo,
  evaluateScheduleStatus,
} from '../../engines/maintenanceForecast';
import {
  checkOdoSanity,
  isInitialOdoSpikeTrip,
  reconcileTripsWithOdo,
  resolveVehicleInitialOdoKm,
} from '../../engines/odoReconciliation';
import {
  calculateEvBreakeven,
  calculateTcoResaleSignal,
  evaluateTireAndBatteryAge,
} from '../../engines/vehicleEconomics';
import type {
  CarHubYearData,
  ParkingLog,
  ToastType,
  TripLog,
  Vehicle,
  WorkspaceView,
} from '../../types/carhub';
import { formatKm, formatNumber, formatThb, roundMoney } from '../../utils/formatters';
import { DesktopAnatomyXrayCard, resolveDesktopWearTier } from '../DesktopAnatomyXrayCard';
import { CRYSTAL_AXIS_TICK, CRYSTAL_GRID_STROKE, CRYSTAL_TOOLTIP_STYLE } from '../chartTheme';
import { AnimatedNumber, BENTO_SPRING } from '../motion/MotionPrimitives';

const POWERTRAIN_LABELS: Record<Vehicle['powertrain'], string> = {
  gasoline: 'เบนซิน / แก๊สโซฮอล์',
  diesel: 'ดีเซล',
  hybrid: 'ไฮบริด',
  ev: 'ไฟฟ้า 100% (EV)',
  motorcycle: 'มอเตอร์ไซค์',
};

const QUICK_PARKING_ZONES = ['ชั้น B1', 'ชั้น B2', 'ชั้น 2', 'ลานจอดกลางแจ้ง'];

interface OverviewViewProps {
  yearData: CarHubYearData;
  vehicle: Vehicle;
  showRolloverBanner: boolean;
  targetRolloverYear: number;
  isSyncing?: boolean;
  isCloudConfigured?: boolean;
  onTriggerRollover: () => void;
  onDismissRolloverBanner: () => void;
  onSwitchWorkspace: (view: WorkspaceView) => void;
  onOpenAddFuel: () => void;
  onOpenEditVehicle?: () => void;
  onOpenAddVehicle?: () => void;
  onQuickSaveParking: (spot: Omit<ParkingLog, 'parkingId' | 'vehicleId'>) => void;
  onReconcileTrips: (newConfirmedOdo: number, reconciledTrips: TripLog[], inferredInitialOdoKm?: number) => void;
  onSyncNow: () => void;
  onToast: (message: string, type?: ToastType) => void;
}

export function OverviewView({
  yearData,
  vehicle,
  showRolloverBanner,
  targetRolloverYear,
  isSyncing = false,
  isCloudConfigured = false,
  onTriggerRollover,
  onDismissRolloverBanner,
  onSwitchWorkspace,
  onOpenAddFuel,
  onOpenEditVehicle,
  onOpenAddVehicle,
  onQuickSaveParking,
  onReconcileTrips,
  onSyncNow,
  onToast,
}: OverviewViewProps) {
  const isEv = vehicle.powertrain === 'ev';
  const asOfDate = new Date().toISOString().slice(0, 10);
  const [evPriceGapInput, setEvPriceGapInput] = useState<number>(250_000);
  const [annualKmInput, setAnnualKmInput] = useState<number>(18_000);
  const [marketValueInput, setMarketValueInput] = useState<number>(450_000);

  const vFuel = yearData.fuelLogs.filter((f) => f.vehicleId === vehicle.vehicleId);
  const vTrips = yearData.tripLogs
    .filter((t) => t.vehicleId === vehicle.vehicleId)
    .filter((t) => !isInitialOdoSpikeTrip(t));
  const initialOdoKm = resolveVehicleInitialOdoKm(vehicle, vFuel, vTrips);
  const vMaint = yearData.maintenanceLogs.filter((m) => m.vehicleId === vehicle.vehicleId);
  const vTolls = yearData.tollsOther.filter((t) => t.vehicleId === vehicle.vehicleId);
  const vSchedules = yearData.maintenanceSchedules.filter(
    (s) => s.vehicleId === vehicle.vehicleId && s.active
  );
  const vDocs = yearData.emergencyDocs.filter(
    (d) => !d.vehicleId || d.vehicleId === vehicle.vehicleId
  );
  const activeParking = yearData.parkingLogs.find(
    (p) => p.vehicleId === vehicle.vehicleId && p.isActive
  );

  const fuelStats = calculateFuelConsumption(vFuel, vehicle);
  const liveOdoKm = computeLiveEstimatedOdo(vehicle.currentOdoKm, vTrips, vehicle.vehicleId);
  const pendingTrips = vTrips.filter((t) => !t.isReconciled);
  const pendingTripsKm = pendingTrips.reduce((acc, t) => acc + t.rawGpsKm, 0);

  // Quick Drawer States ('odo' | 'parking' | null)
  const [quickPanel, setQuickPanel] = useState<'odo' | 'parking' | null>(null);
  const [odoCheckpointInput, setOdoCheckpointInput] = useState<string>(
    String(Math.round(liveOdoKm))
  );
  const [parkingOdoInput, setParkingOdoInput] = useState<string>(
    String(Math.round(liveOdoKm))
  );
  const [parkingLocationInput, setParkingLocationInput] = useState<string>(
    activeParking?.locationName || 'อาคารจอดรถ'
  );
  const [parkingZoneInput, setParkingZoneInput] = useState<string>('ชั้น B1');
  const [parkingTimerMin, setParkingTimerMin] = useState<number>(120);
  const [isSubmittingQuick, setIsSubmittingQuick] = useState(false);

  useEffect(() => {
    const rounded = String(Math.round(liveOdoKm));
    setOdoCheckpointInput(rounded);
    setParkingOdoInput(rounded);
  }, [liveOdoKm, vehicle.vehicleId]);

  const allScheduleStatuses = vSchedules
    .filter((s) => s.category !== 'care_cleaning')
    .map((s) => evaluateScheduleStatus(s, liveOdoKm, asOfDate, vMaint))
    .sort((a, b) => b.progressPct - a.progressPct);

  // Periodic-only Shadow Forecast (strictly routine consumables — never on-demand repairs, never pushed to Money Expense)
  const periodicShadowItems = allScheduleStatuses.filter(
    (item) =>
      item.schedule.category === 'pm_scheduled' ||
      ['oil', 'น้ำมันเครื่อง', 'brake', 'เบรก', 'เบรค', 'เกียร์', 'transmission', 'หล่อเย็น', 'coolant', 'กรอง', 'filter'].some(
        (k) => item.schedule.title.toLowerCase().includes(k)
      )
  );

  const urgentMaintItems = allScheduleStatuses.filter(
    (item) => item.urgency === 'overdue' || item.urgency === 'due_soon'
  );
  const hasOverdueMaint = urgentMaintItems.some((item) => item.urgency === 'overdue');

  const fuelTotalCost = roundMoney(vFuel.reduce((s, f) => s + f.totalCost, 0));
  const maintTotalCost = roundMoney(vMaint.reduce((s, m) => s + m.totalCost, 0));
  const tollsTotalCost = roundMoney(vTolls.reduce((s, t) => s + t.amount, 0));
  const grandTotalCost = roundMoney(fuelTotalCost + maintTotalCost + tollsTotalCost);

  const drivenSinceInitial = initialOdoKm > 0 ? Math.max(0, liveOdoKm - initialOdoKm) : 0;
  const tripDistanceTotal = roundMoney(vTrips.reduce((s, t) => s + (t.adjustedOdoKm || t.rawGpsKm), 0));
  const effectiveKm =
    fuelStats.totalDistanceKm > 0
      ? fuelStats.totalDistanceKm
      : Math.max(drivenSinceInitial, tripDistanceTotal);
  const tcoBahtPerKm = effectiveKm > 0 ? roundMoney(grandTotalCost / effectiveKm) : 0;
  const fuelBahtPerKm = effectiveKm > 0 ? roundMoney(fuelTotalCost / effectiveKm) : 0;
  const maintBahtPerKm = effectiveKm > 0 ? roundMoney(maintTotalCost / effectiveKm) : 0;
  const tollsBahtPerKm = effectiveKm > 0 ? roundMoney(tollsTotalCost / effectiveKm) : 0;

  const hubOutboxCount = buildHubOutbox({
    year: yearData.year,
    vehicles: yearData.vehicles,
    fuelLogs: yearData.fuelLogs,
    maintenanceLogs: yearData.maintenanceLogs,
    tollsOther: yearData.tollsOther,
  }).length;

  const tcoChartData = [
    { name: isEv ? 'ค่าไฟ EV' : 'ค่าน้ำมัน', cost: fuelTotalCost, bahtPerKm: fuelBahtPerKm, color: '#38BDF8' },
    { name: 'ซ่อมบำรุง', cost: maintTotalCost, bahtPerKm: maintBahtPerKm, color: '#34D399' },
    { name: 'ค่าเดินทาง/ทางด่วน', cost: tollsTotalCost, bahtPerKm: tollsBahtPerKm, color: '#A78BFA' },
  ];

  const commitQuickOdoUpdate = (newOdo: number) => {
    const res = reconcileTripsWithOdo({
      vehicleId: vehicle.vehicleId,
      lastConfirmedOdoKm: vehicle.currentOdoKm,
      newConfirmedOdoKm: newOdo,
      pendingTrips,
    });
    const reconciledById = new Map(res.reconciledTrips.map((t) => [t.tripId, t]));
    const mergedTrips = [
      ...vTrips.map((t) => reconciledById.get(t.tripId) || t),
      ...res.reconciledTrips.filter(
        (t) => !vTrips.some((existing) => existing.tripId === t.tripId)
      ),
    ];
    onReconcileTrips(newOdo, mergedTrips, res.inferredInitialOdoKm);
    return res;
  };

  const handleQuickOdoSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmittingQuick) return;
    const newOdo = Number(odoCheckpointInput);
    if (!Number.isFinite(newOdo) || newOdo <= vehicle.currentOdoKm) {
      onToast(
        `กรุณาระบุเลขไมล์หน้าปัดที่มากกว่าไมล์ยืนยันล่าสุด (${formatKm(vehicle.currentOdoKm)})`,
        'error'
      );
      return;
    }

    if (vehicle.currentOdoKm > 0) {
      const sanity = checkOdoSanity({
        lastOdoKm: vehicle.currentOdoKm,
        newOdoKm: newOdo,
      });
      const blockingError = sanity.find((s) => s.severity === 'error');
      if (blockingError) {
        onToast(blockingError.messageTh, 'error');
        return;
      }
    }

    setIsSubmittingQuick(true);
    try {
      const res = commitQuickOdoUpdate(newOdo);
      setQuickPanel(null);
      if (res.inferredInitialOdoKm && res.deltaOdoKm === 0) {
        onToast(
          `ตั้งเลขไมล์เริ่มต้นรถเป็น ${formatKm(res.inferredInitialOdoKm)} แล้ว (ไม่นับเป็นระยะทางวิ่งในกราฟ)`,
          'success'
        );
      } else {
        onToast(
          `อัปเดตเลขไมล์หน้าปัดเป็น ${formatKm(newOdo)} สำเร็จ (Δ ${formatNumber(res.deltaOdoKm, 1)} km)`,
          'success'
        );
      }
    } finally {
      setIsSubmittingQuick(false);
    }
  };

  const handleQuickParkingSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmittingQuick) return;

    const trimmedOdo = parkingOdoInput.trim();
    const parsedOdo = trimmedOdo !== '' ? Number(trimmedOdo) : null;
    if (parsedOdo !== null && (!Number.isFinite(parsedOdo) || parsedOdo <= 0)) {
      onToast('กรุณาระบุเลขไมล์ ODO ที่จอดเป็นตัวเลขมากกว่า 0 หรือเว้นว่างไว้', 'error');
      return;
    }
    const shouldUpdateOdo =
      parsedOdo !== null &&
      (Math.abs(parsedOdo - vehicle.currentOdoKm) >= 0.05 || pendingTrips.length > 0);
    if (shouldUpdateOdo && parsedOdo !== null && vehicle.currentOdoKm > 0) {
      const sanity = checkOdoSanity({
        lastOdoKm: vehicle.currentOdoKm,
        newOdoKm: parsedOdo,
      });
      const blockingError = sanity.find((s) => s.severity === 'error');
      if (blockingError) {
        onToast(blockingError.messageTh, 'error');
        return;
      }
    }

    setIsSubmittingQuick(true);
    try {
      const savedLoc = parkingLocationInput.trim() || 'จุดจอดรถล่าสุด';
      const savedZone = parkingZoneInput.trim() || 'ชั้น B1';
      onQuickSaveParking({
        parkedAt: new Date().toISOString(),
        locationName: savedLoc,
        floorZonePillar: savedZone,
        lat: activeParking?.lat ?? 13.7563,
        lng: activeParking?.lng ?? 100.5018,
        timerMinutes: parkingTimerMin > 0 ? parkingTimerMin : undefined,
        parkingFee: 0,
        isActive: true,
      });
      if (shouldUpdateOdo && parsedOdo !== null) {
        commitQuickOdoUpdate(parsedOdo);
      }
      setQuickPanel(null);
      onToast(
        shouldUpdateOdo && parsedOdo !== null
          ? `บันทึกจุดจอดรถ "${savedLoc}" (${savedZone}) และปรับ ODO เป็น ${formatKm(parsedOdo)} แล้ว`
          : `บันทึกจุดจอดรถ "${savedLoc}" (${savedZone}) แล้ว`,
        'success'
      );
    } finally {
      setIsSubmittingQuick(false);
    }
  };

  return (
    <div className="space-y-5">
      {showRolloverBanner && (
        <div className="crystal-card crystal-card-champagne rounded-2xl p-4 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="flex items-start gap-3">
            <Sparkles className="w-5 h-5 text-amber-300 shrink-0 mt-0.5" />
            <div>
              <h3 className="text-sm font-semibold text-amber-200">
                พร้อมขึ้นปีใหม่ {targetRolloverYear}_CarHub แล้ว!
              </h3>
              <p className="text-xs text-slate-600 dark:text-slate-300 mt-0.5">
                ยกยอดรถยนต์, เลขไมล์ล่าสุด, ตารางซ่อมบำรุง, พื้นที่ Geofences และเอกสารฉุกเฉินไปยังสมุดงานปี{' '}
                {targetRolloverYear} โดยเก็บข้อมูลปี {yearData.year} ไว้เป็น Archive
              </p>
            </div>
          </div>
          <div className="flex items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={onDismissRolloverBanner}
              className="crystal-btn-ghost rounded-xl px-3.5 py-2 min-h-10 text-xs cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
            >
              ไว้ทีหลัง
            </button>
            <button
              type="button"
              onClick={onTriggerRollover}
              className="crystal-btn-primary rounded-xl px-4 py-2 min-h-10 text-xs font-semibold cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
            >
              ยกยอดสู่ปี {targetRolloverYear} ทันที
            </button>
          </div>
        </div>
      )}

      {/* Desktop Core Job 1 & 2: Mobile <-> Head-Unit Data Parity Audit + Periodic Shadow Forecast */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4">
        <section
          aria-label="ตรวจสอบความตรงกันของข้อมูลมือถือและจอรถ"
          className="crystal-card rounded-2xl p-5 lg:col-span-6 space-y-3.5"
        >
          <div className="flex items-start justify-between gap-2">
            <div>
              <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                1) ตรวจข้อมูลตรงกัน (มือถือ &harr; จอรถ)
              </h3>
              <p className="text-xs text-slate-400">
                เช็กความสอดคล้องของเลขไมล์ ODO, ทริป GPS และข้อมูลซิงค์ล่าสุด
              </p>
            </div>
            <span
              className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold border shrink-0 ${
                pendingTrips.length === 0
                  ? 'bg-emerald-500/15 text-emerald-300 border-emerald-500/30'
                  : 'bg-amber-500/15 text-amber-300 border-amber-500/30'
              }`}
            >
              {pendingTrips.length === 0
                ? 'ข้อมูลตรงกัน 100%'
                : `รอเทียบไมล์ ${pendingTrips.length} ทริป`}
            </span>
          </div>

          <div className="divide-y divide-slate-200 dark:divide-white/[0.07] rounded-xl bg-slate-100/80 dark:bg-black/20 border border-slate-200 dark:border-white/10 px-3.5 py-1 text-xs">
            <div className="py-2.5 flex items-center justify-between gap-2">
              <span className="text-emerald-300 font-medium">🏁 เลขไมล์เริ่มต้น (Starting ODO)</span>
              <div className="flex items-center gap-2">
                <span className="font-bold text-emerald-300 tabular-nums">{formatKm(initialOdoKm)}</span>
                {onOpenEditVehicle && (
                  <button
                    type="button"
                    onClick={onOpenEditVehicle}
                    className="text-[11px] text-sky-300 hover:underline cursor-pointer"
                  >
                    แก้ไข
                  </button>
                )}
                {onOpenAddVehicle && (
                  <button
                    type="button"
                    onClick={onOpenAddVehicle}
                    className="text-[11px] text-emerald-300 hover:underline cursor-pointer"
                  >
                    +รถใหม่
                  </button>
                )}
              </div>
            </div>
            <div className="py-2.5 flex items-center justify-between gap-2">
              <span className="text-slate-400">เลขไมล์ยืนยันล่าสุด (หน้าปัด / มือถือ)</span>
              <span className="font-bold text-slate-900 dark:text-white tabular-nums">{formatKm(vehicle.currentOdoKm)}</span>
            </div>
            <div className="py-2.5 flex items-center justify-between gap-2">
              <span className="text-slate-400">เลขไมล์ประเมินรวมทริปจอรถ (ODO Est)</span>
              <span className="font-bold text-sky-300 tabular-nums">{formatKm(liveOdoKm)}</span>
            </div>
            <div className="py-2.5 flex items-center justify-between gap-2">
              <span className="text-slate-400">ทริป GPS รอปรับเทียบ / ค่าชดเชย</span>
              <span className="font-semibold text-slate-700 dark:text-slate-200 tabular-nums">
                {pendingTrips.length} ทริป ({formatNumber(pendingTripsKm, 1)} km) &bull; &times;
                {(vehicle.calibrationFactor || 1).toFixed(3)}
              </span>
            </div>
            <div className="py-2.5 flex items-center justify-between gap-2">
              <span className="text-slate-400">ข้อมูลบันทึกปี {yearData.year}</span>
              <span className="text-slate-600 dark:text-slate-300 tabular-nums">
                น้ำมัน {vFuel.length} &bull; ซ่อมบำรุง {vMaint.length} &bull; ทริป {vTrips.length}
              </span>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2 pt-0.5">
            <button
              type="button"
              onClick={() => setQuickPanel('odo')}
              className="crystal-btn-primary rounded-xl px-3 py-2 text-xs font-semibold cursor-pointer"
            >
              ปรับเทียบ ODO
            </button>
            <button
              type="button"
              onClick={() => onSwitchWorkspace('trips')}
              className="crystal-btn-ghost rounded-xl px-3 py-2 text-xs font-medium cursor-pointer"
            >
              ตรวจ/แก้ไขทริป
            </button>
            <button
              type="button"
              disabled={isSyncing}
              onClick={onSyncNow}
              className="crystal-btn-ghost rounded-xl px-3 py-2 text-xs font-medium inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${isSyncing ? 'animate-spin' : ''}`} />
              <span>ซิงค์ล่าสุด</span>
            </button>
          </div>
        </section>

        <section
          aria-label="เงาแจ้งเตือนรอบเปลี่ยนอะไหล่ตามระยะ"
          className="crystal-card rounded-2xl p-5 lg:col-span-6 flex flex-col justify-between gap-3.5 border border-dashed border-sky-400/35"
        >
          <div className="space-y-3.5">
            <div className="flex items-start justify-between gap-2">
              <div>
                <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                  2) เงาแจ้งเตือนอะไหล่ตามรอบ (Shadow Forecast)
                </h3>
                <p className="text-xs text-slate-400">
                  แสดงเฉพาะชิ้นส่วนเปลี่ยนตามรอบ (น้ำมันเครื่อง &bull; เบรก &bull; เกียร์ &bull; กรอง)
                </p>
              </div>
              <span className="px-2.5 py-1 rounded-lg text-[11px] font-semibold bg-sky-500/15 text-sky-600 dark:text-sky-300 border border-sky-500/30 shrink-0">
                ไม่ส่งกวน Money Expense
              </span>
            </div>

            {periodicShadowItems.length === 0 ? (
              <div className="rounded-xl p-4 bg-slate-100/80 dark:bg-black/20 border border-dashed border-slate-300 dark:border-white/10 text-xs text-slate-600 dark:text-slate-300 leading-relaxed">
                ยังไม่มีรายการอะไหล่ตามรอบ กดไปที่หน้า &ldquo;ซ่อมบำรุง&rdquo; เพื่อตั้งรอบน้ำมันเครื่อง / เบรก / เกียร์
              </div>
            ) : (
            <div className="space-y-2 max-h-48 overflow-y-auto pr-1">
              {periodicShadowItems.slice(0, 5).map((item) => {
                const wearPct = Math.max(0, Math.round(item.progressPct));
                const tier = resolveDesktopWearTier(wearPct);
                const remText = [
                  item.remainingKm !== null
                    ? item.remainingKm <= 0
                      ? `เกิน ${formatNumber(Math.abs(item.remainingKm), 0)} กม.`
                      : `อีก ${formatNumber(item.remainingKm, 0)} กม.`
                    : null,
                  item.remainingDays !== null
                    ? item.remainingDays <= 0
                      ? `เกิน ${Math.abs(item.remainingDays)} วัน`
                      : `อีก ${item.remainingDays} วัน`
                    : null,
                ]
                  .filter(Boolean)
                  .join(' • ');
                return (
                  <div
                    key={item.schedule.scheduleId}
                    className="rounded-xl px-3.5 py-2.5 bg-slate-100/80 dark:bg-black/20 border border-dashed border-slate-300 dark:border-white/15 flex items-center justify-between gap-3 text-xs"
                  >
                    <div className="min-w-0">
                      <div className="font-semibold text-slate-900 dark:text-white truncate flex items-center gap-2">
                        <span
                          className="inline-block w-2 h-2 rounded-full shrink-0"
                          style={{ backgroundColor: tier.hex }}
                        />
                        <span className="truncate">{item.schedule.title}</span>
                      </div>
                      <div className="text-[11px] text-slate-400 tabular-nums mt-0.5">
                        ใช้ไป {wearPct}% &bull; {remText || 'ติดตามตามรอบ'}
                      </div>
                    </div>
                    <div className="text-right shrink-0 tabular-nums">
                      <div className="text-xs font-bold text-slate-700 dark:text-slate-200">
                        {item.estimatedCost > 0 ? `เงา ~${formatThb(item.estimatedCost)}` : 'แจ้งเตือนรอบ'}
                      </div>
                      <div className="text-[10px]" style={{ color: tier.hex }}>
                        {wearPct <= 35 ? '0–35% เขียว' : wearPct <= 70 ? '36–70% เหลือง' : '71%+ แดง'}
                      </div>
                    </div>
                  </div>
                );
                })}
              </div>
            )}
          </div>

          <div className="flex items-center justify-between gap-2 pt-0.5 text-[11px] text-slate-400">
            <span>เป็นเพียงเงาเตือนล่วงหน้าใน CarHub เท่านั้น</span>
            <button
              type="button"
              onClick={() => onSwitchWorkspace('maintenance')}
              className="text-sky-300 hover:text-sky-200 font-semibold inline-flex items-center gap-1 cursor-pointer"
            >
              <span>แก้ไขรอบอะไหล่</span>
              <ArrowRight className="w-3.5 h-3.5" />
            </button>
          </div>
        </section>
      </div>

      <DesktopAnatomyXrayCard
        vehicle={vehicle}
        schedules={yearData.maintenanceSchedules}
        logs={yearData.maintenanceLogs}
        liveOdoKm={liveOdoKm}
        totalSpentBaht={grandTotalCost}
        compact
        onOpenMaintenance={() => onSwitchWorkspace('maintenance')}
      />

      {/* Primary Vehicle Hero Summary + KPI Strip */}
      <section aria-label="สรุปข้อมูลรถยนต์หลัก" className="crystal-card rounded-2xl p-5 space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="w-11 h-11 rounded-2xl bg-emerald-600/15 border border-emerald-500/30 flex items-center justify-center text-emerald-400 shrink-0">
              <Car className="w-6 h-6" />
            </div>
            <div>
              <div className="flex items-center gap-2 flex-wrap">
                <h2 className="text-base font-bold text-slate-900 dark:text-white">{vehicle.name}</h2>
                <span className="px-2.5 py-0.5 rounded-lg text-xs font-semibold bg-emerald-500/15 text-emerald-300 border border-emerald-500/25">
                  {vehicle.plateNumber}
                </span>
                <span className="px-2 py-0.5 rounded-lg text-[11px] bg-slate-100/80 dark:bg-white/5 text-slate-600 dark:text-slate-300 border border-slate-200 dark:border-white/10">
                  {POWERTRAIN_LABELS[vehicle.powertrain]}
                </span>
              </div>
              <p className="text-xs text-slate-400 mt-0.5 tabular-nums">
                {vehicle.makeModel} &bull; อัตราปรับเทียบ GPS ×{(vehicle.calibrationFactor || 1).toFixed(3)} &bull; ลมยางมาตรฐาน{' '}
                {vehicle.frontPsiTarget}/{vehicle.rearPsiTarget} PSI
              </p>
            </div>
          </div>

          {activeParking && (
            <a
              href={`https://maps.google.com/?q=${activeParking.lat},${activeParking.lng}`}
              target="_blank"
              rel="noreferrer"
              className="crystal-well rounded-xl px-3 py-2 text-xs inline-flex items-center gap-2 hover:border-emerald-500/40 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
            >
              <MapPin className="w-4 h-4 text-sky-300 shrink-0" />
              <div className="min-w-0">
                <div className="font-semibold text-slate-900 dark:text-white truncate">
                  จอดอยู่ที่: {activeParking.locationName} ({activeParking.floorZonePillar})
                </div>
                <div className="text-[11px] text-sky-300 inline-flex items-center gap-1">
                  <span>นำทางเดินไปรถ</span>
                  <ExternalLink className="w-3 h-3" />
                </div>
              </div>
            </a>
          )}
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <motion.div
            initial={{ opacity: 0, y: 8 }}
            animate={{ opacity: 1, y: 0 }}
            transition={BENTO_SPRING}
            className="bento-sky rounded-[24px] p-4 space-y-1.5 shadow-2xs"
          >
            <div className="flex items-center justify-between text-xs font-semibold text-[var(--bento-sky-muted)]">
              <span>เลขไมล์ประเมินล่าสุด</span>
              <Gauge className="w-4 h-4" />
            </div>
            <div className="text-2xl font-extrabold tracking-tight text-[var(--bento-sky-text)] tabular-nums">
              <AnimatedNumber value={liveOdoKm} format={formatKm} />
            </div>
            <div className="text-[11px] text-[var(--bento-sky-muted)] tabular-nums">
              ยืนยันแล้ว {formatKm(vehicle.currentOdoKm)} + รอเทียบ GPS {formatNumber(pendingTripsKm, 1)} km
            </div>
          </motion.div>

          <motion.div
            initial={{ opacity: 0, y: 8 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ ...BENTO_SPRING, delay: 0.04 }}
            className="bento-mint rounded-[24px] p-4 space-y-1.5 shadow-2xs"
          >
            <div className="flex items-center justify-between text-xs font-semibold text-[var(--bento-mint-muted)]">
              <span>อัตราสิ้นเปลืองเฉลี่ย</span>
              <Fuel className="w-4 h-4" />
            </div>
            <div className="text-2xl font-extrabold tracking-tight text-[var(--bento-mint-text)] tabular-nums">
              <AnimatedNumber
                value={fuelStats.avgKmPerUnit}
                format={(n) => `${formatNumber(n, 2)} ${isEv ? 'กม./kWh' : 'กม./ลิตร'}`}
              />
            </div>
            <div className="text-[11px] text-[var(--bento-mint-muted)] tabular-nums">
              {isEv ? 'ค่าไฟ' : 'ค่าน้ำมัน'} ฿{formatNumber(fuelStats.avgBahtPerKm, 2)}/กม. ({fuelStats.segments.length} รายการ)
            </div>
          </motion.div>

          <motion.div
            initial={{ opacity: 0, y: 8 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ ...BENTO_SPRING, delay: 0.08 }}
            className="bento-peach rounded-[24px] p-4 space-y-1.5 shadow-2xs"
          >
            <div className="flex items-center justify-between text-xs font-semibold text-[var(--bento-peach-muted)]">
              <span>ต้นทุนรวมต่อกม. (TCO)</span>
              <Wallet className="w-4 h-4" />
            </div>
            <div className="text-2xl font-extrabold tracking-tight text-[var(--bento-peach-text)] tabular-nums">
              <AnimatedNumber value={tcoBahtPerKm} format={(n) => `฿${formatNumber(n, 2)}/กม.`} />
            </div>
            <div className="text-[11px] text-[var(--bento-peach-muted)] tabular-nums">
              ยอดรวมปี {yearData.year}: {formatThb(grandTotalCost)} (Outbox {hubOutboxCount} รายการ)
            </div>
          </motion.div>
        </div>

        {/* 1-Tap Everyday Driver Quick Action Strip (README Manual Tasks) */}
        <div className="pt-1 space-y-3">
          <div className="grid grid-cols-2 sm:grid-cols-5 gap-2.5">
            <button
              type="button"
              onClick={onOpenAddFuel}
              className="crystal-btn-primary rounded-xl px-3.5 py-3 min-h-12 text-xs font-semibold flex items-center justify-center gap-2 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
            >
              <Fuel className="w-4 h-4 shrink-0" />
              <span className="truncate">{isEv ? 'ชาร์จไฟ EV' : 'เติมน้ำมัน / ชาร์จไฟ'}</span>
            </button>

            <button
              type="button"
              aria-expanded={quickPanel === 'parking'}
              onClick={() => {
                if (quickPanel !== 'parking') {
                  setParkingOdoInput(String(Math.round(liveOdoKm)));
                }
                setQuickPanel((prev) => (prev === 'parking' ? null : 'parking'));
              }}
              className={`rounded-xl px-3.5 py-3 min-h-12 text-xs font-semibold flex items-center justify-center gap-2 cursor-pointer transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500 ${
                quickPanel === 'parking'
                  ? 'bg-sky-500/20 text-sky-200 border border-sky-400/50'
                  : 'crystal-btn-ghost'
              }`}
            >
              <MapPin className="w-4 h-4 text-sky-300 shrink-0" />
              <span className="truncate">บันทึกจุดจอดรถ</span>
            </button>

            <button
              type="button"
              aria-expanded={quickPanel === 'odo'}
              onClick={() => setQuickPanel((prev) => (prev === 'odo' ? null : 'odo'))}
              className={`rounded-xl px-3.5 py-3 min-h-12 text-xs font-semibold flex items-center justify-center gap-2 cursor-pointer transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500 ${
                quickPanel === 'odo'
                  ? 'bg-sky-500/20 text-sky-200 border border-sky-400/50'
                  : 'crystal-btn-ghost'
              }`}
            >
              <Gauge className="w-4 h-4 text-emerald-300 shrink-0" />
              <span className="truncate">อัปเดตเลขไมล์ ODO</span>
            </button>

            <button
              type="button"
              onClick={() => onSwitchWorkspace('parking')}
              className="crystal-btn-ghost rounded-xl px-3.5 py-3 min-h-12 text-xs font-semibold flex items-center justify-center gap-2 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
            >
              <ShieldCheck className="w-4 h-4 text-rose-400 shrink-0" />
              <span className="truncate">เอกสารฉุกเฉิน ({vDocs.length})</span>
            </button>

            <button
              type="button"
              disabled={isSyncing}
              onClick={onSyncNow}
              className="crystal-btn-ghost rounded-xl px-3.5 py-3 min-h-12 text-xs font-semibold col-span-2 sm:col-span-1 flex items-center justify-center gap-2 cursor-pointer disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
            >
              <RefreshCw
                className={`w-4 h-4 text-emerald-400 shrink-0 ${isSyncing ? 'animate-spin' : ''}`}
              />
              <span className="truncate">
                {isSyncing ? 'กำลังซิงค์...' : isCloudConfigured ? 'ซิงค์ข้อมูล' : 'ตั้งค่าซิงค์'}
              </span>
            </button>
          </div>

          {/* Inline 1-Tap ODO Checkpoint Drawer */}
          {quickPanel === 'odo' && (
            <form
              onSubmit={handleQuickOdoSubmit}
              className="crystal-well rounded-2xl p-4 border border-sky-400/30 space-y-3"
            >
              <div className="flex items-center justify-between gap-2 flex-wrap">
                <div className="text-xs font-semibold text-slate-900 dark:text-white">
                  อัปเดตเลขไมล์หน้าปัดจริง (ODO Checkpoint &amp; ปรับเทียบทริปอัตโนมัติ)
                </div>
                <span className="text-[11px] text-slate-400 tabular-nums">
                  ไมล์ยืนยันล่าสุด: {formatKm(vehicle.currentOdoKm)}
                </span>
              </div>
              <div className="flex items-center gap-1.5 flex-wrap">
                {[-5, -1, +1, +5, +20].map((delta) => (
                  <button
                    key={delta}
                    type="button"
                    onClick={() => {
                      const base = Number(odoCheckpointInput) || liveOdoKm;
                      const next = Math.max(vehicle.currentOdoKm, Math.round((base + delta) * 10) / 10);
                      setOdoCheckpointInput(String(next));
                    }}
                    className="px-2.5 py-1 min-h-8 rounded-lg text-[11px] font-semibold tabular-nums crystal-btn-ghost cursor-pointer"
                  >
                    {delta > 0 ? `+${delta} km` : `${delta} km`}
                  </button>
                ))}
              </div>
              <div className="flex flex-col sm:flex-row items-stretch sm:items-center gap-2">
                <input
                  type="number"
                  step="0.1"
                  aria-label="เลขไมล์หน้าปัดปัจจุบัน (กม.)"
                  value={odoCheckpointInput}
                  onChange={(e) => setOdoCheckpointInput(e.target.value)}
                  className="crystal-input rounded-xl px-3 py-2.5 min-h-11 text-xs flex-1 tabular-nums"
                />
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => setQuickPanel(null)}
                    className="crystal-btn-ghost rounded-xl px-3.5 py-2.5 min-h-11 text-xs cursor-pointer"
                  >
                    ยกเลิก
                  </button>
                  <button
                    type="submit"
                    disabled={isSubmittingQuick}
                    className="crystal-btn-primary rounded-xl px-4 py-2.5 min-h-11 text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50"
                  >
                    {isSubmittingQuick && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                    <span>บันทึกเลขไมล์หน้าปัด</span>
                  </button>
                </div>
              </div>
            </form>
          )}

          {/* Inline 1-Tap Quick Save Parking Drawer */}
          {quickPanel === 'parking' && (
            <form
              onSubmit={handleQuickParkingSubmit}
              className="crystal-well rounded-2xl p-4 border border-sky-400/30 space-y-3"
            >
              <div className="text-xs font-semibold text-slate-900 dark:text-white">
                บันทึกจุดจอดรถด่วน (ชั้น / โซน / เสาจอด &amp; ตัวตั้งเวลา)
              </div>
              <div className="flex items-center gap-1.5 flex-wrap">
                {QUICK_PARKING_ZONES.map((zone) => (
                  <button
                    key={zone}
                    type="button"
                    aria-selected={parkingZoneInput === zone}
                    onClick={() => setParkingZoneInput(zone)}
                    className={`px-2.5 py-1 min-h-8 rounded-lg text-[11px] font-semibold cursor-pointer ${
                      parkingZoneInput === zone
                        ? 'bg-emerald-600 text-white'
                        : 'crystal-btn-ghost'
                    }`}
                  >
                    {zone}
                  </button>
                ))}
              </div>
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
                <input
                  type="text"
                  aria-label="สถานที่จอดรถ"
                  value={parkingLocationInput}
                  onChange={(e) => setParkingLocationInput(e.target.value)}
                  placeholder="ชื่อสถานที่ เช่น ห้าง / อาคารจอด"
                  className="crystal-input rounded-xl px-3 py-2.5 min-h-11 text-xs"
                />
                <input
                  type="text"
                  aria-label="ชั้น โซน หรือเสาจอด"
                  value={parkingZoneInput}
                  onChange={(e) => setParkingZoneInput(e.target.value)}
                  placeholder="ชั้น / โซน / เสา เช่น ชั้น 2 เสา C4"
                  className="crystal-input rounded-xl px-3 py-2.5 min-h-11 text-xs"
                />
                <select
                  aria-label="ตั้งเวลาเตือนค่าจอดรถ"
                  value={parkingTimerMin}
                  onChange={(e) => setParkingTimerMin(Number(e.target.value))}
                  className="crystal-input rounded-xl px-3 py-2.5 min-h-11 text-xs tabular-nums"
                >
                  <option value={0}>ไม่ตั้งเวลาเตือน</option>
                  <option value={60}>เตือนจอดฟรี 60 นาที</option>
                  <option value={120}>เตือนจอดฟรี 120 นาที</option>
                  <option value={180}>เตือนจอดฟรี 180 นาที</option>
                </select>
              </div>
              <div className="pt-1 border-t border-slate-700/40 space-y-2">
                <div className="flex items-center justify-between gap-2 flex-wrap">
                  <span className="text-[11px] font-semibold text-sky-200">
                    เลขไมล์ ODO ที่จอด (กม.) — ปรับตามหน้าปัดได้ทันที
                  </span>
                  <span className="text-[11px] text-slate-400 tabular-nums">
                    ยืนยันล่าสุด: {formatKm(vehicle.currentOdoKm)} • คาดการณ์: {formatKm(liveOdoKm)}
                  </span>
                </div>
                <div className="flex items-center gap-1.5 flex-wrap">
                  {[-5, -1, +1, +5].map((delta) => (
                    <button
                      key={delta}
                      type="button"
                      onClick={() => {
                        const base = Number(parkingOdoInput) || liveOdoKm;
                        const next = Math.max(0, Math.round((base + delta) * 10) / 10);
                        setParkingOdoInput(String(next));
                      }}
                      className="px-2.5 py-1 min-h-8 rounded-lg text-[11px] font-semibold tabular-nums crystal-btn-ghost cursor-pointer"
                    >
                      {delta > 0 ? `+${delta} km` : `${delta} km`}
                    </button>
                  ))}
                  <input
                    type="number"
                    step="0.1"
                    aria-label="เลขไมล์ ODO ที่จอด (กม.)"
                    value={parkingOdoInput}
                    onChange={(e) => setParkingOdoInput(e.target.value)}
                    placeholder={String(Math.round(liveOdoKm))}
                    className="crystal-input rounded-xl px-3 py-2 min-h-10 text-xs flex-1 min-w-[140px] tabular-nums"
                  />
                </div>
              </div>
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setQuickPanel(null)}
                  className="crystal-btn-ghost rounded-xl px-3.5 py-2 min-h-10 text-xs cursor-pointer"
                >
                  ยกเลิก
                </button>
                <button
                  type="submit"
                  disabled={isSubmittingQuick}
                  className="crystal-btn-primary rounded-xl px-4 py-2 min-h-10 text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50"
                >
                  {isSubmittingQuick && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                  <span>บันทึกจุดจอดรถ</span>
                </button>
              </div>
            </form>
          )}
        </div>
      </section>

      {/* Maintenance Due Alerts Banner */}
      {urgentMaintItems.length > 0 && (
        <section
          aria-label="แจ้งเตือนรอบซ่อมบำรุงและต่ออายุ"
          className={`crystal-card rounded-2xl p-4 space-y-2.5 ${
            hasOverdueMaint ? 'crystal-card-coral' : 'crystal-card-champagne'
          }`}
        >
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <div className="flex items-center gap-2">
              {hasOverdueMaint ? (
                <AlertTriangle className="w-4 h-4 text-rose-400 shrink-0" />
              ) : (
                <Wrench className="w-4 h-4 text-amber-300 shrink-0" />
              )}
              <h3 className="text-sm font-semibold text-slate-900 dark:text-white">
                {hasOverdueMaint
                  ? `เลยกำหนด / ใกล้ถึงรอบซ่อมบำรุง (${urgentMaintItems.length} รายการ)`
                  : `ใกล้ถึงรอบซ่อมบำรุงและต่ออายุ (${urgentMaintItems.length} รายการ)`}
              </h3>
            </div>
            <button
              type="button"
              onClick={() => onSwitchWorkspace('maintenance')}
              className="crystal-btn-ghost rounded-xl px-3.5 py-2 min-h-10 text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
            >
              <span>จัดการซ่อมบำรุง</span>
              <ArrowRight className="w-3.5 h-3.5" />
            </button>
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-2">
            {urgentMaintItems.slice(0, 3).map((item) => {
              const kmText =
                item.remainingKm !== null
                  ? item.remainingKm <= 0
                    ? `เลย ${formatNumber(Math.abs(item.remainingKm), 0)} km`
                    : `อีก ${formatNumber(item.remainingKm, 0)} km`
                  : null;
              const dayText =
                item.remainingDays !== null
                  ? item.remainingDays <= 0
                    ? `เลย ${Math.abs(item.remainingDays)} วัน`
                    : `อีก ${item.remainingDays} วัน`
                  : null;
              const statusDetail = [kmText, dayText].filter(Boolean).join(' • ');
              return (
                <div
                  key={item.schedule.scheduleId}
                  className="crystal-well rounded-xl p-3 text-xs flex items-center justify-between gap-2"
                >
                  <div className="min-w-0">
                    <div className="font-semibold text-slate-900 dark:text-white truncate">{item.schedule.title}</div>
                    <div
                      className={`text-[11px] tabular-nums ${
                        item.urgency === 'overdue' ? 'text-rose-300 font-semibold' : 'text-amber-300'
                      }`}
                    >
                      {statusDetail || 'ถึงรอบตรวจเช็ก'}
                    </div>
                  </div>
                  {item.estimatedCost > 0 && (
                    <span className="text-xs font-semibold text-slate-600 dark:text-slate-300 tabular-nums shrink-0">
                      ~{formatThb(item.estimatedCost)}
                    </span>
                  )}
                </div>
              );
            })}
          </div>
        </section>
      )}

      {/* TCO Breakdown Chart */}
      <div className="crystal-card rounded-2xl p-5 space-y-4">
        <div className="flex items-center justify-between gap-2 flex-wrap">
          <div>
            <h2 className="text-sm font-semibold text-slate-900 dark:text-white">ค่าใช้จ่ายรถแยกตามหมวด (บาท และ บาท/กม.)</h2>
            <p className="text-xs text-slate-500 dark:text-slate-400">แยกเชื้อเพลิง/EV, ซ่อมบำรุง และค่าเดินทาง/ทางด่วน</p>
          </div>
          <button
            type="button"
            onClick={() => onSwitchWorkspace('fuel')}
            className="text-xs text-sky-600 dark:text-sky-300 hover:text-sky-500 dark:hover:text-sky-200 min-h-9 px-2 rounded-lg flex items-center gap-1 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
          >
            <span>ดูบันทึกเชื้อเพลิง</span>
            <ArrowRight className="w-3.5 h-3.5" />
          </button>
        </div>
        <div className="h-56">
          <ResponsiveContainer width="100%" height="100%">
            <BarChart data={tcoChartData} margin={{ top: 8, right: 12, left: 0, bottom: 0 }}>
              <CartesianGrid stroke={CRYSTAL_GRID_STROKE} vertical={false} />
              <XAxis dataKey="name" tick={CRYSTAL_AXIS_TICK} axisLine={false} tickLine={false} />
              <YAxis tick={CRYSTAL_AXIS_TICK} axisLine={false} tickLine={false} />
              <Tooltip
                contentStyle={CRYSTAL_TOOLTIP_STYLE}
                formatter={(value: number, _name, item) => [
                  `${formatThb(value)} (${formatNumber(item.payload.bahtPerKm, 2)} บาท/กม.)`,
                  'ยอดใช้จ่าย',
                ]}
              />
              <Bar dataKey="cost" radius={[8, 8, 0, 0]}>
                {tcoChartData.map((entry) => (
                  <Cell key={entry.name} fill={entry.color} />
                ))}
              </Bar>
            </BarChart>
          </ResponsiveContainer>
        </div>
      </div>

      {/* Scientist Mastery: EV Breakeven, Tire/Battery Age & TCO Resale Timing */}
      {(() => {
        const trailing12mMaint = vMaint.reduce((sum, m) => sum + (Number(m.totalCost) || 0), 0);
        const currentBahtPerKm = fuelStats.avgBahtPerKm > 0 ? fuelStats.avgBahtPerKm : 2.6;
        const evBe = calculateEvBreakeven({
          currentFuelBahtPerKm: currentBahtPerKm,
          annualKm: annualKmInput,
          currentAnnualMaintenance: trailing12mMaint > 0 ? trailing12mMaint : 12_000,
          evPriceGapThb: evPriceGapInput,
        });
        const ageAlerts = evaluateTireAndBatteryAge(vMaint, new Date());
        const tcoSignal = calculateTcoResaleSignal(trailing12mMaint, marketValueInput);

        return (
          <div className="crystal-card rounded-3xl p-5 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                  สุขภาพแบตเตอรี่ &amp; ยางรถ (เตือนตามอายุจริง)
                </h3>
                <p className="text-[11px] text-slate-500 dark:text-slate-400">
                  ต้นทุนจริง {formatNumber(currentBahtPerKm, 2)} บาท/กม. • ค่าซ่อมปีล่าสุด {formatThb(trailing12mMaint)}
                </p>
              </div>
              <span
                className={`text-[11px] font-bold px-2.5 py-1 rounded-full border ${
                  tcoSignal.signal === 'keep'
                    ? 'bg-emerald-50 dark:bg-emerald-950/60 text-emerald-700 dark:text-emerald-300 border-emerald-200 dark:border-emerald-800'
                    : tcoSignal.signal === 'watch'
                      ? 'bg-amber-50 dark:bg-amber-950/60 text-amber-700 dark:text-amber-300 border-amber-200 dark:border-amber-800'
                      : 'bg-rose-50 dark:bg-rose-950/60 text-rose-700 dark:text-rose-300 border-rose-200 dark:border-rose-800'
                }`}
              >
                {tcoSignal.labelTh} ({tcoSignal.maintenanceToValuePct}%)
              </span>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
              {ageAlerts.map((alert) => (
                <div key={alert.component} className="crystal-well rounded-2xl p-3 space-y-1">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-[11px] font-semibold text-slate-700 dark:text-slate-200">
                      {alert.labelTh}
                    </span>
                    <span
                      className={`text-[10px] font-bold px-2 py-0.5 rounded-full ${
                        alert.status === 'critical'
                          ? 'bg-rose-500/20 text-rose-600 dark:text-rose-400'
                          : alert.status === 'warning'
                            ? 'bg-amber-500/20 text-amber-600 dark:text-amber-400'
                            : alert.status === 'ok'
                              ? 'bg-emerald-500/20 text-emerald-600 dark:text-emerald-400'
                              : 'bg-slate-200 dark:bg-slate-500/15 text-slate-600 dark:text-slate-400'
                      }`}
                    >
                      {alert.ageMonths !== null ? `${alert.ageMonths} ด.` : 'ยังไม่มีข้อมูล'}
                    </span>
                  </div>
                  <div className="text-[11px] text-slate-500 dark:text-slate-400">{alert.noteTh}</div>
                </div>
              ))}
            </div>

            <details className="crystal-well rounded-2xl p-3.5 text-xs">
              <summary className="cursor-pointer font-semibold text-slate-800 dark:text-slate-100 flex flex-wrap items-center justify-between gap-2 list-none">
                <span>ลองคำนวณเทียบเปลี่ยนรถ EV / ความคุ้มค่าใช้ต่อ</span>
                <span className="text-[11px] font-semibold text-sky-600 dark:text-sky-400">
                  {evBe.verdictTh}
                </span>
              </summary>
              <div className="mt-3 space-y-3">
                <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
                  <label className="block space-y-1 text-[11px] text-slate-500 dark:text-slate-400">
                    <span>ส่วนต่างราคารถ EV (บาท)</span>
                    <input
                      type="number"
                      value={evPriceGapInput}
                      onChange={(e) => setEvPriceGapInput(Math.max(0, Number(e.target.value)))}
                      className="crystal-input rounded-xl px-3 py-1.5 text-xs w-full"
                    />
                  </label>
                  <label className="block space-y-1 text-[11px] text-slate-500 dark:text-slate-400">
                    <span>ระยะขับต่อปี (กม.)</span>
                    <input
                      type="number"
                      value={annualKmInput}
                      onChange={(e) => setAnnualKmInput(Math.max(0, Number(e.target.value)))}
                      className="crystal-input rounded-xl px-3 py-1.5 text-xs w-full"
                    />
                  </label>
                  <label className="block space-y-1 text-[11px] text-slate-500 dark:text-slate-400">
                    <span>ราคาประเมินรถปัจจุบัน (บาท)</span>
                    <input
                      type="number"
                      value={marketValueInput}
                      onChange={(e) => setMarketValueInput(Math.max(1, Number(e.target.value)))}
                      className="crystal-input rounded-xl px-3 py-1.5 text-xs w-full"
                    />
                  </label>
                </div>
                <p className="text-[11px] text-slate-600 dark:text-slate-300">
                  ประหยัดพลังงาน + ซ่อม ~{formatThb(evBe.totalAnnualSaving)}/ปี (EV ~{formatNumber(evBe.evBahtPerKm, 2)} บ./กม.) • {tcoSignal.adviceTh}
                </p>
              </div>
            </details>
          </div>
        );
      })()}
    </div>
  );
}
