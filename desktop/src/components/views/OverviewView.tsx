import {
  AlertTriangle,
  ArrowRight,
  CalendarClock,
  Fuel,
  Gauge,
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
  buildUpcomingObligations,
  computeLiveEstimatedOdo,
  forecastMaintenanceBudget,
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
  const asOfDate = new Date().toISOString().slice(0, 10);

  const vFuel = yearData.fuelLogs.filter((f) => f.vehicleId === vehicle.vehicleId);
  const vTrips = yearData.tripLogs.filter((t) => t.vehicleId === vehicle.vehicleId);
  const vMaint = yearData.maintenanceLogs.filter((m) => m.vehicleId === vehicle.vehicleId);
  const vSchedules = yearData.maintenanceSchedules.filter((s) => s.vehicleId === vehicle.vehicleId);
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

  const forecast = forecastMaintenanceBudget({
    schedules: vSchedules,
    history: vMaint,
    liveOdoKm,
    asOfDate,
  });

  const obligations = buildUpcomingObligations({
    vehicles: [vehicle],
    schedules: vSchedules,
    history: vMaint,
    pendingTrips: vTrips,
    asOfDate,
  });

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
    { name: 'ทางด่วน/ล้างรถ', cost: tollsTotalCost, bahtPerKm: tollsBahtPerKm, color: '#A78BFA' },
  ];

  const forecastChartData = [
    { window: '30 วัน', budget: forecast.next30DaysTotal, items: forecast.next30DaysItems.length },
    { window: '90 วัน', budget: forecast.next90DaysTotal, items: forecast.next90DaysItems.length },
    { window: '365 วัน', budget: forecast.next365DaysTotal, items: forecast.next365DaysItems.length },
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
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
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

        <div className="crystal-card crystal-card-champagne rounded-2xl p-4 space-y-2">
          <div className="flex items-center justify-between text-xs text-slate-400">
            <span>งบซ่อมบำรุง 30 / 90 วัน</span>
            <CalendarClock className="w-4 h-4 text-amber-300" />
          </div>
          <div className="text-xl font-bold text-amber-200 tabular-nums">
            {formatThb(forecast.next30DaysTotal)}{' '}
            <span className="text-xs font-normal text-slate-400">/ {formatThb(forecast.next90DaysTotal)}</span>
          </div>
          <div className="text-[11px] text-slate-400">
            ครบกำหนด 30 วัน: {forecast.next30DaysItems.length} รายการ • 90 วัน: {forecast.next90DaysItems.length} รายการ
          </div>
        </div>
      </div>

      {/* Charts */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        <div className="crystal-card rounded-2xl p-5 space-y-4">
          <div className="flex items-center justify-between">
            <div>
              <h2 className="text-sm font-semibold text-white">โครงสร้างต้นทุน TCO (บาท &amp; บาท/กม.)</h2>
              <p className="text-xs text-slate-400">แยกเชื้อเพลิง/EV, ซ่อมบำรุง และทางด่วน/ดูแลรถ</p>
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

        <div className="crystal-card rounded-2xl p-5 space-y-4">
          <div className="flex items-center justify-between">
            <div>
              <h2 className="text-sm font-semibold text-white">พยากรณ์ค่าใช้จ่ายล่วงหน้า (30 / 90 / 365 วัน)</h2>
              <p className="text-xs text-slate-400">คำนวณแบบ Whichever-Comes-First + ค่าเฉลี่ยประวัติจริง</p>
            </div>
            <button
              type="button"
              onClick={() => onSwitchWorkspace('maintenance')}
              className="text-xs text-emerald-300 hover:text-emerald-200 flex items-center gap-1 cursor-pointer"
            >
              <span>ดูตารางซ่อมบำรุง</span>
              <ArrowRight className="w-3.5 h-3.5" />
            </button>
          </div>
          <div className="h-56">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={forecastChartData} margin={{ top: 8, right: 12, left: 0, bottom: 0 }}>
                <CartesianGrid stroke={CRYSTAL_GRID_STROKE} vertical={false} />
                <XAxis dataKey="window" tick={CRYSTAL_AXIS_TICK} axisLine={false} tickLine={false} />
                <YAxis tick={CRYSTAL_AXIS_TICK} axisLine={false} tickLine={false} />
                <Tooltip
                  contentStyle={CRYSTAL_TOOLTIP_STYLE}
                  formatter={(value: number) => [formatThb(value), 'งบประมาณคาดการณ์']}
                />
                <Bar dataKey="budget" fill="#FBBF24" radius={[8, 8, 0, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        </div>
      </div>

      {/* Upcoming Obligations */}
      <div className="crystal-card rounded-2xl p-5 space-y-3">
        <div className="flex items-center justify-between flex-wrap gap-2">
          <div className="flex items-center gap-2">
            <Wrench className="w-4 h-4 text-amber-300" />
            <h2 className="text-sm font-semibold text-white">
              รายการครบกำหนดใน 90 วันข้างหน้า (UPCOMING_OBLIGATIONS)
            </h2>
          </div>
          <span className="text-[11px] text-slate-400">
            ส่งต่อให้ Money Expense Hub อัตโนมัติเมื่อ Sync / Export
          </span>
        </div>

        {obligations.length === 0 ? (
          <div className="crystal-well rounded-xl p-4 text-xs text-slate-400">
            ยังไม่มีรายการบำรุงรักษาหรือต่ออายุที่ครบกำหนดภายใน 90 วัน
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-xs crystal-table">
              <thead>
                <tr className="text-left text-slate-400 border-b border-white/10">
                  <th className="py-2 pr-3">รายการ</th>
                  <th className="py-2 pr-3">กำหนดวัน</th>
                  <th className="py-2 pr-3">คงเหลือ (กม. / วัน)</th>
                  <th className="py-2 pr-3">ประมาณการ</th>
                  <th className="py-2">ความแม่นยำ</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-white/[0.06]">
                {obligations.map((ob) => {
                  const isUrgent =
                    (ob.remainingDays !== null && ob.remainingDays <= 30) ||
                    (ob.remainingKm !== null && ob.remainingKm <= 1000);
                  return (
                    <tr key={ob.obligationId} className="hover:bg-white/[0.02]">
                      <td className="py-2.5 pr-3 font-medium text-slate-100 flex items-center gap-1.5">
                        {isUrgent && <AlertTriangle className="w-3.5 h-3.5 text-amber-300 shrink-0" />}
                        <span>{ob.title}</span>
                      </td>
                      <td className="py-2.5 pr-3 tabular-nums text-slate-300">{ob.dueDate}</td>
                      <td className="py-2.5 pr-3 tabular-nums text-slate-300">
                        {ob.remainingKm !== null ? `${formatNumber(ob.remainingKm, 0)} กม.` : '-'} /{' '}
                        {ob.remainingDays !== null ? `${ob.remainingDays} วัน` : '-'}
                      </td>
                      <td className="py-2.5 pr-3 tabular-nums text-amber-200 font-semibold">
                        {formatThb(ob.estimatedAmount)}
                      </td>
                      <td className="py-2.5">
                        <span className="px-2 py-0.5 rounded-full text-[10px] bg-white/10 text-slate-200">
                          {ob.confidence}
                        </span>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  );
}
