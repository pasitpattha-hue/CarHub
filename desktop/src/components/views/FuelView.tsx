import { AlertTriangle, CheckCircle2, Fuel, Plus, ShieldAlert } from 'lucide-react';
import {
  CartesianGrid,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { calculateFuelConsumption } from '../../engines/fuelConsumption';
import {
  checkOdoSanity,
  resolveVehicleInitialOdoKm,
  type SanityGuardAlert,
} from '../../engines/odoReconciliation';
import type { FuelLog, TripLog, Vehicle } from '../../types/carhub';
import { formatKm, formatNumber, formatThb } from '../../utils/formatters';
import { FuelTickGaugeBar } from '../FuelTickGaugeBar';
import { CRYSTAL_AXIS_TICK, CRYSTAL_GRID_STROKE, CRYSTAL_TOOLTIP_STYLE } from '../chartTheme';

interface FuelViewProps {
  vehicle: Vehicle;
  fuelLogs: FuelLog[];
  tripLogs?: TripLog[];
  onOpenAddFuel: () => void;
}

export function FuelView({ vehicle, fuelLogs, tripLogs = [], onOpenAddFuel }: FuelViewProps) {
  const isEv = vehicle.powertrain === 'ev';
  const sorted = [...fuelLogs]
    .filter((f) => f.vehicleId === vehicle.vehicleId)
    .sort((a, b) => a.odoKm - b.odoKm || a.date.localeCompare(b.date));
  const startingOdoKm = resolveVehicleInitialOdoKm(vehicle, sorted, tripLogs);

  const stats = calculateFuelConsumption(sorted, vehicle);
  const segById = new Map(stats.segments.map((s) => [s.fuelLogId, s]));

  // ODO Sanity Guard scan across consecutive logs
  const sanityWarnings: Array<{ log: FuelLog; alerts: SanityGuardAlert[] }> = [];
  for (let i = 1; i < sorted.length; i++) {
    const prev = sorted[i - 1];
    const curr = sorted[i];
    if (curr.missedPrevious || prev.odoKm <= 0) continue;
    const alerts = checkOdoSanity({
      lastOdoKm: prev.odoKm,
      newOdoKm: curr.odoKm,
      litersOrKwh: isEv ? curr.energyKwh ?? curr.liters : curr.liters,
      powertrain: vehicle.powertrain,
    });
    if (alerts.length > 0) {
      sanityWarnings.push({ log: curr, alerts });
    }
  }

  const latestLog = sorted[sorted.length - 1];
  const chartData = stats.segments
    .filter((s) => s.kmPerUnit > 0)
    .map((s) => ({
      date: s.date,
      kmPerUnit: s.kmPerUnit,
      bahtPerKm: s.bahtPerKm,
    }));

  return (
    <div className="space-y-5">
      {/* ODO Sanity Guard Banner */}
      {sanityWarnings.length > 0 ? (
        <div className="crystal-card crystal-card-coral rounded-2xl p-4 space-y-2">
          <div className="flex items-center gap-2 text-rose-200 font-semibold text-sm">
            <ShieldAlert className="w-4 h-4 text-rose-400" />
            <span>ODO Sanity Guard: พบ {sanityWarnings.length} รายการที่อาจคลาดเคลื่อน</span>
          </div>
          <div className="space-y-1 text-xs text-rose-100/90">
            {sanityWarnings.map(({ log, alerts }) => (
              <div key={log.fuelLogId} className="flex items-start gap-2">
                <AlertTriangle className="w-3.5 h-3.5 text-amber-300 shrink-0 mt-0.5" />
                <span>
                  {log.date} (ODO {formatKm(log.odoKm)}):{' '}
                  {alerts.map((a) => a.messageTh).join(' • ')}
                </span>
              </div>
            ))}
          </div>
        </div>
      ) : (
        <div className="crystal-card crystal-card-emerald rounded-2xl p-3.5 flex items-center justify-between gap-3 flex-wrap">
          <div className="flex items-center gap-2 text-xs text-emerald-200">
            <CheckCircle2 className="w-4 h-4 text-emerald-400" />
            <span>ODO Sanity Guard: เลขไมล์และอัตราสิ้นเปลืองทุกถังอยู่ในเกณฑ์ปกติ</span>
          </div>
          <span className="text-[11px] text-slate-600 dark:text-slate-300 tabular-nums">
            Calibration Ratio แนะนำ: <strong className="text-sky-300">{stats.recommendedCalibrationFactor}x</strong>
          </span>
        </div>
      )}

      {/* Visual Fuel Tick Gauge & Summary */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-4">
        <div className="crystal-card rounded-2xl p-5 space-y-4">
          <div className="flex items-center justify-between">
            <div>
              <h2 className="text-sm font-semibold text-slate-900 dark:text-white">เกจวัดระดับถังล่าสุด (0.5 ขีด)</h2>
              <p className="text-xs text-slate-400">
                ถัง {isEv ? `${vehicle.batteryCapacityKwh || 60} kWh` : `${vehicle.tankCapacityLiters} ลิตร`} •{' '}
                {vehicle.gaugeTotalTicks} ขีดเต็ม
              </p>
            </div>
            <button
              type="button"
              onClick={onOpenAddFuel}
              className="crystal-btn-primary rounded-xl px-3 py-1.5 text-xs font-semibold flex items-center gap-1 cursor-pointer"
            >
              <Plus className="w-3.5 h-3.5" />
              <span>เพิ่มรายการ</span>
            </button>
          </div>

          {latestLog ? (
            <div className="space-y-3">
              <FuelTickGaugeBar
                label="ก่อนเติม (Ticks Before)"
                ticks={latestLog.ticksBefore}
                totalTicks={vehicle.gaugeTotalTicks}
                capacityLiters={isEv ? vehicle.batteryCapacityKwh || 60 : vehicle.tankCapacityLiters}
                unitLabel={isEv ? 'kWh' : 'L'}
                allowHalfTicks={vehicle.gaugeAllowHalfTicks !== false}
              />
              <FuelTickGaugeBar
                label="หลังเติม (Ticks After)"
                ticks={latestLog.isFullTank ? vehicle.gaugeTotalTicks : latestLog.ticksAfter}
                totalTicks={vehicle.gaugeTotalTicks}
                capacityLiters={isEv ? vehicle.batteryCapacityKwh || 60 : vehicle.tankCapacityLiters}
                unitLabel={isEv ? 'kWh' : 'L'}
                allowHalfTicks={vehicle.gaugeAllowHalfTicks !== false}
              />
              <div className="crystal-well rounded-xl p-3 text-xs flex items-center justify-between">
                <span className="text-slate-400">
                  ล่าสุด {latestLog.date} @ {latestLog.station}
                </span>
                <span className="text-sky-300 font-semibold tabular-nums">
                  {formatThb(latestLog.totalCost)}
                </span>
              </div>
            </div>
          ) : (
            <div className="crystal-well rounded-xl p-4 text-xs text-slate-400">
              ยังไม่มีประวัติการเติมน้ำมัน/ชาร์จไฟในปีนี้
            </div>
          )}
        </div>

        <div className="crystal-card rounded-2xl p-5 lg:col-span-2 space-y-3">
          <div className="flex items-center justify-between">
            <div>
              <h2 className="text-sm font-semibold text-slate-900 dark:text-white">
                แนวโน้มอัตราสิ้นเปลือง ({isEv ? 'กม./kWh' : 'กม./ลิตร'})
              </h2>
              <p className="text-xs text-slate-400">
                เฉลี่ย {formatNumber(stats.avgKmPerUnit, 2)} {isEv ? 'กม./kWh' : 'กม./ลิตร'} • ระยะทางรวม{' '}
                {formatKm(stats.totalDistanceKm)}
              </p>
            </div>
            <Fuel className="w-4 h-4 text-sky-300" />
          </div>
          <div className="h-52">
            <ResponsiveContainer width="100%" height="100%">
              <LineChart data={chartData} margin={{ top: 8, right: 12, left: 0, bottom: 0 }}>
                <CartesianGrid stroke={CRYSTAL_GRID_STROKE} vertical={false} />
                <XAxis dataKey="date" tick={CRYSTAL_AXIS_TICK} axisLine={false} tickLine={false} />
                <YAxis tick={CRYSTAL_AXIS_TICK} axisLine={false} tickLine={false} />
                <Tooltip
                  contentStyle={CRYSTAL_TOOLTIP_STYLE}
                  formatter={(v: number) => [`${formatNumber(v, 2)} ${isEv ? 'กม./kWh' : 'กม./ลิตร'}`, 'อัตราสิ้นเปลือง']}
                />
                <Line
                  type="monotone"
                  dataKey="kmPerUnit"
                  stroke="#34D399"
                  strokeWidth={2.5}
                  dot={{ r: 4, fill: '#34D399' }}
                />
              </LineChart>
            </ResponsiveContainer>
          </div>
        </div>
      </div>

      {/* Fuel Logs Table */}
      <div className="crystal-card rounded-2xl p-5 space-y-3">
        <h2 className="text-sm font-semibold text-slate-900 dark:text-white">ประวัติเติมน้ำมัน / ชาร์จไฟ ({sorted.length} รายการ)</h2>
        <div className="overflow-x-auto">
          <table className="w-full text-xs crystal-table">
            <thead>
              <tr className="text-left text-slate-400 border-b border-slate-200 dark:border-white/10">
                <th className="py-2 pr-3">วันที่</th>
                <th className="py-2 pr-3">ODO</th>
                <th className="py-2 pr-3">สถานี / เชื้อเพลิง</th>
                <th className="py-2 pr-3">ปริมาณ</th>
                <th className="py-2 pr-3">ขีดเกจ (ก่อน→หลัง)</th>
                <th className="py-2 pr-3">ยอดเงิน</th>
                <th className="py-2 pr-3">ผลคำนวณ</th>
                <th className="py-2">วิธีคิด</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-white/[0.06]">
              {[...sorted].reverse().map((row) => {
                const seg = segById.get(row.fuelLogId);
                const qty = isEv ? row.energyKwh ?? row.liters : row.liters;
                return (
                  <tr key={row.fuelLogId} className="hover:bg-white/[0.02]">
                    <td className="py-2.5 pr-3 tabular-nums text-slate-600 dark:text-slate-300">{row.date}</td>
                    <td className="py-2.5 pr-3 tabular-nums text-slate-900 dark:text-white font-medium">{formatKm(row.odoKm)}</td>
                    <td className="py-2.5 pr-3">
                      <div className="text-slate-100 font-medium">{row.station}</div>
                      <div className="text-[11px] text-slate-400">{row.fuelGrade}</div>
                    </td>
                    <td className="py-2.5 pr-3 tabular-nums text-slate-700 dark:text-slate-200">
                      {formatNumber(qty, 2)} {isEv ? 'kWh' : 'L'}
                    </td>
                    <td className="py-2.5 pr-3 tabular-nums text-sky-300">
                      {row.ticksBefore} → {row.isFullTank ? `${vehicle.gaugeTotalTicks} (Full)` : row.ticksAfter}
                    </td>
                    <td className="py-2.5 pr-3 tabular-nums text-emerald-300 font-semibold">
                      {formatThb(row.totalCost)}
                    </td>
                    <td className="py-2.5 pr-3 tabular-nums text-slate-700 dark:text-slate-200">
                      {seg && seg.kmPerUnit > 0
                        ? `${formatNumber(seg.kmPerUnit, 2)} ${isEv ? 'กม./kWh' : 'กม./L'} (${formatNumber(seg.bahtPerKm, 2)} ฿/km)`
                        : 'Baseline'}
                    </td>
                    <td className="py-2.5">
                      <span className="px-2 py-0.5 rounded-full text-[10px] bg-slate-200/70 dark:bg-white/10 text-slate-600 dark:text-slate-300">
                        {seg?.method || 'initial'}
                      </span>
                    </td>
                  </tr>
                );
              })}
              <tr className="bg-emerald-500/10">
                <td className="py-2.5 pr-3 tabular-nums text-emerald-300 font-semibold">เริ่มต้น</td>
                <td className="py-2.5 pr-3 tabular-nums text-emerald-300 font-bold">{formatKm(startingOdoKm)}</td>
                <td className="py-2.5 pr-3 text-slate-700 dark:text-slate-200" colSpan={4}>
                  🏁 เลขไมล์เริ่มต้นรถ ({vehicle.name}) — จุดตั้งต้นไม่นับรวมในระยะทางวิ่ง
                </td>
                <td className="py-2.5 pr-3 text-slate-400">Baseline</td>
                <td className="py-2.5">
                  <span className="px-2 py-0.5 rounded-full text-[10px] bg-emerald-500/20 text-emerald-200">
                    initial_odo
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
