import {
  ArrowRight,
  Fuel,
  Gauge,
  Sparkles,
  Wallet,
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
} from '../../engines/maintenanceForecast';
import type { CarHubYearData, Vehicle, WorkspaceView } from '../../types/carhub';
import { formatKm, formatNumber, formatThb, roundMoney } from '../../utils/formatters';
import { CRYSTAL_AXIS_TICK, CRYSTAL_GRID_STROKE, CRYSTAL_TOOLTIP_STYLE } from '../chartTheme';

interface OverviewViewProps {
  yearData: CarHubYearData;
  vehicle: Vehicle;
  showRolloverBanner: boolean;
  targetRolloverYear: number;
  onTriggerRollover: () => void;
  onDismissRolloverBanner: () => void;
  onSwitchWorkspace: (view: WorkspaceView) => void;
}

export function OverviewView({
  yearData,
  vehicle,
  showRolloverBanner,
  targetRolloverYear,
  onTriggerRollover,
  onDismissRolloverBanner,
  onSwitchWorkspace,
}: OverviewViewProps) {
  const isEv = vehicle.powertrain === 'ev';

  const vFuel = yearData.fuelLogs.filter((f) => f.vehicleId === vehicle.vehicleId);
  const vTrips = yearData.tripLogs.filter((t) => t.vehicleId === vehicle.vehicleId);
  const vMaint = yearData.maintenanceLogs.filter((m) => m.vehicleId === vehicle.vehicleId);
  const vTolls = yearData.tollsOther.filter((t) => t.vehicleId === vehicle.vehicleId);

  const fuelStats = calculateFuelConsumption(vFuel, vehicle);
  const liveOdoKm = computeLiveEstimatedOdo(vehicle.currentOdoKm, vTrips, vehicle.vehicleId);
  const pendingTripsKm = vTrips
    .filter((t) => !t.isReconciled)
    .reduce((acc, t) => acc + t.rawGpsKm, 0);

  const fuelTotalCost = roundMoney(vFuel.reduce((s, f) => s + f.totalCost, 0));
  const maintTotalCost = roundMoney(vMaint.reduce((s, m) => s + m.totalCost, 0));
  const tollsTotalCost = roundMoney(vTolls.reduce((s, t) => s + t.amount, 0));
  const grandTotalCost = roundMoney(fuelTotalCost + maintTotalCost + tollsTotalCost);

  const effectiveKm =
    fuelStats.totalDistanceKm > 0
      ? fuelStats.totalDistanceKm
      : Math.max(
          1,
          vTrips.reduce((s, t) => s + (t.adjustedOdoKm || t.rawGpsKm), 0)
        );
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
              <p className="text-xs text-slate-300 mt-0.5">
                ยกยอดรถยนต์, เลขไมล์ Live ODO, ตารางซ่อมบำรุง, Geofences และเอกสารฉุกเฉินไปยังสมุดงานปี{' '}
                {targetRolloverYear} โดยเก็บข้อมูลปี {yearData.year} ไว้เป็น Archive
              </p>
            </div>
          </div>
          <div className="flex items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={onDismissRolloverBanner}
              className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs cursor-pointer"
            >
              ไว้ทีหลัง
            </button>
            <button
              type="button"
              onClick={onTriggerRollover}
              className="crystal-btn-primary rounded-xl px-3.5 py-1.5 text-xs font-semibold cursor-pointer"
            >
              Rollover สู่ {targetRolloverYear} ทันที
            </button>
          </div>
        </div>
      )}

      {/* Top KPI Cards */}
      <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
        <div className="crystal-card rounded-2xl p-4 space-y-2">
          <div className="flex items-center justify-between text-xs text-slate-400">
            <span>Live Estimated ODO</span>
            <Gauge className="w-4 h-4 text-sky-300" />
          </div>
          <div className="text-2xl font-bold text-white tabular-nums">{formatKm(liveOdoKm)}</div>
          <div className="text-[11px] text-slate-400 tabular-nums">
            Confirmed {formatKm(vehicle.currentOdoKm)} + Pending GPS {formatNumber(pendingTripsKm, 1)} km
          </div>
        </div>

        <div className="crystal-card crystal-card-emerald rounded-2xl p-4 space-y-2">
          <div className="flex items-center justify-between text-xs text-slate-400">
            <span>อัตราสิ้นเปลืองเฉลี่ย</span>
            <Fuel className="w-4 h-4 text-emerald-300" />
          </div>
          <div className="text-2xl font-bold text-emerald-300 tabular-nums">
            {formatNumber(fuelStats.avgKmPerUnit, 2)} {isEv ? 'กม./kWh' : 'กม./ลิตร'}
          </div>
          <div className="text-[11px] text-slate-400 tabular-nums">
            ค่าน้ำมัน/ไฟ {formatNumber(fuelStats.avgBahtPerKm, 2)} บาท/กม. ({fuelStats.segments.length} รายการ)
          </div>
        </div>

        <div className="crystal-card crystal-card-violet rounded-2xl p-4 space-y-2">
          <div className="flex items-center justify-between text-xs text-slate-400">
            <span>TCO ต้นทุนรวมต่อกม.</span>
            <Wallet className="w-4 h-4 text-violet-300" />
          </div>
          <div className="text-2xl font-bold text-violet-200 tabular-nums">
            {formatNumber(tcoBahtPerKm, 2)} บาท/กม.
          </div>
          <div className="text-[11px] text-slate-400 tabular-nums">
            ยอดรวมปี {yearData.year}: {formatThb(grandTotalCost)} (Outbox {hubOutboxCount} รายการ)
          </div>
        </div>
      </div>

      {/* TCO Breakdown Chart */}
      <div className="crystal-card rounded-2xl p-5 space-y-4">
        <div className="flex items-center justify-between">
          <div>
            <h2 className="text-sm font-semibold text-white">โครงสร้างต้นทุน TCO (บาท &amp; บาท/กม.)</h2>
            <p className="text-xs text-slate-400">แยกเชื้อเพลิง/EV, ซ่อมบำรุง และค่าเดินทาง/ทางด่วน</p>
          </div>
          <button
            type="button"
            onClick={() => onSwitchWorkspace('fuel')}
            className="text-xs text-sky-300 hover:text-sky-200 flex items-center gap-1 cursor-pointer"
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
    </div>
  );
}
