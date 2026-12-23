import { useState } from 'react';
import {
  Activity,
  AlertOctagon,
  BatteryCharging,
  Cpu,
  Search,
  Sparkles,
  Thermometer,
  Trash2,
} from 'lucide-react';
import {
  evaluateObdAlerts,
  lookupDtc,
  MockObdData,
  type MockObdScenario,
  parsePidBitmask,
} from '../../engines/obdParser';
import { analyzeVehicleTopicWithGemini } from '../../services/carhubGeminiService';
import type { DtcLog, ObdTelemetry, Vehicle } from '../../types/carhub';
import { formatNumber } from '../../utils/formatters';

interface ObdViewProps {
  vehicle: Vehicle;
  telemetryList: ObdTelemetry[];
  dtcLogs: DtcLog[];
  onAppendObdTelemetry: (sample: ObdTelemetry) => void;
  onAddDtcLog: (dtc: DtcLog) => void;
  onClearDtcLog: (dtcId: string) => void;
  onToast: (msg: string, type?: 'success' | 'error' | 'info') => void;
}

export function ObdView({
  vehicle,
  telemetryList,
  dtcLogs,
  onAppendObdTelemetry,
  onAddDtcLog,
  onClearDtcLog,
  onToast,
}: ObdViewProps) {
  const vTelemetry = telemetryList.filter((t) => t.vehicleId === vehicle.vehicleId);
  const latest = vTelemetry[vTelemetry.length - 1] || MockObdData.generateTelemetry(vehicle.vehicleId, 'normal', vehicle.currentOdoKm);
  const vDtcs = dtcLogs.filter((d) => d.vehicleId === vehicle.vehicleId);
  const alerts = evaluateObdAlerts(latest, vDtcs);

  const [bitmaskHex, setBitmaskHex] = useState('41 00 BE 3E B8 11');
  const [dtcLookupInput, setDtcLookupInput] = useState('P0420');
  const [aiAnalysis, setAiAnalysis] = useState<string>('');
  const [isAiLoading, setIsAiLoading] = useState<boolean>(false);

  const handleAnalyzeWithGemini = async () => {
    setIsAiLoading(true);
    try {
      const answer = await analyzeVehicleTopicWithGemini({
        vehicleLabel: `${vehicle.name} (${vehicle.makeModel})`,
        odoKm: vehicle.currentOdoKm,
        topic: `${dtcLookupResult.code}: ${dtcLookupResult.descriptionTh} (${dtcLookupResult.descriptionEn})`,
      });
      setAiAnalysis(answer);
      onToast(`วิเคราะห์รหัส ${dtcLookupResult.code} ด้วย Gemini AI สำเร็จ`, 'success');
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      onToast(msg, 'error');
    } finally {
      setIsAiLoading(false);
    }
  };

  const decodedPids = parsePidBitmask(bitmaskHex, '0100');
  const dtcLookupResult = lookupDtc(dtcLookupInput);

  const runMockScenario = (scenario: MockObdScenario) => {
    const sample = MockObdData.generateTelemetry(vehicle.vehicleId, scenario, vehicle.currentOdoKm);
    onAppendObdTelemetry(sample);
    if (scenario === 'low_battery') {
      onToast('จำลอง OBD: แรงดันแบตเตอรี่ต่ำ 11.75V (<12.1V)', 'error');
    } else if (scenario === 'overheat') {
      onToast('จำลอง OBD: น้ำหล่อเย็นร้อนจัด 114°C!', 'error');
    } else if (scenario === 'alternator_fault') {
      onToast('จำลอง OBD: ไดชาร์จจ่ายไฟต่ำ 12.45V ขณะเครื่องติด', 'error');
    } else {
      onToast('จำลอง OBD: อ่านค่าปกติครบทุก PID', 'success');
    }
  };

  const handleInjectDtc = () => {
    const def = lookupDtc(dtcLookupInput);
    const newDtc: DtcLog = {
      dtcId: `dtc-${Date.now()}`,
      vehicleId: vehicle.vehicleId,
      code: def.code,
      status: 'active',
      detectedAt: new Date().toISOString(),
      descriptionEn: def.descriptionEn,
      descriptionTh: def.descriptionTh,
      severity: def.severity,
    };
    onAddDtcLog(newDtc);
    onToast(`เพิ่มรหัส DTC ${def.code} เข้าสู่รายการ Active`, 'info');
  };

  return (
    <div className="space-y-5">
      {/* Live OBD Alerts */}
      {alerts.length > 0 && (
        <div className="crystal-card crystal-card-coral rounded-2xl p-4 space-y-2">
          <div className="flex items-center gap-2 text-sm font-semibold text-rose-200">
            <AlertOctagon className="w-4 h-4 text-rose-400" />
            <span>การแจ้งเตือน OBD-II ({alerts.length} รายการ)</span>
          </div>
          <div className="space-y-1.5">
            {alerts.map((a) => (
              <div key={a.id} className="crystal-well rounded-xl px-3 py-2 text-xs">
                <div className="font-semibold text-rose-200">{a.titleTh}</div>
                <div className="text-slate-600 dark:text-slate-300">{a.detail}</div>
              </div>
            ))}
          </div>
        </div>
      )}

      {/* Telemetry Cards & Simulator */}
      <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
        <div className="crystal-card rounded-2xl p-4">
          <div className="text-xs text-slate-400 flex items-center justify-between">
            <span>แบตเตอรี่ / ชาร์จไฟ</span>
            <BatteryCharging className="w-4 h-4 text-emerald-300" />
          </div>
          <div className="text-xl font-bold text-slate-900 dark:text-white tabular-nums mt-1">
            {latest.batteryVoltageV.toFixed(2)} V
          </div>
          <div className="text-[11px] text-slate-400 mt-0.5">
            {latest.rpm >= 450 ? 'Engine Running (13.4–14.8V)' : 'Ignition Off (>=12.1V)'}
          </div>
        </div>

        <div className="crystal-card rounded-2xl p-4">
          <div className="text-xs text-slate-400 flex items-center justify-between">
            <span>น้ำหล่อเย็น (PID 0105)</span>
            <Thermometer className="w-4 h-4 text-amber-300" />
          </div>
          <div className="text-xl font-bold text-slate-900 dark:text-white tabular-nums mt-1">{latest.coolantTempC} °C</div>
          <div className="text-[11px] text-slate-400 mt-0.5">เตือน ≥105°C / วิกฤต ≥112°C</div>
        </div>

        <div className="crystal-card rounded-2xl p-4">
          <div className="text-xs text-slate-400 flex items-center justify-between">
            <span>รอบเครื่อง / ความเร็ว</span>
            <Activity className="w-4 h-4 text-sky-300" />
          </div>
          <div className="text-xl font-bold text-slate-900 dark:text-white tabular-nums mt-1">
            {latest.rpm} RPM
          </div>
          <div className="text-[11px] text-slate-400 mt-0.5">
            {latest.speedKmh} km/h • Load {formatNumber(latest.engineLoadPct, 1)}%
          </div>
        </div>

        <div className="crystal-card rounded-2xl p-4">
          <div className="text-xs text-slate-400 flex items-center justify-between">
            <span>Fuel Level / Trim</span>
            <Cpu className="w-4 h-4 text-violet-300" />
          </div>
          <div className="text-xl font-bold text-slate-900 dark:text-white tabular-nums mt-1">
            {formatNumber(latest.fuelLevelPct, 1)}%
          </div>
          <div className="text-[11px] text-slate-400 mt-0.5 tabular-nums">
            STFT {latest.shortFuelTrimPct}% • MAF {latest.mafGramsPerSec} g/s
          </div>
        </div>
      </div>

      {/* Simulator + Bitmask Decoder + DTC Dictionary */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        <div className="crystal-card rounded-2xl p-5 space-y-4">
          <div>
            <h2 className="text-sm font-semibold text-slate-900 dark:text-white">Mock OBD-II Telemetry Simulator &amp; PID Bitmask</h2>
            <p className="text-xs text-slate-400">
              ทดสอบแจ้งเตือน Battery &lt;12.1V, Alternator, Coolant Overheat และสแกน PID 0100–01A0
            </p>
          </div>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              onClick={() => runMockScenario('normal')}
              className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs cursor-pointer"
            >
              Normal Cruise
            </button>
            <button
              type="button"
              onClick={() => runMockScenario('low_battery')}
              className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs text-amber-200 cursor-pointer"
            >
              Low Battery (&lt;12.1V)
            </button>
            <button
              type="button"
              onClick={() => runMockScenario('alternator_fault')}
              className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs text-rose-200 cursor-pointer"
            >
              Alternator Fault
            </button>
            <button
              type="button"
              onClick={() => runMockScenario('overheat')}
              className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs text-rose-300 cursor-pointer"
            >
              Coolant Overheat (114°C)
            </button>
          </div>

          <div className="space-y-2 pt-2 border-t border-slate-200 dark:border-white/10">
            <label className="block text-[11px] text-slate-400">
              ถอดรหัส PID Bitmask (Mode 0100 Hex Frame)
            </label>
            <input
              type="text"
              value={bitmaskHex}
              onChange={(e) => setBitmaskHex(e.target.value)}
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full font-mono"
            />
            <div className="flex flex-wrap gap-1.5">
              {decodedPids.map((pid) => (
                <span
                  key={pid}
                  className="px-2 py-0.5 rounded-md text-[10px] font-mono bg-sky-400/15 text-sky-300 border border-sky-400/30"
                >
                  {pid}
                </span>
              ))}
            </div>
          </div>
        </div>

        <div className="crystal-card rounded-2xl p-5 space-y-4">
          <div className="flex items-center gap-2">
            <Search className="w-4 h-4 text-sky-300" />
            <h2 className="text-sm font-semibold text-slate-900 dark:text-white">พจนานุกรมรหัสไฟเครื่องยนต์ DTC (TH / EN)</h2>
          </div>

          <div className="flex items-center gap-2">
            <input
              type="text"
              value={dtcLookupInput}
              onChange={(e) => setDtcLookupInput(e.target.value.toUpperCase())}
              placeholder="เช่น P0300, P0420, P0562, U0100"
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full font-mono uppercase"
            />
            <button
              type="button"
              onClick={handleInjectDtc}
              className="crystal-btn-primary rounded-xl px-3.5 py-2 text-xs font-semibold shrink-0 cursor-pointer"
            >
              จำลองโค้ดนี้
            </button>
          </div>

          <div className="crystal-well rounded-xl p-3 space-y-2 text-xs">
            <div className="flex items-center justify-between">
              <span className="font-mono font-bold text-sky-300">{dtcLookupResult.code}</span>
              <span className="px-2 py-0.5 rounded-full text-[10px] bg-slate-200/70 dark:bg-white/10 text-slate-700 dark:text-slate-200">
                {dtcLookupResult.severity}
              </span>
            </div>
            <div className="text-slate-900 dark:text-white font-medium">{dtcLookupResult.descriptionTh}</div>
            <div className="text-slate-400">{dtcLookupResult.descriptionEn}</div>
            <div className="pt-1">
              <button
                type="button"
                disabled={isAiLoading}
                onClick={() => void handleAnalyzeWithGemini()}
                className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-medium inline-flex items-center gap-1.5 cursor-pointer"
              >
                <Sparkles className="w-3.5 h-3.5 text-emerald-500" />
                <span>{isAiLoading ? 'กำลังวิเคราะห์ด้วย Gemini AI...' : 'วิเคราะห์สาเหตุ & งบซ่อมด้วย Gemini AI'}</span>
              </button>
            </div>
            {aiAnalysis && (
              <div className="mt-2 pt-2 border-t border-slate-200 dark:border-slate-800 whitespace-pre-wrap text-slate-700 dark:text-slate-200 leading-relaxed">
                {aiAnalysis}
              </div>
            )}
          </div>
        </div>
      </div>

      {/* DTC Logs */}
      <div className="crystal-card rounded-2xl p-5 space-y-3">
        <h2 className="text-sm font-semibold text-slate-900 dark:text-white">บันทึก DTC Logs ({vDtcs.length} รายการ)</h2>
        <div className="overflow-x-auto">
          <table className="w-full text-xs crystal-table">
            <thead>
              <tr className="text-left text-slate-400 border-b border-slate-200 dark:border-white/10">
                <th className="py-2 pr-3">Code</th>
                <th className="py-2 pr-3">คำอธิบาย (TH / EN)</th>
                <th className="py-2 pr-3">ระดับ</th>
                <th className="py-2 pr-3">สถานะ</th>
                <th className="py-2">จัดการ</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-white/[0.06]">
              {vDtcs.map((d) => (
                <tr key={d.dtcId} className="hover:bg-white/[0.02]">
                  <td className="py-2.5 pr-3 font-mono font-bold text-sky-300">{d.code}</td>
                  <td className="py-2.5 pr-3">
                    <div className="text-slate-100">{d.descriptionTh}</div>
                    <div className="text-[11px] text-slate-400">{d.descriptionEn}</div>
                  </td>
                  <td className="py-2.5 pr-3">{d.severity}</td>
                  <td className="py-2.5 pr-3">
                    <span
                      className={`px-2 py-0.5 rounded-full text-[10px] ${
                        d.status === 'active'
                          ? 'bg-rose-500/20 text-rose-200 border border-rose-400/30'
                          : 'bg-emerald-500/15 text-emerald-300'
                      }`}
                    >
                      {d.status}
                    </span>
                  </td>
                  <td className="py-2.5">
                    {d.status === 'active' && (
                      <button
                        type="button"
                        onClick={() => onClearDtcLog(d.dtcId)}
                        className="crystal-btn-ghost rounded-lg px-2.5 py-1 text-[11px] flex items-center gap-1 cursor-pointer"
                      >
                        <Trash2 className="w-3 h-3 text-emerald-300" /> Clear DTC
                      </button>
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
