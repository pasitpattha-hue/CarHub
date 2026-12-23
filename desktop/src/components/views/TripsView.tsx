import { useState } from 'react';
import { CheckCircle2, Compass, Plus, Scale, Ticket } from 'lucide-react';
import {
  checkOdoSanity,
  isInitialOdoSpikeTrip,
  reconcileTripsWithOdo,
  resolveVehicleInitialOdoKm,
} from '../../engines/odoReconciliation';
import type { TollOtherLog, TripLog, Vehicle } from '../../types/carhub';
import { formatKm, formatNumber, formatThb, roundMoney } from '../../utils/formatters';

type TollOtherCategory = TollOtherLog['category'];

interface TripsViewProps {
  vehicle: Vehicle;
  trips: TripLog[];
  tollsOther: TollOtherLog[];
  onReconcileTrips: (newConfirmedOdo: number, reconciledTrips: TripLog[], inferredInitialOdoKm?: number) => void;
  onAddManualTrip: (trip: TripLog) => void;
  onAddTravelExpense: (toll: TollOtherLog) => void;
  onToast: (msg: string, type?: 'success' | 'error' | 'info') => void;
}

const TRAVEL_CATEGORY_LABELS: Record<TollOtherCategory, string> = {
  m_pass: 'M-Pass (กรมทางหลวง)',
  easy_pass: 'Easy Pass (กทพ.)',
  m_flow: 'M-Flow (วิ่งก่อนจ่ายทีหลัง)',
  parking_fee: 'ค่าจอดรถ',
  fine: 'ค่าปรับจราจร',
  car_wash: 'ล้างรถ',
  other: 'ค่าเดินทางอื่น ๆ',
};

const TRAVEL_CATEGORIES: TollOtherCategory[] = ['m_pass', 'easy_pass', 'm_flow', 'parking_fee', 'fine', 'other'];

export function TripsView({
  vehicle,
  trips,
  tollsOther,
  onReconcileTrips,
  onAddManualTrip,
  onAddTravelExpense,
  onToast,
}: TripsViewProps) {
  const vTrips = trips
    .filter((t) => t.vehicleId === vehicle.vehicleId)
    .filter((t) => !isInitialOdoSpikeTrip(t));
  const startingOdoKm = resolveVehicleInitialOdoKm(vehicle, [], vTrips);
  const vTravelLogs = tollsOther.filter(
    (t) => t.vehicleId === vehicle.vehicleId && t.category !== 'car_wash'
  );
  const travelTotal = vTravelLogs.reduce((sum, t) => sum + t.amount, 0);
  const pendingTrips = vTrips.filter((t) => !t.isReconciled);
  const pendingRawGps = pendingTrips.reduce((s, t) => s + t.rawGpsKm, 0);

  const [checkpointOdo, setCheckpointOdo] = useState<string>(
    String(Math.round(vehicle.currentOdoKm + pendingRawGps))
  );
  const [originInput, setOriginInput] = useState('Home Demo');
  const [destInput, setDestInput] = useState('Destination Demo');
  const [rawGpsInput, setRawGpsInput] = useState('15.5');

  const [travelCat, setTravelCat] = useState<TollOtherCategory>('m_pass');
  const [isMpassTopUp, setIsMpassTopUp] = useState(false);
  const [travelTitle, setTravelTitle] = useState('[M-Pass ผ่านด่าน] ');
  const [travelAmount, setTravelAmount] = useState('50');
  const [travelDate, setTravelDate] = useState(new Date().toISOString().slice(0, 10));
  const [travelNote, setTravelNote] = useState('');

  const rebuildTravelPrefix = (cat: TollOtherCategory, topUp: boolean): string => {
    if (cat === 'm_pass') return topUp ? '[M-Pass เติมเงิน] ' : '[M-Pass ผ่านด่าน] ';
    if (cat === 'easy_pass') return topUp ? '[Easy Pass เติมเงิน] ' : '[Easy Pass ผ่านด่าน] ';
    if (cat === 'm_flow') return '[M-Flow ผ่านด่าน] ';
    return '';
  };

  const handleAddTravel = (e: React.FormEvent) => {
    e.preventDefault();
    const amt = roundMoney(Number(travelAmount) || 0);
    if (amt <= 0) {
      onToast('กรุณาระบุจำนวนเงินค่าเดินทางมากกว่า 0 บาท', 'error');
      return;
    }
    const finalTitle = travelTitle.trim() || TRAVEL_CATEGORY_LABELS[travelCat];
    const id = `toll_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`;
    onAddTravelExpense({
      tollId: id,
      vehicleId: vehicle.vehicleId,
      date: travelDate || new Date().toISOString().slice(0, 10),
      category: travelCat,
      title: finalTitle,
      amount: amt,
      externalRefId: `car_hub:toll:${id}`,
      notes: travelNote.trim() || undefined,
    });
    onToast(`บันทึกค่าเดินทาง ${finalTitle} ฿${amt.toLocaleString()} แล้ว (พร้อมส่ง Money Expense)`, 'success');
    setTravelTitle(rebuildTravelPrefix(travelCat, isMpassTopUp));
    setTravelNote('');
  };

  const handleReconcile = () => {
    const newOdo = Number(checkpointOdo);
    if (!Number.isFinite(newOdo) || newOdo <= vehicle.currentOdoKm) {
      onToast('กรุณาระบุเลขไมล์ ODO ใหม่ที่มากกว่าเลขไมล์เดิม', 'error');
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

    const res = reconcileTripsWithOdo({
      vehicleId: vehicle.vehicleId,
      lastConfirmedOdoKm: vehicle.currentOdoKm,
      newConfirmedOdoKm: newOdo,
      pendingTrips,
    });

    const reconciledById = new Map(res.reconciledTrips.map((t) => [t.tripId, t]));
    const mergedTrips = [
      ...vTrips.map((t) => reconciledById.get(t.tripId) || t),
      ...res.reconciledTrips.filter((t) => !vTrips.some((existing) => existing.tripId === t.tripId)),
    ];

    onReconcileTrips(newOdo, mergedTrips, res.inferredInitialOdoKm);
    if (res.alerts.length > 0) {
      onToast(res.alerts.map((a) => a.messageTh).join(' | '), 'info');
    } else if (res.inferredInitialOdoKm && res.deltaOdoKm === 0) {
      onToast(
        `ตั้งเลขไมล์เริ่มต้นรถเป็น ${formatKm(res.inferredInitialOdoKm)} แล้ว (ไม่นับเป็นระยะทางวิ่งในกราฟ)`,
        'success'
      );
    } else {
      onToast(
        `ปรับเทียบ ODO สำเร็จ (Δ ${formatNumber(res.deltaOdoKm, 1)} km • scaleFactor ${res.scaleFactor})`,
        'success'
      );
    }
  };

  const handleAddTrip = (e: React.FormEvent) => {
    e.preventDefault();
    const gps = Number(rawGpsInput);
    if (!Number.isFinite(gps) || gps <= 0) {
      onToast('กรุณากรอกระยะทาง GPS มากกว่า 0', 'error');
      return;
    }
    const now = new Date();
    const newTrip: TripLog = {
      tripId: `trip-${Date.now()}`,
      vehicleId: vehicle.vehicleId,
      date: now.toISOString().slice(0, 10),
      startTime: '08:30',
      endTime: '09:05',
      originLabel: originInput.trim() || 'Origin',
      destinationLabel: destInput.trim() || 'Destination',
      rawGpsKm: gps,
      adjustedOdoKm: gps,
      scaleFactor: 1,
      checkpointStartOdo: vehicle.currentOdoKm,
      triggerSource: 'manual',
      isReconciled: false,
    };
    onAddManualTrip(newTrip);
    onToast(`เพิ่มทริป ${gps} km (รอปรับเทียบ ODO)`, 'success');
  };

  return (
    <div className="space-y-5">
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        {/* ODO Proportional Reconciliation Box */}
        <div className="crystal-card rounded-2xl p-5 space-y-3">
          <div className="flex items-center gap-2">
            <Scale className="w-4 h-4 text-sky-300" />
            <h2 className="text-sm font-semibold text-slate-900 dark:text-white">
              100% Proportional ODO Reconciliation (dᵢ = gᵢ × ΔODO / ΣGPS)
            </h2>
          </div>
          <p className="text-xs text-slate-400">
            เลขไมล์ยืนยันล่าสุด: <strong className="text-slate-900 dark:text-white">{formatKm(vehicle.currentOdoKm)}</strong> • ทริปรอปรับเทียบ{' '}
            <strong className="text-sky-300">{pendingTrips.length} ทริป</strong> (ΣGPS ={' '}
            <strong className="text-sky-300">{formatNumber(pendingRawGps, 2)} km</strong>)
          </p>
          <div className="flex items-center gap-2">
            <input
              type="number"
              step="0.1"
              value={checkpointOdo}
              onChange={(e) => setCheckpointOdo(e.target.value)}
              placeholder="กรอกเลขไมล์หน้าปัดจริงล่าสุด"
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
            />
            <button
              type="button"
              onClick={handleReconcile}
              className="crystal-btn-primary rounded-xl px-4 py-2 text-xs font-semibold shrink-0 cursor-pointer"
            >
              ปรับเทียบ ODO
            </button>
          </div>
          <p className="text-[11px] text-slate-400">
            * หาก ΣGPS = 0 ระบบจะสร้าง Unlogged Distance Bucket ให้อัตโนมัติเพื่อให้ผลรวมตรงหน้าปัด 100%
          </p>
        </div>

        {/* Add Manual Trip */}
        <form onSubmit={handleAddTrip} className="crystal-card rounded-2xl p-5 space-y-3">
          <div className="flex items-center gap-2">
            <Compass className="w-4 h-4 text-emerald-300" />
            <h2 className="text-sm font-semibold text-slate-900 dark:text-white">บันทึกทริป GPS เพิ่มเติม</h2>
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
            <input
              type="text"
              value={originInput}
              onChange={(e) => setOriginInput(e.target.value)}
              placeholder="ต้นทาง"
              className="crystal-input rounded-xl px-3 py-2 text-xs"
            />
            <input
              type="text"
              value={destInput}
              onChange={(e) => setDestInput(e.target.value)}
              placeholder="ปลายทาง"
              className="crystal-input rounded-xl px-3 py-2 text-xs"
            />
            <input
              type="number"
              step="0.1"
              value={rawGpsInput}
              onChange={(e) => setRawGpsInput(e.target.value)}
              placeholder="ระยะทาง GPS (km)"
              className="crystal-input rounded-xl px-3 py-2 text-xs tabular-nums"
            />
          </div>
          <button
            type="submit"
            className="crystal-btn-ghost rounded-xl px-3.5 py-2 text-xs font-medium flex items-center gap-1.5 cursor-pointer"
          >
            <Plus className="w-3.5 h-3.5 text-emerald-300" />
            <span>เพิ่มทริปเข้าคิวปรับเทียบ</span>
          </button>
        </form>
      </div>

      {/* Dedicated Travel Expenses Section (M-Pass, Easy Pass, M-Flow, Parking, Fines) */}
      <div className="grid grid-cols-1 lg:grid-cols-5 gap-4">
        <form onSubmit={handleAddTravel} className="crystal-card rounded-2xl p-5 lg:col-span-2 space-y-3">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <Ticket className="w-4 h-4 text-amber-300" />
              <h2 className="text-sm font-semibold text-slate-900 dark:text-white">บันทึกค่าเดินทาง &amp; ค่าทางด่วน</h2>
            </div>
            <span className="text-xs font-semibold text-amber-300 tabular-nums">
              รวม {formatThb(travelTotal)}
            </span>
          </div>

          <div className="flex flex-wrap gap-1.5">
            {TRAVEL_CATEGORIES.map((cat) => (
              <button
                key={cat}
                type="button"
                onClick={() => {
                  setTravelCat(cat);
                  setTravelTitle(rebuildTravelPrefix(cat, isMpassTopUp));
                }}
                className={`px-2.5 py-1 rounded-lg text-[11px] font-medium border cursor-pointer transition-colors ${
                  travelCat === cat
                    ? 'bg-amber-500/20 text-amber-200 border-amber-400/50'
                    : 'bg-slate-50 dark:bg-white/[0.03] text-slate-600 dark:text-slate-300 border-slate-200 dark:border-white/10 hover:bg-slate-100 dark:hover:bg-white/[0.08]'
                }`}
              >
                {TRAVEL_CATEGORY_LABELS[cat]}
              </button>
            ))}
          </div>

          {(travelCat === 'm_pass' || travelCat === 'easy_pass') && (
            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => {
                  setIsMpassTopUp(false);
                  setTravelTitle(rebuildTravelPrefix(travelCat, false));
                }}
                className={`flex-1 py-1.5 rounded-lg text-[11px] font-medium border cursor-pointer ${
                  !isMpassTopUp
                    ? 'bg-sky-500/20 text-sky-200 border-sky-400/50'
                    : 'bg-slate-50 dark:bg-white/[0.03] text-slate-400 border-slate-200 dark:border-white/10'
                }`}
              >
                หักผ่านด่าน
              </button>
              <button
                type="button"
                onClick={() => {
                  setIsMpassTopUp(true);
                  setTravelAmount('500');
                  setTravelTitle(rebuildTravelPrefix(travelCat, true));
                }}
                className={`flex-1 py-1.5 rounded-lg text-[11px] font-medium border cursor-pointer ${
                  isMpassTopUp
                    ? 'bg-emerald-500/20 text-emerald-200 border-emerald-400/50'
                    : 'bg-slate-50 dark:bg-white/[0.03] text-slate-400 border-slate-200 dark:border-white/10'
                }`}
              >
                เติมเงินเข้าบัตร
              </button>
            </div>
          )}

          <div className="flex flex-wrap gap-1.5">
            {['30', '50', '60', '80', '100', '300', '500', '1000'].map((amt) => (
              <button
                key={amt}
                type="button"
                onClick={() => setTravelAmount(amt)}
                className="px-2 py-1 rounded-md text-[11px] bg-slate-100/70 dark:bg-white/[0.05] hover:bg-slate-200/70 dark:hover:bg-white/10 text-slate-700 dark:text-slate-200 border border-slate-200 dark:border-white/10 cursor-pointer tabular-nums"
              >
                ฿{amt}
              </button>
            ))}
          </div>

          <input
            type="text"
            value={travelTitle}
            onChange={(e) => setTravelTitle(e.target.value)}
            placeholder="รายละเอียด / ด่านที่ผ่าน เช่น ด่านบางแก้ว"
            className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
          />

          <div className="grid grid-cols-2 gap-2">
            <input
              type="number"
              step="0.01"
              value={travelAmount}
              onChange={(e) => setTravelAmount(e.target.value)}
              placeholder="จำนวนเงิน (฿)"
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
            />
            <input
              type="date"
              value={travelDate}
              onChange={(e) => setTravelDate(e.target.value)}
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
            />
          </div>

          <input
            type="text"
            value={travelNote}
            onChange={(e) => setTravelNote(e.target.value)}
            placeholder="หมายเหตุ (ถ้ามี)"
            className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
          />

          <button
            type="submit"
            className="w-full crystal-btn-primary rounded-xl py-2.5 text-xs font-semibold flex items-center justify-center gap-1.5 cursor-pointer"
          >
            <Plus className="w-4 h-4" />
            <span>บันทึกค่าเดินทาง &amp; ส่งเข้า Money Expense</span>
          </button>
        </form>

        <div className="crystal-card rounded-2xl p-5 lg:col-span-3 space-y-3">
          <div className="flex items-center justify-between gap-2">
            <h2 className="text-sm font-semibold text-slate-900 dark:text-white">
              รายการค่าเดินทาง &amp; ทางด่วน ({vTravelLogs.length} รายการ)
            </h2>
            <span className="text-[11px] text-slate-400">แยกออกจากค่าซ่อมบำรุง</span>
          </div>
          {vTravelLogs.length === 0 ? (
            <div className="text-xs text-slate-400 py-8 text-center">
              ยังไม่มีรายการค่าทางด่วน / M-Pass / ค่าจอดรถ (ซิงค์อัตโนมัติจากการดักจับแจ้งเตือน M-Pass บนมือถือ)
            </div>
          ) : (
            <div className="overflow-x-auto max-h-72 overflow-y-auto">
              <table className="w-full text-xs crystal-table">
                <thead>
                  <tr className="text-left text-slate-400 border-b border-slate-200 dark:border-white/10">
                    <th className="py-2 pr-3">วันที่</th>
                    <th className="py-2 pr-3">ประเภท</th>
                    <th className="py-2 pr-3">รายละเอียด</th>
                    <th className="py-2 text-right">จำนวนเงิน</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-white/[0.06]">
                  {[...vTravelLogs].reverse().map((t) => (
                    <tr key={t.tollId} className="hover:bg-white/[0.02]">
                      <td className="py-2 pr-3 tabular-nums text-slate-600 dark:text-slate-300">{t.date}</td>
                      <td className="py-2 pr-3">
                        <span className="px-2 py-0.5 rounded-full text-[10px] bg-amber-500/15 text-amber-200 border border-amber-400/20">
                          {TRAVEL_CATEGORY_LABELS[t.category] ?? t.category}
                        </span>
                      </td>
                      <td className="py-2 pr-3 text-slate-100">
                        <div>{t.title}</div>
                        {t.notes && <div className="text-[11px] text-slate-400">{t.notes}</div>}
                      </td>
                      <td className="py-2 text-right tabular-nums text-amber-300 font-semibold">
                        {formatThb(t.amount)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </div>

      {/* Trip Table */}
      <div className="crystal-card rounded-2xl p-5 space-y-3">
        <h2 className="text-sm font-semibold text-slate-900 dark:text-white">
          ตารางทริป: Raw GPS vs Adjusted ODO &amp; scaleFactor ({vTrips.length} ทริป)
        </h2>
        <div className="overflow-x-auto">
          <table className="w-full text-xs crystal-table">
            <thead>
              <tr className="text-left text-slate-400 border-b border-slate-200 dark:border-white/10">
                <th className="py-2 pr-3">วันที่ / เวลา</th>
                <th className="py-2 pr-3">เส้นทาง</th>
                <th className="py-2 pr-3">Raw GPS (km)</th>
                <th className="py-2 pr-3">Adjusted ODO (km)</th>
                <th className="py-2 pr-3">scaleFactor</th>
                <th className="py-2 pr-3">แหล่งทริกเกอร์</th>
                <th className="py-2">สถานะ</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-white/[0.06]">
              {[...vTrips].reverse().map((t) => (
                <tr key={t.tripId} className="hover:bg-white/[0.02]">
                  <td className="py-2.5 pr-3 tabular-nums text-slate-600 dark:text-slate-300">
                    {t.date} <span className="text-slate-500">{t.startTime}–{t.endTime}</span>
                  </td>
                  <td className="py-2.5 pr-3 text-slate-100">
                    {t.originLabel} → {t.destinationLabel}
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-slate-600 dark:text-slate-300">
                    {formatNumber(t.rawGpsKm, 2)} km
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-sky-300 font-semibold">
                    {formatNumber(t.adjustedOdoKm, 2)} km
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-slate-700 dark:text-slate-200">{t.scaleFactor.toFixed(4)}</td>
                  <td className="py-2.5 pr-3">
                    <span className="px-2 py-0.5 rounded-full text-[10px] bg-slate-200/70 dark:bg-white/10 text-slate-600 dark:text-slate-300">
                      {t.triggerSource}
                    </span>
                  </td>
                  <td className="py-2.5">
                    {t.isReconciled ? (
                      <span className="inline-flex items-center gap-1 text-emerald-300">
                        <CheckCircle2 className="w-3.5 h-3.5" /> Reconciled
                      </span>
                    ) : (
                      <span className="text-amber-300">Pending ODO</span>
                    )}
                  </td>
                </tr>
              ))}
              <tr className="bg-emerald-500/10">
                <td className="py-2.5 pr-3 font-semibold text-emerald-300">🏁 จุดเริ่มต้นรถ</td>
                <td className="py-2.5 pr-3 text-slate-700 dark:text-slate-200">
                  เลขไมล์เริ่มต้นรถ (Starting ODO — ไม่นับเป็นระยะทางวิ่งในกราฟ)
                </td>
                <td className="py-2.5 pr-3 tabular-nums text-slate-400">0.00 km</td>
                <td className="py-2.5 pr-3 tabular-nums text-emerald-300 font-bold">
                  {formatKm(startingOdoKm)}
                </td>
                <td className="py-2.5 pr-3 tabular-nums text-slate-400">1.0000</td>
                <td className="py-2.5 pr-3">
                  <span className="px-2 py-0.5 rounded-full text-[10px] bg-emerald-500/20 text-emerald-200">
                    initial_odo
                  </span>
                </td>
                <td className="py-2.5 text-emerald-300 font-semibold">Baseline</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
