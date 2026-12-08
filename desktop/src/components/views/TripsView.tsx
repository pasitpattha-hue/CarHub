import { useState } from 'react';
import { CheckCircle2, Compass, Plus, Scale } from 'lucide-react';
import { checkOdoSanity, reconcileTripsWithOdo } from '../../engines/odoReconciliation';
import type { TripLog, Vehicle } from '../../types/carhub';
import { formatKm, formatNumber } from '../../utils/formatters';

interface TripsViewProps {
  vehicle: Vehicle;
  trips: TripLog[];
  onReconcileTrips: (newConfirmedOdo: number, reconciledTrips: TripLog[]) => void;
  onAddManualTrip: (trip: TripLog) => void;
  onToast: (msg: string, type?: 'success' | 'error' | 'info') => void;
}

export function TripsView({
  vehicle,
  trips,
  onReconcileTrips,
  onAddManualTrip,
  onToast,
}: TripsViewProps) {
  const vTrips = trips.filter((t) => t.vehicleId === vehicle.vehicleId);
  const pendingTrips = vTrips.filter((t) => !t.isReconciled);
  const pendingRawGps = pendingTrips.reduce((s, t) => s + t.rawGpsKm, 0);

  const [checkpointOdo, setCheckpointOdo] = useState<string>(
    String(Math.round(vehicle.currentOdoKm + pendingRawGps))
  );
  const [originInput, setOriginInput] = useState('Home Demo');
  const [destInput, setDestInput] = useState('Destination Demo');
  const [rawGpsInput, setRawGpsInput] = useState('15.5');

  const handleReconcile = () => {
    const newOdo = Number(checkpointOdo);
    if (!Number.isFinite(newOdo) || newOdo <= vehicle.currentOdoKm) {
      onToast('กรุณาระบุเลขไมล์ ODO ใหม่ที่มากกว่าเลขไมล์เดิม', 'error');
      return;
    }

    const sanity = checkOdoSanity({
      lastOdoKm: vehicle.currentOdoKm,
      newOdoKm: newOdo,
    });
    const blockingError = sanity.find((s) => s.severity === 'error');
    if (blockingError) {
      onToast(blockingError.messageTh, 'error');
      return;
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

    onReconcileTrips(newOdo, mergedTrips);
    if (res.alerts.length > 0) {
      onToast(res.alerts.map((a) => a.messageTh).join(' | '), 'info');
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
            <h2 className="text-sm font-semibold text-white">
              100% Proportional ODO Reconciliation (dᵢ = gᵢ × ΔODO / ΣGPS)
            </h2>
          </div>
          <p className="text-xs text-slate-400">
            เลขไมล์ยืนยันล่าสุด: <strong className="text-white">{formatKm(vehicle.currentOdoKm)}</strong> • ทริปรอปรับเทียบ{' '}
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
            <h2 className="text-sm font-semibold text-white">บันทึกทริป GPS เพิ่มเติม</h2>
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

      {/* Trip Table */}
      <div className="crystal-card rounded-2xl p-5 space-y-3">
        <h2 className="text-sm font-semibold text-white">
          ตารางทริป: Raw GPS vs Adjusted ODO &amp; scaleFactor ({vTrips.length} ทริป)
        </h2>
        <div className="overflow-x-auto">
          <table className="w-full text-xs crystal-table">
            <thead>
              <tr className="text-left text-slate-400 border-b border-white/10">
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
                  <td className="py-2.5 pr-3 tabular-nums text-slate-300">
                    {t.date} <span className="text-slate-500">{t.startTime}–{t.endTime}</span>
                  </td>
                  <td className="py-2.5 pr-3 text-slate-100">
                    {t.originLabel} → {t.destinationLabel}
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-slate-300">
                    {formatNumber(t.rawGpsKm, 2)} km
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-sky-300 font-semibold">
                    {formatNumber(t.adjustedOdoKm, 2)} km
                  </td>
                  <td className="py-2.5 pr-3 tabular-nums text-slate-200">{t.scaleFactor.toFixed(4)}</td>
                  <td className="py-2.5 pr-3">
                    <span className="px-2 py-0.5 rounded-full text-[10px] bg-white/10 text-slate-300">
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
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
