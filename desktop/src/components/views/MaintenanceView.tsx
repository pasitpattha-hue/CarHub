import { useState } from 'react';
import { Check, Droplets, Gauge, Plus, Sparkles, Wrench } from 'lucide-react';
import {
  computeLiveEstimatedOdo,
  evaluateScheduleStatus,
  getPresetSchedulesForPowertrain,
} from '../../engines/maintenanceForecast';
import type {
  MaintenanceCategory,
  MaintenanceLog,
  MaintenanceSchedule,
  TripLog,
  Vehicle,
} from '../../types/carhub';
import { formatKm, formatNumber, formatThb, roundMoney } from '../../utils/formatters';

interface MaintenanceViewProps {
  vehicle: Vehicle;
  schedules: MaintenanceSchedule[];
  logs: MaintenanceLog[];
  trips: TripLog[];
  onAddMaintenanceLog: (log: MaintenanceLog) => void;
  onGeneratePresets: (presets: MaintenanceSchedule[]) => void;
  onToast: (msg: string, type?: 'success' | 'error' | 'info') => void;
}

const CATEGORY_LABELS: Record<MaintenanceCategory, string> = {
  fluid: 'ของเหลว',
  consumable: 'อะไหล่สิ้นเปลือง',
  tire_psi: 'ลมยาง PSI',
  car_wash: 'ล้างรถ/ดูแลสี',
  renewal: 'ต่อภาษี/พ.ร.บ./ประกัน',
};

export function MaintenanceView({
  vehicle,
  schedules,
  logs,
  trips,
  onAddMaintenanceLog,
  onGeneratePresets,
  onToast,
}: MaintenanceViewProps) {
  const asOfDate = new Date().toISOString().slice(0, 10);
  const liveOdo = computeLiveEstimatedOdo(vehicle.currentOdoKm, trips, vehicle.vehicleId);
  const vSchedules = schedules.filter((s) => s.vehicleId === vehicle.vehicleId && s.active);
  const vLogs = logs.filter((l) => l.vehicleId === vehicle.vehicleId);

  const evaluated = vSchedules
    .map((s) => evaluateScheduleStatus(s, liveOdo, asOfDate, vLogs))
    .sort((a, b) => b.progressPct - a.progressPct);

  const [selectedScheduleId, setSelectedScheduleId] = useState<string>('');
  const [title, setTitle] = useState('เปลี่ยนน้ำมันเครื่อง & ไส้กรอง (Engine Oil)');
  const [category, setCategory] = useState<MaintenanceCategory>('fluid');
  const [date, setDate] = useState(asOfDate);
  const [odoKm, setOdoKm] = useState(String(Math.round(liveOdo)));
  const [partsCost, setPartsCost] = useState('1450.00');
  const [laborCost, setLaborCost] = useState('450.00');
  const [partsPreBought, setPartsPreBought] = useState(false);
  const [workshop, setWorkshop] = useState('Service Center Demo');
  const [frontPsi, setFrontPsi] = useState(String(vehicle.frontPsiTarget));
  const [rearPsi, setRearPsi] = useState(String(vehicle.rearPsiTarget));

  const handleSelectSchedule = (schedId: string) => {
    setSelectedScheduleId(schedId);
    const found = vSchedules.find((s) => s.scheduleId === schedId);
    if (found) {
      setTitle(found.title);
      setCategory(found.category);
    }
  };

  const handleSeedPresets = () => {
    const existingTitles = new Set(vSchedules.map((s) => s.title.toLowerCase()));
    const templates = getPresetSchedulesForPowertrain(vehicle.powertrain).filter(
      (tpl) => !existingTitles.has(tpl.title.toLowerCase())
    );
    if (templates.length === 0) {
      onToast('มีตารางซ่อมบำรุงมาตรฐานครบแล้วสำหรับรถคันนี้', 'info');
      return;
    }
    const created: MaintenanceSchedule[] = templates.map((tpl, idx) => ({
      scheduleId: `sched-${vehicle.vehicleId}-${Date.now()}-${idx}`,
      vehicleId: vehicle.vehicleId,
      title: tpl.title,
      category: tpl.category,
      intervalKm: tpl.intervalKm,
      intervalDays: tpl.intervalDays,
      lastDoneOdo: vehicle.currentOdoKm,
      lastDoneDate: asOfDate,
      baselineCost: tpl.baselineCost,
      isExactFixedCost: tpl.isExactFixedCost,
      active: true,
    }));
    onGeneratePresets(created);
    onToast(`เพิ่มตารางซ่อมบำรุงมาตรฐาน (${vehicle.powertrain}) จำนวน ${created.length} รายการ`, 'success');
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim()) {
      onToast('กรุณากรอกชื่อรายการบำรุงรักษา', 'error');
      return;
    }
    const pCost = roundMoney(Number(partsCost) || 0);
    const lCost = roundMoney(Number(laborCost) || 0);
    const total = roundMoney(pCost + lCost);
    const mId = `maint-${Date.now()}`;

    const newLog: MaintenanceLog = {
      maintenanceId: mId,
      vehicleId: vehicle.vehicleId,
      scheduleId: selectedScheduleId || undefined,
      date,
      odoKm: Number(odoKm) || liveOdo,
      title: title.trim(),
      category,
      partsCost: pCost,
      laborCost: lCost,
      totalCost: total,
      linkedPartsTxRefId: pCost > 0 ? `car_hub:maint:${mId}:parts` : undefined,
      linkedLaborTxRefId: lCost > 0 ? `car_hub:maint:${mId}:labor` : undefined,
      partsPreBought,
      workshop: workshop.trim() || 'Workshop',
      frontPsiAfter: category === 'tire_psi' || Number(frontPsi) > 0 ? Number(frontPsi) : undefined,
      rearPsiAfter: category === 'tire_psi' || Number(rearPsi) > 0 ? Number(rearPsi) : undefined,
    };

    onAddMaintenanceLog(newLog);
    onToast(
      `บันทึก ${newLog.title} สำเร็จ (อะไหล่ ${formatThb(pCost)} + ค่าแรง ${formatThb(lCost)})`,
      'success'
    );
  };

  return (
    <div className="space-y-5">
      {/* Schedules + Split Parts/Labor Entry */}
      <div className="grid grid-cols-1 lg:grid-cols-5 gap-4">
        <div className="crystal-card rounded-2xl p-5 lg:col-span-3 space-y-3">
          <div className="flex items-center justify-between flex-wrap gap-2">
            <div>
              <h2 className="text-sm font-semibold text-white flex items-center gap-2">
                <Wrench className="w-4 h-4 text-sky-300" />
                <span>ตารางซ่อมบำรุง &amp; ของเหลว (Whichever-Comes-First)</span>
              </h2>
              <p className="text-xs text-slate-400">
                Live ODO {formatKm(liveOdo)} • เป้าหมายลมยาง {vehicle.frontPsiTarget}/{vehicle.rearPsiTarget} PSI
              </p>
            </div>
            <button
              type="button"
              onClick={handleSeedPresets}
              className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-medium flex items-center gap-1.5 cursor-pointer"
            >
              <Sparkles className="w-3.5 h-3.5 text-amber-300" />
              <span>เติม Presets ({vehicle.powertrain})</span>
            </button>
          </div>

          <div className="space-y-2.5 max-h-[380px] overflow-y-auto pr-1">
            {evaluated.map((item) => {
              const barColor =
                item.urgency === 'overdue'
                  ? 'bg-rose-500'
                  : item.urgency === 'due_soon'
                    ? 'bg-amber-400'
                    : item.urgency === 'upcoming'
                      ? 'bg-sky-400'
                      : 'bg-emerald-400';

              return (
                <div key={item.schedule.scheduleId} className="crystal-well rounded-xl p-3 space-y-1.5">
                  <div className="flex items-center justify-between gap-2 text-xs">
                    <div className="flex items-center gap-2">
                      <span className="px-2 py-0.5 rounded-full text-[10px] bg-white/10 text-slate-300">
                        {CATEGORY_LABELS[item.schedule.category]}
                      </span>
                      <span className="font-medium text-slate-100">{item.schedule.title}</span>
                    </div>
                    <span className="tabular-nums text-amber-200 font-semibold">
                      ~{formatThb(item.estimatedCost)}
                    </span>
                  </div>

                  <div className="h-1.5 w-full rounded-full bg-slate-800 overflow-hidden">
                    <div
                      className={`h-full ${barColor}`}
                      style={{ width: `${Math.min(100, Math.max(4, item.progressPct))}%` }}
                    />
                  </div>

                  <div className="flex items-center justify-between text-[11px] text-slate-400 tabular-nums">
                    <span>
                      ล่าสุด: {item.schedule.lastDoneDate || '-'} @ {formatKm(item.schedule.lastDoneOdo)}
                    </span>
                    <span>
                      เหลือ{' '}
                      {item.remainingKm !== null ? `${formatNumber(item.remainingKm, 0)} กม.` : '-'}{' '}
                      / {item.remainingDays !== null ? `${item.remainingDays} วัน` : '-'}
                    </span>
                  </div>
                </div>
              );
            })}
          </div>
        </div>

        {/* Split Parts + Labor Form */}
        <form onSubmit={handleSubmit} className="crystal-card rounded-2xl p-5 lg:col-span-2 space-y-3">
          <div className="flex items-center gap-2">
            <Droplets className="w-4 h-4 text-emerald-300" />
            <h2 className="text-sm font-semibold text-white">บันทึกซ่อมบำรุง / ลมยาง / ล้างรถ (Split Parts + Labor)</h2>
          </div>

          <div className="space-y-2">
            <label className="block text-[11px] text-slate-400">เชื่อมตารางซ่อมบำรุง (ถ้ามี)</label>
            <select
              value={selectedScheduleId}
              onChange={(e) => handleSelectSchedule(e.target.value)}
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
            >
              <option value="">-- รายการทั่วไป / กำหนดเอง --</option>
              {vSchedules.map((s) => (
                <option key={s.scheduleId} value={s.scheduleId}>
                  {s.title}
                </option>
              ))}
            </select>
          </div>

          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">ประเภท</label>
              <select
                value={category}
                onChange={(e) => setCategory(e.target.value as MaintenanceCategory)}
                className="crystal-input rounded-xl px-2.5 py-2 text-xs w-full"
              >
                {Object.entries(CATEGORY_LABELS).map(([k, label]) => (
                  <option key={k} value={k}>
                    {label}
                  </option>
                ))}
              </select>
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">วันที่</label>
              <input
                type="date"
                value={date}
                onChange={(e) => setDate(e.target.value)}
                className="crystal-input rounded-xl px-2.5 py-2 text-xs w-full"
              />
            </div>
          </div>

          <div>
            <label className="block text-[11px] text-slate-400 mb-1">ชื่องาน / รายการ</label>
            <input
              type="text"
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
            />
          </div>

          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">เลขไมล์ (ODO)</label>
              <input
                type="number"
                value={odoKm}
                onChange={(e) => setOdoKm(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">อู่ / ศูนย์บริการ</label>
              <input
                type="text"
                value={workshop}
                onChange={(e) => setWorkshop(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
              />
            </div>
          </div>

          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">ค่าอะไหล่ (Parts ฿)</label>
              <input
                type="number"
                step="0.01"
                inputMode="decimal"
                value={partsCost}
                onChange={(e) => setPartsCost(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">ค่าแรงช่าง (Labor ฿)</label>
              <input
                type="number"
                step="0.01"
                inputMode="decimal"
                value={laborCost}
                onChange={(e) => setLaborCost(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
          </div>

          <label className="flex items-center gap-2 text-xs text-slate-300 cursor-pointer">
            <input
              type="checkbox"
              checked={partsPreBought}
              onChange={(e) => setPartsPreBought(e.target.checked)}
              className="rounded accent-sky-400"
            />
            <span>ซื้ออะไหล่มาเองแล้ว (ไม่ซ้ำซ้อนใน HUB_OUTBOX ของ Money Expense)</span>
          </label>

          <div className="grid grid-cols-2 gap-2 pt-1 border-t border-white/10">
            <div>
              <label className="text-[11px] text-slate-400 mb-1 flex items-center gap-1">
                <Gauge className="w-3 h-3 text-sky-300" /> ลมยางหน้า (PSI)
              </label>
              <input
                type="number"
                value={frontPsi}
                onChange={(e) => setFrontPsi(e.target.value)}
                className="crystal-input rounded-xl px-3 py-1.5 text-xs w-full tabular-nums"
              />
            </div>
            <div>
              <label className="text-[11px] text-slate-400 mb-1 flex items-center gap-1">
                <Gauge className="w-3 h-3 text-sky-300" /> ลมยางหลัง (PSI)
              </label>
              <input
                type="number"
                value={rearPsi}
                onChange={(e) => setRearPsi(e.target.value)}
                className="crystal-input rounded-xl px-3 py-1.5 text-xs w-full tabular-nums"
              />
            </div>
          </div>

          <button
            type="submit"
            className="w-full crystal-btn-primary rounded-xl py-2.5 text-xs font-semibold flex items-center justify-center gap-1.5 cursor-pointer"
          >
            <Plus className="w-4 h-4" />
            <span>บันทึกงานบำรุงรักษา</span>
          </button>
        </form>
      </div>

      {/* Maintenance History */}
      <div className="crystal-card rounded-2xl p-5 space-y-3">
        <h2 className="text-sm font-semibold text-white">ประวัติการซ่อมบำรุง &amp; ดูแลรถ ({vLogs.length} รายการ)</h2>
        <div className="overflow-x-auto">
          <table className="w-full text-xs crystal-table">
            <thead>
              <tr className="text-left text-slate-400 border-b border-white/10">
                <th className="py-2 pr-3">วันที่</th>
                <th className="py-2 pr-3">ODO</th>
                <th className="py-2 pr-3">รายการ</th>
                <th className="py-2 pr-3">ค่าอะไหล่</th>
                <th className="py-2 pr-3">ค่าแรง</th>
                <th className="py-2 pr-3">รวม</th>
                <th className="py-2 pr-3">ลมยาง (หน้า/หลัง)</th>
                <th className="py-2">Hub Sync Ref</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-white/[0.06]">
              {[...vLogs].reverse().map((m) => (
                <tr key={m.maintenanceId} className="hover:bg-white/[0.02]">
                  <td className="py-2.5 pr-3 tabular-nums text-slate-300">{m.date}</td>
                  <td className="py-2.5 pr-3 tabular-nums text-white">{formatKm(m.odoKm)}</td>
                  <td className="py-2.5 pr-3">
                    <div className="text-slate-100 font-medium">{m.title}</div>
                    <div className="text-[11px] text-slate-400">{m.workshop}</div>
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-slate-300">
                    {formatThb(m.partsCost)}
                    {m.partsPreBought && (
                      <span className="ml-1 text-[10px] text-amber-300">(Pre-bought)</span>
                    )}
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-slate-300">{formatThb(m.laborCost)}</td>
                  <td className="py-2.5 pr-3 tabular-nums text-emerald-300 font-semibold">
                    {formatThb(m.totalCost)}
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-sky-300">
                    {m.frontPsiAfter || m.rearPsiAfter
                      ? `${m.frontPsiAfter ?? '-'} / ${m.rearPsiAfter ?? '-'} PSI`
                      : '-'}
                  </td>
                  <td className="py-2.5 text-[11px] text-slate-400">
                    {m.linkedPartsTxRefId || m.linkedLaborTxRefId ? (
                      <span className="inline-flex items-center gap-1 text-emerald-300">
                        <Check className="w-3 h-3" /> Split Linked
                      </span>
                    ) : (
                      'Single'
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
