import { useEffect, useState } from 'react';
import { AlertTriangle, Fuel, Loader2, X } from 'lucide-react';
import { snapTickStep } from '../../engines/fuelConsumption';
import { checkOdoSanity } from '../../engines/odoReconciliation';
import type { FuelLog, Vehicle } from '../../types/carhub';
import { round2, roundMoney } from '../../utils/formatters';
import { FuelTickGaugeBar } from '../FuelTickGaugeBar';

interface AddFuelModalProps {
  isOpen: boolean;
  vehicle: Vehicle;
  lastOdoKm: number;
  onClose: () => void;
  onSubmit: (log: FuelLog) => void | Promise<void>;
}

export function AddFuelModal({
  isOpen,
  vehicle,
  lastOdoKm,
  onClose,
  onSubmit,
}: AddFuelModalProps) {
  const isEv = vehicle.powertrain === 'ev';
  const allowHalf = vehicle.gaugeAllowHalfTicks !== false;
  const totalTicks = vehicle.gaugeTotalTicks || 8;
  const [date, setDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [odoKm, setOdoKm] = useState(() => String(Math.round(lastOdoKm + 420)));
  const [amountPaid, setAmountPaid] = useState(isEv ? '300' : '500');
  const [pricePerUnit, setPricePerUnit] = useState(isEv ? '7.50' : '36.50');
  const [isFullTank, setIsFullTank] = useState(true);
  const [ticksBefore, setTicksBefore] = useState(2);
  const [ticksAfter, setTicksAfter] = useState(totalTicks);
  const [station, setStation] = useState('');
  const [fuelGrade, setFuelGrade] = useState(isEv ? 'DC Fast 120kW' : 'Gasohol 95');
  const [missedPrevious, setMissedPrevious] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);

  useEffect(() => {
    if (isOpen) {
      setOdoKm(String(Math.round(lastOdoKm + 420)));
      setIsSubmitting(false);
    }
  }, [isOpen, lastOdoKm]);

  useEffect(() => {
    setTicksBefore((prev) => snapTickStep(prev, totalTicks, allowHalf));
    setTicksAfter((prev) => (isFullTank ? totalTicks : snapTickStep(prev, totalTicks, allowHalf)));
  }, [totalTicks, allowHalf, isFullTank]);

  if (!isOpen) return null;

  const parsedOdo = Number(odoKm) || 0;
  const parsedAmount = Number(amountPaid) || 0;
  const parsedPrice = Number(pricePerUnit) || 0;
  const totalCost = roundMoney(parsedAmount);
  const computedQty = parsedPrice > 0 && parsedAmount > 0 ? round2(parsedAmount / parsedPrice) : 0;
  const canSubmit = computedQty > 0 && totalCost > 0 && !isSubmitting;

  const sanityAlerts = !missedPrevious
    ? checkOdoSanity({
        lastOdoKm,
        newOdoKm: parsedOdo,
        litersOrKwh: computedQty,
        powertrain: vehicle.powertrain,
      })
    : [];

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSubmit) return;
    setIsSubmitting(true);
    try {
      const log: FuelLog = {
        fuelLogId: `fuel-${Date.now()}`,
        vehicleId: vehicle.vehicleId,
        date,
        odoKm: round2(parsedOdo),
        liters: isEv ? 0 : computedQty,
        energyKwh: isEv ? computedQty : undefined,
        pricePerUnit: roundMoney(parsedPrice),
        totalCost,
        isFullTank,
        ticksBefore,
        ticksAfter: isFullTank ? vehicle.gaugeTotalTicks : ticksAfter,
        station: station.trim() || 'Station',
        fuelGrade: fuelGrade.trim() || (isEv ? 'DC' : 'Gasohol 95'),
        missedPrevious,
      };
      await Promise.resolve(onSubmit(log));
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
      className="fixed inset-0 bg-black/75 backdrop-blur-md z-50 flex items-center justify-center p-4"
    >
      <div className="crystal-card rounded-3xl max-w-lg w-full p-6 space-y-4 max-h-[90vh] overflow-y-auto">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2.5">
            <span className="w-9 h-9 rounded-xl bg-sky-400/15 border border-sky-400/30 flex items-center justify-center text-sky-300">
              <Fuel className="w-5 h-5" />
            </span>
            <div>
              <h2 className="text-base font-bold text-slate-900 dark:text-white">
                {isEv ? 'บันทึกการชาร์จไฟ EV' : 'บันทึกเติมน้ำมัน'} ({vehicle.name})
              </h2>
              <p className="text-xs text-slate-400">
                รองรับเกจวัด {totalTicks} ขีด ({allowHalf ? '0.5 ขีด' : 'เต็มขีด'}) + ODO Sanity Guard
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="p-1.5 rounded-lg text-slate-400 hover:text-slate-900 dark:hover:text-white hover:bg-slate-200/70 dark:hover:bg-white/10 cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="space-y-3.5">
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">วันที่</label>
              <input
                type="date"
                value={date}
                onChange={(e) => setDate(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">
                เลขไมล์ ODO (เดิม {lastOdoKm.toLocaleString()} km)
              </label>
              <input
                type="number"
                step="0.1"
                value={odoKm}
                onChange={(e) => setOdoKm(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
          </div>

          <div className="grid grid-cols-3 gap-2.5">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">จำนวนเงินที่เติม (฿)</label>
              <input
                type="number"
                step="0.01"
                inputMode="decimal"
                value={amountPaid}
                onChange={(e) => setAmountPaid(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">
                {isEv ? 'ราคา (฿/kWh)' : 'ราคาน้ำมัน (฿/ลิตร)'}
              </label>
              <input
                type="number"
                step="0.01"
                inputMode="decimal"
                value={pricePerUnit}
                onChange={(e) => setPricePerUnit(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">
                {isEv ? 'ปริมาณ (kWh)' : 'ปริมาณที่คำนวณได้ (ลิตร)'}
              </label>
              <div className="crystal-well rounded-xl px-3 py-2 text-xs font-semibold text-emerald-300 tabular-nums">
                {computedQty.toFixed(2)} {isEv ? 'kWh' : 'L'}
              </div>
            </div>
          </div>

          <div className="flex items-center gap-1.5 flex-wrap">
            {[300, 500, 800, 1000].map((preset) => (
              <button
                key={preset}
                type="button"
                onClick={() => setAmountPaid(String(preset))}
                className={`px-2.5 py-1 rounded-lg text-[11px] border cursor-pointer ${
                  amountPaid === String(preset)
                    ? 'bg-sky-500/25 border-sky-400 text-sky-200'
                    : 'bg-slate-100/80 dark:bg-white/5 border-slate-200 dark:border-white/10 text-slate-600 dark:text-slate-300 hover:bg-slate-200/70 dark:hover:bg-white/10'
                }`}
              >
                {preset.toLocaleString()}฿
              </button>
            ))}
          </div>

          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">สถานี</label>
              <input
                type="text"
                value={station}
                placeholder="เช่น ปตท., บางจาก"
                onChange={(e) => setStation(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">ชนิดเชื้อเพลิง</label>
              <input
                type="text"
                value={fuelGrade}
                onChange={(e) => setFuelGrade(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
              />
            </div>
          </div>

          <div className="crystal-well rounded-2xl p-3.5 space-y-3">
            <div className="flex items-center justify-between flex-wrap gap-2">
              <label className="flex items-center gap-2 text-xs text-slate-700 dark:text-slate-200 cursor-pointer">
                <input
                  type="checkbox"
                  checked={isFullTank}
                  onChange={(e) => {
                    const full = e.target.checked;
                    setIsFullTank(full);
                    if (full) setTicksAfter(vehicle.gaugeTotalTicks);
                  }}
                  className="rounded accent-sky-400"
                />
                <span>เติมเต็มถัง (Full Tank)</span>
              </label>

              <label className="flex items-center gap-2 text-xs text-slate-600 dark:text-slate-300 cursor-pointer">
                <input
                  type="checkbox"
                  checked={missedPrevious}
                  onChange={(e) => setMissedPrevious(e.target.checked)}
                  className="rounded accent-amber-400"
                />
                <span>ข้ามบิลก่อนหน้า (Missed)</span>
              </label>
            </div>

            <FuelTickGaugeBar
              label="เกจก่อนเติม (Ticks Before)"
              ticks={ticksBefore}
              totalTicks={totalTicks}
              capacityLiters={isEv ? vehicle.batteryCapacityKwh || 60 : vehicle.tankCapacityLiters}
              unitLabel={isEv ? 'kWh' : 'L'}
              allowHalfTicks={allowHalf}
              interactive
              onChange={setTicksBefore}
            />

            {!isFullTank && (
              <FuelTickGaugeBar
                label="เกจหลังเติม (Ticks After)"
                ticks={ticksAfter}
                totalTicks={totalTicks}
                capacityLiters={isEv ? vehicle.batteryCapacityKwh || 60 : vehicle.tankCapacityLiters}
                unitLabel={isEv ? 'kWh' : 'L'}
                allowHalfTicks={allowHalf}
                interactive
                onChange={setTicksAfter}
              />
            )}
          </div>

          {sanityAlerts.length > 0 && (
            <div className="crystal-card crystal-card-coral rounded-xl p-3 space-y-1 text-xs text-rose-100">
              {sanityAlerts.map((a) => (
                <div key={a.code} className="flex items-start gap-2">
                  <AlertTriangle className="w-4 h-4 text-amber-300 shrink-0 mt-0.5" />
                  <span>{a.messageTh}</span>
                </div>
              ))}
            </div>
          )}

          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              disabled={isSubmitting}
              onClick={onClose}
              className="crystal-btn-ghost rounded-xl px-4 py-2.5 min-h-11 text-xs cursor-pointer disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
            >
              ยกเลิก
            </button>
            <button
              type="submit"
              disabled={!canSubmit}
              aria-disabled={!canSubmit}
              className="crystal-btn-primary rounded-xl px-4 py-2.5 min-h-11 text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
            >
              {isSubmitting && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
              <span>{isSubmitting ? 'กำลังบันทึก...' : 'บันทึกข้อมูล'}</span>
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
