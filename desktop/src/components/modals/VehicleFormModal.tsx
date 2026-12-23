import { useEffect, useState } from 'react';
import { Car, Gauge, X } from 'lucide-react';
import type { PowertrainType, Vehicle } from '../../types/carhub';
import { round2 } from '../../utils/formatters';

interface VehicleFormModalProps {
  isOpen: boolean;
  mode: 'add' | 'edit';
  initialVehicle?: Vehicle;
  defaultYear: number;
  onClose: () => void;
  onSubmit: (vehicle: Vehicle) => void;
}

const POWERTRAIN_OPTIONS: Array<{ value: PowertrainType; label: string }> = [
  { value: 'gasoline', label: 'เบนซิน / แก๊สโซฮอล์' },
  { value: 'diesel', label: 'ดีเซล' },
  { value: 'hybrid', label: 'ไฮบริด (HEV / PHEV)' },
  { value: 'ev', label: 'ไฟฟ้า 100% (EV)' },
  { value: 'motorcycle', label: 'มอเตอร์ไซค์' },
];

export function VehicleFormModal({
  isOpen,
  mode,
  initialVehicle,
  defaultYear,
  onClose,
  onSubmit,
}: VehicleFormModalProps) {
  const [name, setName] = useState('');
  const [plateNumber, setPlateNumber] = useState('');
  const [makeModel, setMakeModel] = useState('');
  const [powertrain, setPowertrain] = useState<PowertrainType>('gasoline');
  const [initialOdoKm, setInitialOdoKm] = useState('0');
  const [currentOdoKm, setCurrentOdoKm] = useState('0');
  const [capacity, setCapacity] = useState('45');
  const [ticks, setTicks] = useState('10');
  const [allowHalfTicks, setAllowHalfTicks] = useState(true);

  useEffect(() => {
    if (!isOpen) return;
    if (mode === 'edit' && initialVehicle) {
      const startOdo =
        initialVehicle.initialOdoKm !== undefined && initialVehicle.initialOdoKm > 0
          ? initialVehicle.initialOdoKm
          : initialVehicle.currentOdoKm;
      setName(initialVehicle.name);
      setPlateNumber(initialVehicle.plateNumber);
      setMakeModel(initialVehicle.makeModel);
      setPowertrain(initialVehicle.powertrain);
      setInitialOdoKm(String(round2(startOdo)));
      setCurrentOdoKm(String(round2(initialVehicle.currentOdoKm)));
      setCapacity(
        String(
          initialVehicle.powertrain === 'ev'
            ? initialVehicle.batteryCapacityKwh || 60
            : initialVehicle.tankCapacityLiters || 45
        )
      );
      setTicks(String(initialVehicle.gaugeTotalTicks || 10));
      setAllowHalfTicks(initialVehicle.gaugeAllowHalfTicks !== false);
    } else {
      setName('');
      setPlateNumber('');
      setMakeModel('');
      setPowertrain('gasoline');
      setInitialOdoKm('0');
      setCurrentOdoKm('0');
      setCapacity('45');
      setTicks('10');
      setAllowHalfTicks(true);
    }
  }, [isOpen, mode, initialVehicle]);

  if (!isOpen) return null;

  const isEv = powertrain === 'ev';
  const canSubmit = name.trim().length > 0;

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSubmit) return;
    const parsedInitial = Math.max(0, round2(Number(initialOdoKm) || 0));
    const parsedCurrent =
      mode === 'edit'
        ? Math.max(parsedInitial, round2(Number(currentOdoKm) || parsedInitial))
        : parsedInitial;
    const parsedCapacity = Math.max(1, round2(Number(capacity) || (isEv ? 60 : 45)));
    const parsedTicks = Math.max(4, Math.min(20, Math.round(Number(ticks) || 10)));
    const nowIso = new Date().toISOString();

    const base: Vehicle =
      mode === 'edit' && initialVehicle
        ? { ...initialVehicle }
        : {
            vehicleId: `veh_${Date.now().toString(36)}`,
            name: name.trim(),
            makeModel: makeModel.trim(),
            year: defaultYear,
            plateNumber: plateNumber.trim(),
            powertrain,
            tankCapacityLiters: isEv ? 0 : parsedCapacity,
            ...(isEv ? { batteryCapacityKwh: parsedCapacity } : {}),
            gaugeTotalTicks: parsedTicks,
            gaugeAllowHalfTicks: allowHalfTicks,
            initialOdoKm: parsedInitial,
            currentOdoKm: parsedCurrent,
            calibrationFactor: 1,
            frontPsiTarget: isEv ? 36 : 33,
            rearPsiTarget: isEv ? 36 : 32,
            btDeviceName: '',
            obdDeviceAddress: '',
            obdProtocol: 'mock',
            suggestedWalletId: 'wallet_car_main',
            updatedAt: nowIso,
          };

    onSubmit({
      ...base,
      name: name.trim(),
      plateNumber: plateNumber.trim(),
      makeModel: makeModel.trim(),
      powertrain,
      tankCapacityLiters: isEv ? 0 : parsedCapacity,
      ...(isEv ? { batteryCapacityKwh: parsedCapacity } : { batteryCapacityKwh: undefined }),
      gaugeTotalTicks: parsedTicks,
      gaugeAllowHalfTicks: allowHalfTicks,
      initialOdoKm: parsedInitial,
      currentOdoKm: parsedCurrent,
      updatedAt: nowIso,
    });
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={mode === 'add' ? 'เพิ่มรถยนต์ใหม่' : 'แก้ไขข้อมูลรถยนต์'}
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
      className="fixed inset-0 bg-black/75 backdrop-blur-md z-50 flex items-center justify-center p-4"
    >
      <div className="crystal-card rounded-3xl max-w-lg w-full p-6 space-y-4 max-h-[90vh] overflow-y-auto">
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <span className="w-9 h-9 rounded-xl bg-emerald-500/15 border border-emerald-400/30 flex items-center justify-center text-emerald-300">
              <Car className="w-5 h-5" />
            </span>
            <div>
              <h2 className="text-base font-bold text-slate-900 dark:text-white">
                {mode === 'add' ? 'เพิ่มรถยนต์ใหม่' : `แก้ไขข้อมูลรถ (${initialVehicle?.name || ''})`}
              </h2>
              <p className="text-xs text-slate-400">
                ตั้งค่า ODO เริ่มต้น (Starting ODO) เพื่อไม่ให้กราฟระยะทางกระโดด
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="ปิดหน้าต่าง"
            className="p-2 rounded-xl text-slate-400 hover:text-slate-900 dark:hover:text-white hover:bg-slate-200/70 dark:hover:bg-white/10 cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="space-y-3.5">
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">ชื่อเรียกรถ *</label>
              <input
                type="text"
                required
                value={name}
                onChange={(e) => setName(e.target.value)}
                placeholder="เช่น รถบ้าน, Daily Sedan"
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">ทะเบียนรถ</label>
              <input
                type="text"
                value={plateNumber}
                onChange={(e) => setPlateNumber(e.target.value)}
                placeholder="เช่น กข 1234"
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
              />
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">ยี่ห้อ / รุ่น</label>
              <input
                type="text"
                value={makeModel}
                onChange={(e) => setMakeModel(e.target.value)}
                placeholder="เช่น Civic e:HEV 2024"
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">ระบบขับเคลื่อน</label>
              <select
                value={powertrain}
                onChange={(e) => setPowertrain(e.target.value as PowertrainType)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
              >
                {POWERTRAIN_OPTIONS.map((opt) => (
                  <option key={opt.value} value={opt.value}>
                    {opt.label}
                  </option>
                ))}
              </select>
            </div>
          </div>

          {/* Dedicated Starting ODO row */}
          <div className="crystal-well rounded-2xl p-3.5 border border-emerald-500/30 space-y-2">
            <label className="flex items-center gap-1.5 text-xs font-semibold text-emerald-300">
              <Gauge className="w-4 h-4" />
              <span>เลขไมล์เริ่มต้น (Starting ODO - กม.)</span>
            </label>
            <input
              type="number"
              step="0.1"
              min="0"
              value={initialOdoKm}
              onChange={(e) => {
                setInitialOdoKm(e.target.value);
                if (mode === 'add') setCurrentOdoKm(e.target.value);
              }}
              placeholder="เช่น 240000"
              className="crystal-input rounded-xl px-3 py-2.5 text-xs w-full tabular-nums"
            />
            <p className="text-[11px] text-slate-400">
              จุดตั้งต้นเลขไมล์รถคันนี้ — ไม่นับรวมเป็นระยะทางวิ่งในกราฟและ TCO
            </p>
          </div>

          {mode === 'edit' && (
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">
                เลขไมล์ปัจจุบัน (Current ODO - กม.)
              </label>
              <input
                type="number"
                step="0.1"
                min="0"
                value={currentOdoKm}
                onChange={(e) => setCurrentOdoKm(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
          )}

          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">
                {isEv ? 'ความจุแบต (kWh)' : 'ความจุถังน้ำมัน (ลิตร)'}
              </label>
              <input
                type="number"
                step="0.1"
                value={capacity}
                onChange={(e) => setCapacity(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">จำนวนขีดเกจเต็ม</label>
              <input
                type="number"
                min="4"
                max="20"
                value={ticks}
                onChange={(e) => setTicks(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs w-full tabular-nums"
              />
            </div>
          </div>

          <div className="space-y-2">
            <div className="flex items-center gap-1.5 flex-wrap">
              {[6, 8, 10, 12, 16].map((preset) => (
                <button
                  key={preset}
                  type="button"
                  onClick={() => setTicks(String(preset))}
                  className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold cursor-pointer ${
                    Number(ticks) === preset ? 'bg-emerald-600 text-white' : 'crystal-btn-ghost'
                  }`}
                >
                  {preset} ขีด
                </button>
              ))}
            </div>
            <label className="flex items-center gap-2 text-xs text-slate-600 dark:text-slate-300 cursor-pointer">
              <input
                type="checkbox"
                checked={allowHalfTicks}
                onChange={(e) => setAllowHalfTicks(e.target.checked)}
                className="rounded accent-emerald-400"
              />
              <span>รองรับขีดครึ่ง (0.5 ขีด) — ปิดถ้าหน้าปัดเป็นขีดดิจิทัลเต็มขีด</span>
            </label>
          </div>

          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={onClose}
              className="crystal-btn-ghost rounded-xl px-4 py-2 text-xs cursor-pointer"
            >
              ยกเลิก
            </button>
            <button
              type="submit"
              disabled={!canSubmit}
              className="crystal-btn-primary rounded-xl px-4 py-2 text-xs font-semibold cursor-pointer disabled:opacity-50"
            >
              {mode === 'add' ? 'เพิ่มรถ & ตั้ง ODO เริ่มต้น' : 'บันทึกการแก้ไข'}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
