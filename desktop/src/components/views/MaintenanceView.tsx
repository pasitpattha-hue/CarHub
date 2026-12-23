import { useRef, useState } from 'react';
import {
  Camera,
  Check,
  Droplets,
  Gauge,
  Plus,
  Sparkles,
  Trash2,
  Wrench,
} from 'lucide-react';
import {
  computeLiveEstimatedOdo,
  evaluateScheduleStatus,
} from '../../engines/maintenanceForecast';
import {
  analyzeMaintenanceReceiptWithGemini,
  fileToBase64Media,
  type ScannedMaintenanceItem,
  type ScannedMaintenanceReceipt,
} from '../../services/carhubGeminiService';
import type {
  MaintenanceCategory,
  MaintenanceLog,
  MaintenanceSchedule,
  TripLog,
  Vehicle,
} from '../../types/carhub';
import { formatKm, formatNumber, formatThb, roundMoney } from '../../utils/formatters';
import { DesktopAnatomyXrayCard } from '../DesktopAnatomyXrayCard';

interface MaintenanceViewProps {
  vehicle: Vehicle;
  schedules: MaintenanceSchedule[];
  logs: MaintenanceLog[];
  trips: TripLog[];
  onAddMaintenanceLog: (log: MaintenanceLog) => void;
  onBatchAddMaintenance: (logs: MaintenanceLog[], newSchedules: MaintenanceSchedule[]) => void;
  onDeleteSchedule: (scheduleId: string) => void;
  onClearAllSchedules: () => void;
  onDeleteMaintenanceLog: (maintenanceId: string) => void;
  onToast: (msg: string, type?: 'success' | 'error' | 'info') => void;
}

const CATEGORY_ORDER: MaintenanceCategory[] = [
  'pm_scheduled',
  'parts_repair',
  'care_cleaning',
  'tax_insurance',
];

const CATEGORY_LABELS: Record<MaintenanceCategory, string> = {
  pm_scheduled: 'บำรุงรักษาตามระยะ (PM)',
  parts_repair: 'เปลี่ยนอะไหล่ / ซ่อมตามอาการ',
  care_cleaning: 'ดูแลรถ / ล้างทำความสะอาด',
  tax_insurance: 'ตรอ. / พ.ร.บ. / ประกัน',
};

const defaultRecurrenceForCategory = (cat: MaintenanceCategory): boolean =>
  cat === 'pm_scheduled' || cat === 'tax_insurance';

export function MaintenanceView({
  vehicle,
  schedules,
  logs,
  trips,
  onAddMaintenanceLog,
  onBatchAddMaintenance,
  onDeleteSchedule,
  onClearAllSchedules,
  onDeleteMaintenanceLog,
  onToast,
}: MaintenanceViewProps) {
  const asOfDate = new Date().toISOString().slice(0, 10);
  const liveOdo = computeLiveEstimatedOdo(vehicle.currentOdoKm, trips, vehicle.vehicleId);
  const vSchedules = schedules.filter((s) => s.vehicleId === vehicle.vehicleId && s.active);
  const vLogs = logs.filter((m) => m.vehicleId === vehicle.vehicleId);

  const [categoryFilter, setCategoryFilter] = useState<MaintenanceCategory | 'all'>('all');
  const [confirmClearAll, setConfirmClearAll] = useState(false);

  const [selectedScheduleId, setSelectedScheduleId] = useState('');
  const [category, setCategory] = useState<MaintenanceCategory>('pm_scheduled');
  const [title, setTitle] = useState('');
  const [date, setDate] = useState(asOfDate);
  const [odoKm, setOdoKm] = useState(String(Math.round(liveOdo)));
  const [enableRecurrence, setEnableRecurrence] = useState(true);
  const [intervalKm, setIntervalKm] = useState('10000');
  const [intervalMonths, setIntervalMonths] = useState('6');
  const [partsCost, setPartsCost] = useState('');
  const [laborCost, setLaborCost] = useState('');
  const [partsPreBought, setPartsPreBought] = useState(false);
  const [sendToMoneyHub, setSendToMoneyHub] = useState(true);
  const [workshop, setWorkshop] = useState('');
  const [frontPsi, setFrontPsi] = useState('');
  const [rearPsi, setRearPsi] = useState('');
  const [note, setNote] = useState('');

  // Gemini AI Receipt Scanner / Multi-item Garage Bill state
  const receiptInputRef = useRef<HTMLInputElement | null>(null);
  const [isScanningReceipt, setIsScanningReceipt] = useState(false);
  const [scannedReceipt, setScannedReceipt] = useState<ScannedMaintenanceReceipt | null>(null);
  const [receiptOdoInput, setReceiptOdoInput] = useState(String(Math.round(liveOdo)));
  const [receiptRecurFlags, setReceiptRecurFlags] = useState<boolean[]>([]);
  const [sendReceiptToMoneyHub, setSendReceiptToMoneyHub] = useState(true);
  const totalMaintSpentThisCar = vLogs.reduce((acc, m) => acc + m.totalCost, 0);

  const forecasts = vSchedules
    .filter((s) => categoryFilter === 'all' || s.category === categoryFilter)
    .map((s) => evaluateScheduleStatus(s, liveOdo, asOfDate, vLogs))
    .sort((a, b) => b.progressPct - a.progressPct);

  const handleSelectCategory = (nextCat: MaintenanceCategory) => {
    setCategory(nextCat);
    if (!selectedScheduleId) {
      const shouldRecur = defaultRecurrenceForCategory(nextCat);
      setEnableRecurrence(shouldRecur);
      if (nextCat === 'tax_insurance') {
        setIntervalKm('0');
        setIntervalMonths('12');
      } else if (nextCat === 'pm_scheduled') {
        setIntervalKm('10000');
        setIntervalMonths('6');
      }
    }
  };

  const handleSelectSchedule = (schedId: string) => {
    setSelectedScheduleId(schedId);
    const found = vSchedules.find((s) => s.scheduleId === schedId);
    if (found) {
      setTitle(found.title);
      setCategory(found.category);
      setEnableRecurrence(false);
    }
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const cleanTitle = title.trim();
    if (!cleanTitle) {
      onToast('กรุณาระบุชื่อชิ้นส่วนหรืองานบำรุงรักษา (ขั้นตอนที่ 1)', 'error');
      return;
    }

    const parsedOdo = Number(odoKm) || liveOdo;
    const pCost = roundMoney(Number(partsCost) || 0);
    const lCost = roundMoney(Number(laborCost) || 0);
    const total = roundMoney(pCost + lCost);
    const fPsi = frontPsi ? Number(frontPsi) : undefined;
    const rPsi = rearPsi ? Number(rearPsi) : undefined;

    let scheduleIdToLink = selectedScheduleId || undefined;
    let newSchedule: MaintenanceSchedule | undefined;
    if (!selectedScheduleId && enableRecurrence) {
      const kmVal = Math.max(0, Math.round(Number(intervalKm) || 0));
      const monthsVal = Math.max(0, Math.round(Number(intervalMonths) || 0));
      if (kmVal <= 0 && monthsVal <= 0) {
        onToast('กรุณาระบุรอบระยะ ODO (กม.) หรือรอบเดือนอย่างน้อย 1 อย่าง', 'error');
        return;
      }
      const newSchedId = `sched_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`;
      scheduleIdToLink = newSchedId;
      newSchedule = {
        scheduleId: newSchedId,
        vehicleId: vehicle.vehicleId,
        title: cleanTitle,
        category,
        intervalKm: kmVal,
        intervalDays: monthsVal * 30,
        lastDoneOdo: parsedOdo,
        lastDoneDate: date || asOfDate,
        baselineCost: total,
        isExactFixedCost: category === 'tax_insurance',
        frontPsiRecorded: fPsi,
        rearPsiRecorded: rPsi,
        active: true,
        notes: note.trim() || undefined,
      };
    }

    const logId = `maint_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`;
    const newLog: MaintenanceLog = {
      maintenanceId: logId,
      vehicleId: vehicle.vehicleId,
      scheduleId: scheduleIdToLink,
      date: date || asOfDate,
      odoKm: parsedOdo,
      title: cleanTitle,
      category,
      partsCost: pCost,
      laborCost: lCost,
      totalCost: total,
      linkedPartsTxRefId: sendToMoneyHub && pCost > 0 && !partsPreBought ? `car_hub:maint:${logId}:parts` : undefined,
      linkedLaborTxRefId: sendToMoneyHub && lCost > 0 ? `car_hub:maint:${logId}:labor` : undefined,
      partsPreBought,
      skipHubOutbox: !sendToMoneyHub,
      workshop: workshop.trim() || '-',
      frontPsiAfter: fPsi,
      rearPsiAfter: rPsi,
      taxDeductible: false,
      notes: note.trim() || undefined,
    };

    if (newSchedule) {
      onBatchAddMaintenance([newLog], [newSchedule]);
    } else {
      onAddMaintenanceLog(newLog);
    }

    onToast(
      sendToMoneyHub
        ? `บันทึก "${cleanTitle}"${total > 0 ? ` (${formatThb(total)}) ส่งไปรอบันทึกใน Money Expense แล้ว` : ' แล้ว'}`
        : `บันทึกประวัติย้อนหลัง "${cleanTitle}" เฉพาะใน CarHub แล้ว (ไม่ส่งกวน Money Expense)`,
      'success'
    );
    setSelectedScheduleId('');
    setTitle('');
    setPartsCost('');
    setLaborCost('');
    setWorkshop('');
    setNote('');
  };

  const handleReceiptPick = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    setIsScanningReceipt(true);
    try {
      const media = await fileToBase64Media(file);
      const parsed = await analyzeMaintenanceReceiptWithGemini({
        ...media,
        vehicleLabel: `${vehicle.name} (${vehicle.plateNumber})`,
        currentOdoKm: liveOdo,
        fallbackDate: asOfDate,
      });
      if (parsed.items.length === 0) {
        onToast('AI ไม่พบรายการซ่อมบำรุงในรูปใบเสร็จนี้', 'error');
      } else {
        setScannedReceipt(parsed);
        setReceiptOdoInput(String(Math.round(parsed.odoKm ?? liveOdo)));
        setReceiptRecurFlags(
          parsed.items.map(
            (it) =>
              it.category === 'pm_scheduled' ||
              it.category === 'tax_insurance' ||
              Boolean(it.suggestedIntervalKm || it.suggestedIntervalMonths)
          )
        );
      }
    } catch (err) {
      onToast(err instanceof Error ? err.message : 'สแกนใบเสร็จ AI ล้มเหลว', 'error');
    } finally {
      setIsScanningReceipt(false);
    }
  };

  const updateScannedItem = (idx: number, patch: Partial<ScannedMaintenanceItem>) => {
    setScannedReceipt((prev) =>
      prev
        ? {
            ...prev,
            items: prev.items.map((it, i) => (i === idx ? { ...it, ...patch } : it)),
          }
        : null
    );
  };

  const handleSaveScannedBatch = () => {
    if (!scannedReceipt) return;
    const finalOdo = Number(receiptOdoInput) || liveOdo;
    const newLogs: MaintenanceLog[] = [];
    const newScheds: MaintenanceSchedule[] = [];

    scannedReceipt.items.forEach((it, idx) => {
      const clean = it.title.trim();
      if (!clean) return;
      const recur = receiptRecurFlags[idx] ?? false;
      const schedId = recur
        ? `sched_${Date.now()}_${idx}_${Math.random().toString(36).slice(2, 5)}`
        : undefined;
      if (schedId) {
        newScheds.push({
          scheduleId: schedId,
          vehicleId: vehicle.vehicleId,
          title: clean,
          category: it.category,
          intervalKm: it.suggestedIntervalKm ?? (it.category === 'pm_scheduled' ? 10000 : 0),
          intervalDays: (it.suggestedIntervalMonths ?? (it.category === 'tax_insurance' ? 12 : 6)) * 30,
          lastDoneOdo: finalOdo,
          lastDoneDate: scannedReceipt.date || asOfDate,
          baselineCost: roundMoney(it.partsCost + it.laborCost),
          isExactFixedCost: it.category === 'tax_insurance',
          active: true,
          notes: it.note || undefined,
        });
      }
      const logId = `maint_${Date.now()}_${idx}_${Math.random().toString(36).slice(2, 5)}`;
      newLogs.push({
        maintenanceId: logId,
        vehicleId: vehicle.vehicleId,
        scheduleId: schedId,
        date: scannedReceipt.date || asOfDate,
        odoKm: finalOdo,
        title: clean,
        category: it.category,
        partsCost: roundMoney(it.partsCost),
        laborCost: roundMoney(it.laborCost),
        totalCost: roundMoney(it.partsCost + it.laborCost),
        linkedPartsTxRefId: sendReceiptToMoneyHub && it.partsCost > 0 ? `car_hub:maint:${logId}:parts` : undefined,
        linkedLaborTxRefId: sendReceiptToMoneyHub && it.laborCost > 0 ? `car_hub:maint:${logId}:labor` : undefined,
        partsPreBought: false,
        skipHubOutbox: !sendReceiptToMoneyHub,
        workshop: scannedReceipt.workshop || '-',
        taxDeductible: false,
        notes: it.note || undefined,
      });
    });

    onBatchAddMaintenance(newLogs, newScheds);
    setScannedReceipt(null);
    onToast(
      sendReceiptToMoneyHub
        ? `บันทึก ${newLogs.length} รายการ (ส่งไปรอบันทึกใน Money Expense แล้ว)`
        : `บันทึกประวัติย้อนหลัง ${newLogs.length} รายการใน CarHub แล้ว (ไม่รบกวน Money Expense)`,
      'success'
    );
  };

  return (
    <div className="space-y-5">
      <DesktopAnatomyXrayCard
        vehicle={vehicle}
        schedules={schedules}
        logs={logs}
        liveOdoKm={liveOdo}
        totalSpentBaht={totalMaintSpentThisCar}
      />

      <input
        ref={receiptInputRef}
        type="file"
        accept="image/*"
        className="hidden"
        onChange={handleReceiptPick}
      />

      {/* AI Receipt Review Panel */}
      {scannedReceipt && (
        <div className="crystal-card rounded-2xl p-5 border border-sky-400/40 space-y-3">
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <div className="flex items-center gap-2">
              <Sparkles className="w-4 h-4 text-sky-300" />
              <h3 className="text-sm font-semibold text-slate-900 dark:text-white">
                ตรวจสอบรายการจากใบเสร็จ AI ({scannedReceipt.items.length} รายการ)
              </h3>
            </div>
            <button
              type="button"
              onClick={() => setScannedReceipt(null)}
              className="text-xs text-slate-400 hover:text-slate-900 dark:hover:text-white cursor-pointer"
            >
              ปิดหน้าต่างนี้
            </button>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">วันที่ใบเสร็จ</label>
              <input
                type="date"
                value={scannedReceipt.date}
                onChange={(e) => setScannedReceipt({ ...scannedReceipt, date: e.target.value })}
                className="crystal-input rounded-xl px-2.5 py-1.5 text-xs w-full"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">เลขไมล์ ODO (กม.)</label>
              <input
                type="number"
                value={receiptOdoInput}
                onChange={(e) => setReceiptOdoInput(e.target.value)}
                className="crystal-input rounded-xl px-2.5 py-1.5 text-xs w-full tabular-nums"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">อู่ / ศูนย์บริการ</label>
              <input
                type="text"
                value={scannedReceipt.workshop}
                onChange={(e) => setScannedReceipt({ ...scannedReceipt, workshop: e.target.value })}
                className="crystal-input rounded-xl px-2.5 py-1.5 text-xs w-full"
              />
            </div>
          </div>

          <div className="space-y-2 max-h-72 overflow-y-auto pr-1">
            {scannedReceipt.items.map((item, idx) => (
              <div
                key={idx}
                className="p-3 rounded-xl bg-slate-50 dark:bg-white/[0.04] border border-slate-200 dark:border-white/10 space-y-2"
              >
                <div className="flex items-center gap-2">
                  <input
                    type="text"
                    value={item.title}
                    onChange={(e) => updateScannedItem(idx, { title: e.target.value })}
                    className="crystal-input rounded-lg px-2.5 py-1.5 text-xs flex-1"
                    placeholder="ชื่อรายการ"
                  />
                  <select
                    value={item.category}
                    onChange={(e) =>
                      updateScannedItem(idx, { category: e.target.value as MaintenanceCategory })
                    }
                    className="crystal-input rounded-lg px-2 py-1.5 text-xs"
                  >
                    {CATEGORY_ORDER.map((c) => (
                      <option key={c} value={c}>
                        {CATEGORY_LABELS[c]}
                      </option>
                    ))}
                  </select>
                  <button
                    type="button"
                    onClick={() => {
                      setScannedReceipt({
                        ...scannedReceipt,
                        items: scannedReceipt.items.filter((_, i) => i !== idx),
                      });
                      setReceiptRecurFlags((prev) => prev.filter((_, i) => i !== idx));
                    }}
                    className="p-1.5 text-rose-300 hover:text-rose-200 cursor-pointer"
                    title="ลบรายการนี้"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                  </button>
                </div>
                <div className="grid grid-cols-2 sm:grid-cols-4 gap-2 items-center text-xs">
                  <input
                    type="number"
                    step="0.01"
                    value={item.partsCost}
                    onChange={(e) => updateScannedItem(idx, { partsCost: Number(e.target.value) || 0 })}
                    placeholder="ค่าอะไหล่"
                    className="crystal-input rounded-lg px-2 py-1 text-xs tabular-nums"
                  />
                  <input
                    type="number"
                    step="0.01"
                    value={item.laborCost}
                    onChange={(e) => updateScannedItem(idx, { laborCost: Number(e.target.value) || 0 })}
                    placeholder="ค่าแรง"
                    className="crystal-input rounded-lg px-2 py-1 text-xs tabular-nums"
                  />
                  <label className="flex items-center gap-1.5 text-[11px] text-slate-600 dark:text-slate-300 col-span-2 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={receiptRecurFlags[idx] ?? false}
                      onChange={(e) =>
                        setReceiptRecurFlags((prev) =>
                          prev.map((flag, i) => (i === idx ? e.target.checked : flag))
                        )
                      }
                      className="rounded accent-sky-400"
                    />
                    <span>ตั้งแจ้งเตือนซ้ำรอบหน้า</span>
                  </label>
                </div>
              </div>
            ))}
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
            <div className="flex flex-wrap items-center gap-3">
              <button
                type="button"
                onClick={() => {
                  setScannedReceipt({
                    ...scannedReceipt,
                    items: [
                      ...scannedReceipt.items,
                      {
                        title: '',
                        category: 'parts_repair',
                        partsCost: 0,
                        laborCost: 0,
                        suggestedIntervalKm: null,
                        suggestedIntervalMonths: null,
                        note: '',
                      },
                    ],
                  });
                  setReceiptRecurFlags((prev) => [...prev, false]);
                }}
                className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-semibold cursor-pointer"
              >
                + เพิ่มรายการอะไหล่ในบิลนี้
              </button>

              <label className="flex items-center gap-2 text-xs text-slate-600 dark:text-slate-300 cursor-pointer">
                <input
                  type="checkbox"
                  checked={sendReceiptToMoneyHub}
                  onChange={(e) => setSendReceiptToMoneyHub(e.target.checked)}
                  className="rounded accent-emerald-400"
                />
                <span>ส่งยอดไป &ldquo;รอบันทึก&rdquo; ใน Money Expense (ติ๊กออกหากลงบิลซ่อมเก่าก่อนใช้แอป)</span>
              </label>
            </div>

            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setScannedReceipt(null)}
                className="crystal-btn-ghost rounded-xl px-4 py-2 text-xs cursor-pointer"
              >
                ยกเลิก
              </button>
              <button
                type="button"
                onClick={handleSaveScannedBatch}
                className="crystal-btn-primary rounded-xl px-4 py-2 text-xs font-semibold cursor-pointer"
              >
                {sendReceiptToMoneyHub
                  ? `บันทึกบิล (${scannedReceipt.items.length} รายการ • รอยืนยันใน MoneyHub)`
                  : `บันทึกประวัติย้อนหลัง (${scannedReceipt.items.length} รายการ)`}
              </button>
            </div>
          </div>
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-5 gap-4">
        {/* Maintenance Schedule Tracker (4 Categories, User-Entered Only) */}
        <div className="crystal-card rounded-2xl p-5 lg:col-span-3 space-y-3">
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <div className="flex items-center gap-2">
              <Wrench className="w-4 h-4 text-sky-300" />
              <h2 className="text-sm font-semibold text-slate-900 dark:text-white">
                รายการซ่อมบำรุง &amp; เงาแจ้งเตือนตามรอบ (Whichever-Comes-First)
              </h2>
            </div>
            <div className="flex items-center gap-2 flex-wrap">
              <button
                type="button"
                onClick={() => {
                  setScannedReceipt({
                    date: asOfDate,
                    odoKm: Math.round(liveOdo),
                    workshop: '',
                    items: [
                      {
                        title: '',
                        category: 'parts_repair',
                        partsCost: 0,
                        laborCost: 0,
                        suggestedIntervalKm: null,
                        suggestedIntervalMonths: null,
                        note: '',
                      },
                    ],
                  });
                  setReceiptOdoInput(String(Math.round(liveOdo)));
                  setReceiptRecurFlags([false]);
                }}
                className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-semibold flex items-center gap-1.5 cursor-pointer"
              >
                <Plus className="w-3.5 h-3.5 text-emerald-300" />
                <span>ลงบิลอู่หลายชิ้น / ย้อนหลัง</span>
              </button>
              <button
                type="button"
                disabled={isScanningReceipt}
                onClick={() => receiptInputRef.current?.click()}
                className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-medium flex items-center gap-1.5 cursor-pointer"
              >
                <Camera className="w-3.5 h-3.5 text-sky-300" />
                <span>{isScanningReceipt ? 'AI กำลังอ่าน...' : 'สแกนใบเสร็จ AI'}</span>
              </button>
              {vSchedules.length > 0 &&
                (confirmClearAll ? (
                  <div className="flex items-center gap-1">
                    <button
                      type="button"
                      onClick={() => {
                        onClearAllSchedules();
                        setConfirmClearAll(false);
                      }}
                      className="px-2.5 py-1.5 rounded-xl bg-rose-600 text-white text-xs font-semibold cursor-pointer"
                    >
                      ยืนยันล้างทั้งหมด
                    </button>
                    <button
                      type="button"
                      onClick={() => setConfirmClearAll(false)}
                      className="px-2 py-1.5 text-xs text-slate-400 cursor-pointer"
                    >
                      ยกเลิก
                    </button>
                  </div>
                ) : (
                  <button
                    type="button"
                    onClick={() => setConfirmClearAll(true)}
                    className="px-2.5 py-1.5 rounded-xl bg-rose-500/10 hover:bg-rose-500/20 text-rose-300 border border-rose-400/30 text-xs flex items-center gap-1 cursor-pointer"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                    <span>ล้างรายการทั้งหมด</span>
                  </button>
                ))}
            </div>
          </div>

          <div className="flex flex-wrap gap-1.5">
            <button
              type="button"
              onClick={() => setCategoryFilter('all')}
              className={`px-2.5 py-1 rounded-lg text-[11px] font-medium border cursor-pointer ${
                categoryFilter === 'all'
                  ? 'bg-sky-500/20 text-sky-200 border-sky-400/50'
                  : 'bg-slate-50 dark:bg-white/[0.03] text-slate-600 dark:text-slate-300 border-slate-200 dark:border-white/10'
              }`}
            >
              ทั้งหมด ({vSchedules.length})
            </button>
            {CATEGORY_ORDER.map((cat) => (
              <button
                key={cat}
                type="button"
                onClick={() => setCategoryFilter(cat)}
                className={`px-2.5 py-1 rounded-lg text-[11px] font-medium border cursor-pointer ${
                  categoryFilter === cat
                    ? 'bg-sky-500/20 text-sky-200 border-sky-400/50'
                    : 'bg-slate-50 dark:bg-white/[0.03] text-slate-600 dark:text-slate-300 border-slate-200 dark:border-white/10'
                }`}
              >
                {CATEGORY_LABELS[cat]}
              </button>
            ))}
          </div>

          <div className="space-y-2.5 max-h-[540px] overflow-y-auto pr-1">
            {forecasts.length === 0 && (
              <div className="text-xs text-slate-400 py-10 text-center border border-dashed border-slate-200 dark:border-white/10 rounded-xl space-y-1">
                <p className="text-slate-600 dark:text-slate-300 font-medium">ยังไม่มีรอบซ่อมบำรุงที่ตั้งไว้</p>
                <p>กรอกแบบฟอร์ม 5 ขั้นตอนทางขวา หรือกด &quot;สแกนใบเสร็จ AI&quot; เพื่อเพิ่มรายการของคุณเอง</p>
              </div>
            )}
            {forecasts.map((item) => {
              const barColor =
                item.urgency === 'overdue'
                  ? 'bg-rose-400'
                  : item.urgency === 'due_soon'
                    ? 'bg-amber-400'
                    : 'bg-emerald-400';
              return (
                <div
                  key={item.schedule.scheduleId}
                  onClick={() => handleSelectSchedule(item.schedule.scheduleId)}
                  className="p-3 rounded-xl bg-slate-50 dark:bg-white/[0.04] hover:bg-slate-100 dark:hover:bg-white/[0.07] border border-slate-200 dark:border-white/10 transition-colors cursor-pointer space-y-2"
                >
                  <div className="flex items-center justify-between gap-2 text-xs">
                    <div className="flex items-center gap-2 min-w-0">
                      <span className="font-semibold text-slate-900 dark:text-white truncate">{item.schedule.title}</span>
                      <span className="px-2 py-0.5 rounded-full text-[10px] bg-slate-200/70 dark:bg-white/10 text-slate-600 dark:text-slate-300 shrink-0">
                        {CATEGORY_LABELS[item.schedule.category] ?? item.schedule.category}
                      </span>
                    </div>
                    <div className="flex items-center gap-2 shrink-0">
                      {item.estimatedCost > 0 && (
                        <span className="tabular-nums text-amber-200 font-semibold">
                          ~{formatThb(item.estimatedCost)}
                        </span>
                      )}
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          onDeleteSchedule(item.schedule.scheduleId);
                        }}
                        className="p-1 text-slate-400 hover:text-rose-300 cursor-pointer"
                        title="ลบรายการแจ้งเตือนนี้"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                    </div>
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

        {/* 5-Step Custom Maintenance Form */}
        <form onSubmit={handleSubmit} className="crystal-card rounded-2xl p-5 lg:col-span-2 space-y-3">
          <div className="flex items-center gap-2">
            <Droplets className="w-4 h-4 text-emerald-300" />
            <h2 className="text-sm font-semibold text-slate-900 dark:text-white">เพิ่ม / บันทึกซ่อมบำรุง (5 ขั้นตอน)</h2>
          </div>

          {vSchedules.length > 0 && (
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">
                เชื่อมรอบที่ตั้งไว้ (หรือเว้นว่างเพื่อเพิ่มรายการใหม่)
              </label>
              <select
                value={selectedScheduleId}
                onChange={(e) => handleSelectSchedule(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
              >
                <option value="">-- เพิ่มรายการใหม่เอง --</option>
                {vSchedules.map((s) => (
                  <option key={s.scheduleId} value={s.scheduleId}>
                    {s.title}
                  </option>
                ))}
              </select>
            </div>
          )}

          {/* Step 1 */}
          <div>
            <label className="block text-[11px] text-slate-400 mb-1">
              1) ชิ้นส่วน หรือ งานที่ทำ (พิมพ์เองได้เลย)
            </label>
            <input
              type="text"
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              placeholder="เช่น Engine Coolant, ปีกนก, ล้างแอร์, ตรอ./พ.ร.บ."
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
            />
          </div>

          {/* Step 2 */}
          <div>
            <label className="block text-[11px] text-slate-400 mb-1">2) หมวดหมู่</label>
            <div className="grid grid-cols-2 gap-1.5">
              {CATEGORY_ORDER.map((cat) => (
                <button
                  key={cat}
                  type="button"
                  onClick={() => handleSelectCategory(cat)}
                  className={`px-2.5 py-1.5 rounded-xl text-[11px] font-medium border text-left cursor-pointer transition-colors ${
                    category === cat
                      ? 'bg-emerald-500/20 text-emerald-200 border-emerald-400/50'
                      : 'bg-slate-50 dark:bg-white/[0.03] text-slate-600 dark:text-slate-300 border-slate-200 dark:border-white/10 hover:bg-slate-100 dark:hover:bg-white/[0.07]'
                  }`}
                >
                  {CATEGORY_LABELS[cat]}
                </button>
              ))}
            </div>
          </div>

          {/* Steps 3 & 4 */}
          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">3) ODO ที่เปลี่ยน (กม.)</label>
              <input
                type="number"
                value={odoKm}
                onChange={(e) => setOdoKm(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">4) วันที่เปลี่ยน</label>
              <input
                type="date"
                value={date}
                onChange={(e) => setDate(e.target.value)}
                className="crystal-input rounded-xl px-2.5 py-2 text-xs w-full"
              />
            </div>
          </div>

          {/* Step 5: Recurrence */}
          {!selectedScheduleId && (
            <div className="p-3 rounded-xl bg-slate-50 dark:bg-white/[0.03] border border-slate-200 dark:border-white/10 space-y-2">
              <label className="flex items-center justify-between text-xs text-slate-700 dark:text-slate-200 cursor-pointer">
                <span className="font-medium">5) แจ้งเตือนซ้ำรอบหน้า (ODO หรือ เวลา อย่างใดถึงก่อน)</span>
                <input
                  type="checkbox"
                  checked={enableRecurrence}
                  onChange={(e) => setEnableRecurrence(e.target.checked)}
                  className="rounded accent-emerald-400"
                />
              </label>
              {enableRecurrence && (
                <div className="grid grid-cols-2 gap-2">
                  <div>
                    <label className="block text-[10px] text-slate-400 mb-1">ทุก ๆ ระยะ (กม.)</label>
                    <input
                      type="number"
                      value={intervalKm}
                      onChange={(e) => setIntervalKm(e.target.value)}
                      placeholder="0 = ไม่ใช้ระยะ กม."
                      className="crystal-input rounded-lg px-2.5 py-1.5 text-xs w-full tabular-nums"
                    />
                  </div>
                  <div>
                    <label className="block text-[10px] text-slate-400 mb-1">ทุก ๆ เวลา (เดือน)</label>
                    <input
                      type="number"
                      value={intervalMonths}
                      onChange={(e) => setIntervalMonths(e.target.value)}
                      placeholder="เช่น 6 หรือ 12"
                      className="crystal-input rounded-lg px-2.5 py-1.5 text-xs w-full tabular-nums"
                    />
                  </div>
                </div>
              )}
            </div>
          )}

          {/* Optional Costs */}
          <div className="grid grid-cols-2 gap-2">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">ค่าอะไหล่ / เบี้ย (฿)</label>
              <input
                type="number"
                step="0.01"
                inputMode="decimal"
                value={partsCost}
                onChange={(e) => setPartsCost(e.target.value)}
                placeholder="0.00"
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">ค่าแรงช่าง (฿)</label>
              <input
                type="number"
                step="0.01"
                inputMode="decimal"
                value={laborCost}
                onChange={(e) => setLaborCost(e.target.value)}
                placeholder="0.00"
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
          </div>

          <div className="grid grid-cols-2 gap-2">
            <input
              type="text"
              value={workshop}
              onChange={(e) => setWorkshop(e.target.value)}
              placeholder="อู่ / ศูนย์ / ร้านล้างรถ"
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
            />
            <input
              type="text"
              value={note}
              onChange={(e) => setNote(e.target.value)}
              placeholder="หมายเหตุ"
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
            />
          </div>

          <label className="flex items-center gap-2 text-xs text-slate-600 dark:text-slate-300 cursor-pointer">
            <input
              type="checkbox"
              checked={sendToMoneyHub}
              onChange={(e) => setSendToMoneyHub(e.target.checked)}
              className="rounded accent-emerald-400"
            />
            <span>ส่งไป &ldquo;รอบันทึก&rdquo; ใน Money Expense (ติ๊กออกหากลงประวัติซ่อมย้อนหลังก่อนเริ่มใช้แอป)</span>
          </label>

          <label className="flex items-center gap-2 text-xs text-slate-600 dark:text-slate-300 cursor-pointer">
            <input
              type="checkbox"
              checked={partsPreBought}
              onChange={(e) => setPartsPreBought(e.target.checked)}
              className="rounded accent-sky-400"
            />
            <span>ซื้ออะไหล่มาเองแล้ว (ไม่ส่งค่าอะไหล่เข้า Money Expense Inbox)</span>
          </label>

          <div className="grid grid-cols-2 gap-2 pt-1 border-t border-slate-200 dark:border-white/10">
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
        <h2 className="text-sm font-semibold text-slate-900 dark:text-white">
          ประวัติการซ่อมบำรุง &amp; ดูแลรถ ({vLogs.length} รายการ)
        </h2>
        <div className="overflow-x-auto">
          <table className="w-full text-xs crystal-table">
            <thead>
              <tr className="text-left text-slate-400 border-b border-slate-200 dark:border-white/10">
                <th className="py-2 pr-3">วันที่</th>
                <th className="py-2 pr-3">ODO</th>
                <th className="py-2 pr-3">รายการ</th>
                <th className="py-2 pr-3">ค่าอะไหล่</th>
                <th className="py-2 pr-3">ค่าแรง</th>
                <th className="py-2 pr-3">รวม</th>
                <th className="py-2 pr-3">ลมยาง (หน้า/หลัง)</th>
                <th className="py-2 pr-3">Hub Sync Ref</th>
                <th className="py-2 text-right">ลบ</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-white/[0.06]">
              {[...vLogs].reverse().map((m) => (
                <tr key={m.maintenanceId} className="hover:bg-white/[0.02]">
                  <td className="py-2.5 pr-3 tabular-nums text-slate-600 dark:text-slate-300">{m.date}</td>
                  <td className="py-2.5 pr-3 tabular-nums text-slate-900 dark:text-white">{formatKm(m.odoKm)}</td>
                  <td className="py-2.5 pr-3">
                    <div className="text-slate-100 font-medium">{m.title}</div>
                    <div className="text-[11px] text-slate-400">
                      {CATEGORY_LABELS[m.category] ?? m.category} • {m.workshop}
                    </div>
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-slate-600 dark:text-slate-300">
                    {formatThb(m.partsCost)}
                    {m.partsPreBought && (
                      <span className="ml-1 text-[10px] text-amber-300">(Pre-bought)</span>
                    )}
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-slate-600 dark:text-slate-300">{formatThb(m.laborCost)}</td>
                  <td className="py-2.5 pr-3 tabular-nums text-emerald-300 font-semibold">
                    {formatThb(m.totalCost)}
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-sky-300">
                    {m.frontPsiAfter || m.rearPsiAfter
                      ? `${m.frontPsiAfter ?? '-'} / ${m.rearPsiAfter ?? '-'} PSI`
                      : '-'}
                  </td>
                  <td className="py-2.5 pr-3 text-[11px] text-slate-400">
                    {m.linkedPartsTxRefId || m.linkedLaborTxRefId ? (
                      <span className="inline-flex items-center gap-1 text-emerald-300">
                        <Check className="w-3 h-3" /> Split Linked
                      </span>
                    ) : (
                      '-'
                    )}
                  </td>
                  <td className="py-2.5 text-right">
                    <button
                      type="button"
                      onClick={() => onDeleteMaintenanceLog(m.maintenanceId)}
                      className="p-1 text-slate-400 hover:text-rose-300 cursor-pointer"
                      title="ลบประวัติซ่อมบำรุง"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                    </button>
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
