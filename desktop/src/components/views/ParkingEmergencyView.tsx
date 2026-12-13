import { useRef, useState } from 'react';
import {
  Camera,
  ExternalLink,
  MapPin,
  Phone,
  Plus,
  ShieldCheck,
  Sparkles,
  Timer,
  Trash2,
  UserCheck,
} from 'lucide-react';
import {
  analyzeInsurancePolicyWithGemini,
  askInsuranceIncidentAdvisorWithGemini,
  fileToBase64Media,
  type ScannedInsurancePolicy,
} from '../../services/carhubGeminiService';
import type {
  EmergencyDoc,
  Geofence,
  MaintenanceLog,
  MaintenanceSchedule,
  ParkingLog,
  Vehicle,
} from '../../types/carhub';
import { formatThb, roundMoney } from '../../utils/formatters';

interface ParkingEmergencyViewProps {
  vehicle: Vehicle;
  parkingLogs: ParkingLog[];
  emergencyDocs: EmergencyDoc[];
  geofences: Geofence[];
  onAddEmergencyDoc: (doc: EmergencyDoc) => void;
  onDeleteEmergencyDoc: (docId: string) => void;
  onAddTaxInsuranceReminder: (schedule: MaintenanceSchedule, log?: MaintenanceLog) => void;
  onToast: (msg: string, type?: 'success' | 'error' | 'info') => void;
}

const DOC_BADGE: Record<EmergencyDoc['docType'], string> = {
  insurance: 'ประกันภัย',
  prb: 'พ.ร.บ.',
  roadside: 'ฉุกเฉิน 24 ชม.',
  drivers_license: 'ใบขับขี่',
  registration: 'เล่มทะเบียน',
};

const INCIDENT_PROMPTS = [
  'รถชนมีคู่กรณี ต้องทำยังไงและกรมธรรม์คุ้มครองอะไรบ้าง',
  'ชนเสา/กำแพง ไม่มีคู่กรณี เสียค่า Excess เท่าไร',
  'กระจกแตก / หินดีด เคลมได้ไหม',
  'รถเสียกลางทาง มีบริการรถยกลากในกรมธรรม์ไหม',
];

export function ParkingEmergencyView({
  vehicle,
  parkingLogs,
  emergencyDocs,
  geofences,
  onAddEmergencyDoc,
  onDeleteEmergencyDoc,
  onAddTaxInsuranceReminder,
  onToast,
}: ParkingEmergencyViewProps) {
  const vParking = parkingLogs.filter((p) => p.vehicleId === vehicle.vehicleId);
  const vDocs = emergencyDocs.filter(
    (d) => !d.vehicleId || d.vehicleId === vehicle.vehicleId
  );

  // Manual Add Doc Form
  const [showAddDoc, setShowAddDoc] = useState(false);
  const [docType, setDocType] = useState<EmergencyDoc['docType']>('insurance');
  const [docTitle, setDocTitle] = useState('');
  const [docNumber, setDocNumber] = useState('');
  const [providerName, setProviderName] = useState('');
  const [hotlinePhone, setHotlinePhone] = useState('');
  const [expiryDate, setExpiryDate] = useState('');
  const [docNotes, setDocNotes] = useState('');

  // Gemini AI Policy Scanner
  const policyFileRef = useRef<HTMLInputElement | null>(null);
  const [isScanningPolicy, setIsScanningPolicy] = useState(false);
  const [scannedPolicy, setScannedPolicy] = useState<ScannedInsurancePolicy | null>(null);
  const [createRenewalReminder, setCreateRenewalReminder] = useState(true);
  const [logPremiumExpense, setLogPremiumExpense] = useState(false);

  // Incident / Claim AI Advisor
  const [incidentText, setIncidentText] = useState('');
  const [isAskingAi, setIsAskingAi] = useState(false);
  const [aiAdvice, setAiAdvice] = useState<string | null>(null);

  const handleManualDocSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!docTitle.trim()) {
      onToast('กรุณาระบุชื่อเอกสาร', 'error');
      return;
    }
    onAddEmergencyDoc({
      docId: `doc_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
      vehicleId: docType === 'drivers_license' ? undefined : vehicle.vehicleId,
      docType,
      title: docTitle.trim(),
      policyOrLicenseNo: docNumber.trim(),
      providerName: providerName.trim(),
      hotlinePhone: hotlinePhone.trim(),
      expiryDate: expiryDate.trim(),
      notes: docNotes.trim() || undefined,
    });
    setShowAddDoc(false);
    setDocTitle('');
    setDocNumber('');
    setProviderName('');
    setHotlinePhone('');
    setExpiryDate('');
    setDocNotes('');
    onToast('เพิ่มเอกสารฉุกเฉินลงกระเป๋าออฟไลน์แล้ว', 'success');
  };

  const handlePolicyFilePick = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    setIsScanningPolicy(true);
    try {
      const media = await fileToBase64Media(file);
      const parsed = await analyzeInsurancePolicyWithGemini({
        ...media,
        vehicleLabel: `${vehicle.name} (${vehicle.plateNumber})`,
      });
      setScannedPolicy(parsed);
      setCreateRenewalReminder(true);
      setLogPremiumExpense(parsed.premiumAmount > 0);
    } catch (err) {
      onToast(err instanceof Error ? err.message : 'สแกนกรมธรรม์ AI ล้มเหลว', 'error');
    } finally {
      setIsScanningPolicy(false);
    }
  };

  const handleSaveScannedPolicy = () => {
    if (!scannedPolicy) return;
    const today = new Date().toISOString().slice(0, 10);
    onAddEmergencyDoc({
      docId: `doc_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
      vehicleId: vehicle.vehicleId,
      docType: scannedPolicy.docType,
      title: scannedPolicy.title.trim() || 'กรมธรรม์ประกันภัย',
      policyOrLicenseNo: scannedPolicy.policyNumber.trim(),
      providerName: scannedPolicy.providerName.trim(),
      hotlinePhone: scannedPolicy.hotlinePhone.trim(),
      expiryDate: scannedPolicy.expiryDate.trim(),
      notes: scannedPolicy.coverageSummary.trim() || undefined,
    });

    if (createRenewalReminder || logPremiumExpense) {
      const schedId = `sched_ins_${Date.now()}`;
      const sched: MaintenanceSchedule = {
        scheduleId: schedId,
        vehicleId: vehicle.vehicleId,
        title: scannedPolicy.title.trim() || 'ต่อประกันภัย / พ.ร.บ.',
        category: 'tax_insurance',
        intervalKm: 0,
        intervalDays: 365,
        lastDoneOdo: vehicle.currentOdoKm,
        lastDoneDate: scannedPolicy.startDate || today,
        baselineCost: roundMoney(scannedPolicy.premiumAmount),
        isExactFixedCost: true,
        active: createRenewalReminder,
        notes: `หมดอายุ ${scannedPolicy.expiryDate}`,
      };
      const logId = `maint_ins_${Date.now()}`;
      const prem = roundMoney(scannedPolicy.premiumAmount);
      const log: MaintenanceLog | undefined = logPremiumExpense && prem > 0
        ? {
            maintenanceId: logId,
            vehicleId: vehicle.vehicleId,
            scheduleId: createRenewalReminder ? schedId : undefined,
            date: scannedPolicy.startDate || today,
            odoKm: vehicle.currentOdoKm,
            title: scannedPolicy.title.trim() || 'เบี้ยประกันภัย / พ.ร.บ.',
            category: 'tax_insurance',
            partsCost: prem,
            laborCost: 0,
            totalCost: prem,
            linkedPartsTxRefId: `car_hub:maint:${logId}:parts`,
            partsPreBought: false,
            workshop: scannedPolicy.providerName || 'Insurance',
            taxDeductible: false,
            notes: scannedPolicy.policyNumber || undefined,
          }
        : undefined;
      onAddTaxInsuranceReminder(sched, log);
    }

    setScannedPolicy(null);
    onToast('บันทึกกรมธรรม์และเงื่อนไขความคุ้มครองลงกระเป๋าฉุกเฉินแล้ว', 'success');
  };

  const handleAskIncidentAi = async (customQuestion?: string) => {
    const q = (customQuestion ?? incidentText).trim();
    if (!q) {
      onToast('กรุณาระบุเหตุการณ์หรือคำถามที่ต้องการปรึกษา AI', 'error');
      return;
    }
    if (customQuestion) setIncidentText(customQuestion);
    setIsAskingAi(true);
    try {
      const reply = await askInsuranceIncidentAdvisorWithGemini({
        vehicleLabel: `${vehicle.name} (${vehicle.plateNumber})`,
        odoKm: vehicle.currentOdoKm,
        policies: vDocs,
        incidentDescription: q,
      });
      setAiAdvice(reply);
    } catch (err) {
      onToast(err instanceof Error ? err.message : 'ปรึกษา AI ล้มเหลว', 'error');
    } finally {
      setIsAskingAi(false);
    }
  };

  return (
    <div className="space-y-5">
      <input
        ref={policyFileRef}
        type="file"
        accept="image/*,application/pdf"
        className="hidden"
        onChange={handlePolicyFilePick}
      />

      {/* 2-Second Offline Emergency Docs Wallet */}
      <div className="space-y-3">
        <div className="flex items-center justify-between flex-wrap gap-2">
          <div className="flex items-center gap-2">
            <ShieldCheck className="w-4 h-4 text-emerald-300" />
            <h2 className="text-sm font-semibold text-white">
              กระเป๋าเอกสารฉุกเฉิน &amp; เงื่อนไขกรมธรรม์ AI (Offline-first)
            </h2>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={isScanningPolicy}
              onClick={() => policyFileRef.current?.click()}
              className="crystal-btn-primary rounded-xl px-3 py-1.5 text-xs font-semibold flex items-center gap-1.5 cursor-pointer"
            >
              <Camera className="w-3.5 h-3.5" />
              <span>{isScanningPolicy ? 'AI กำลังอ่านกรมธรรม์...' : 'สแกนกรมธรรม์ AI (รูป/PDF)'}</span>
            </button>
            <button
              type="button"
              onClick={() => setShowAddDoc((v) => !v)}
              className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-medium flex items-center gap-1 cursor-pointer"
            >
              <Plus className="w-3.5 h-3.5 text-emerald-300" />
              <span>เพิ่มเอกสารเอง</span>
            </button>
          </div>
        </div>

        {/* Manual Add Doc Inline Panel */}
        {showAddDoc && (
          <form
            onSubmit={handleManualDocSubmit}
            className="crystal-card rounded-2xl p-4 border border-emerald-400/30 space-y-2.5"
          >
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
              <select
                value={docType}
                onChange={(e) => setDocType(e.target.value as EmergencyDoc['docType'])}
                className="crystal-input rounded-xl px-3 py-2 text-xs"
              >
                <option value="insurance">ประกันภัยรถยนต์</option>
                <option value="prb">พ.ร.บ.</option>
                <option value="registration">เล่มทะเบียน / ภาษี</option>
                <option value="roadside">ช่วยเหลือฉุกเฉิน 24 ชม.</option>
                <option value="drivers_license">ใบขับขี่</option>
              </select>
              <input
                type="text"
                value={docTitle}
                onChange={(e) => setDocTitle(e.target.value)}
                placeholder="ชื่อเอกสาร เช่น ประกันชั้น 1"
                className="crystal-input rounded-xl px-3 py-2 text-xs sm:col-span-2"
              />
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-4 gap-2">
              <input
                type="text"
                value={docNumber}
                onChange={(e) => setDocNumber(e.target.value)}
                placeholder="เลขกรมธรรม์ / เลขที่"
                className="crystal-input rounded-xl px-3 py-2 text-xs"
              />
              <input
                type="text"
                value={providerName}
                onChange={(e) => setProviderName(e.target.value)}
                placeholder="บริษัทประกัน / หน่วยงาน"
                className="crystal-input rounded-xl px-3 py-2 text-xs"
              />
              <input
                type="text"
                value={hotlinePhone}
                onChange={(e) => setHotlinePhone(e.target.value)}
                placeholder="เบอร์สายด่วน 24 ชม."
                className="crystal-input rounded-xl px-3 py-2 text-xs"
              />
              <input
                type="date"
                value={expiryDate}
                onChange={(e) => setExpiryDate(e.target.value)}
                className="crystal-input rounded-xl px-3 py-2 text-xs"
              />
            </div>
            <textarea
              rows={2}
              value={docNotes}
              onChange={(e) => setDocNotes(e.target.value)}
              placeholder="สรุปเงื่อนไขสำคัญ / ทุนประกัน / Excess / รถยก..."
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setShowAddDoc(false)}
                className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs cursor-pointer"
              >
                ยกเลิก
              </button>
              <button
                type="submit"
                className="crystal-btn-primary rounded-xl px-4 py-1.5 text-xs font-semibold cursor-pointer"
              >
                บันทึกเอกสาร
              </button>
            </div>
          </form>
        )}

        {/* Scanned Policy AI Review Panel */}
        {scannedPolicy && (
          <div className="crystal-card rounded-2xl p-5 border border-sky-400/40 space-y-3">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2">
                <Sparkles className="w-4 h-4 text-sky-300" />
                <h3 className="text-sm font-semibold text-white">ตรวจสอบข้อมูลกรมธรรม์ที่สแกนด้วย AI</h3>
              </div>
              <button
                type="button"
                onClick={() => setScannedPolicy(null)}
                className="text-xs text-slate-400 hover:text-white cursor-pointer"
              >
                ปิด
              </button>
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
              <input
                type="text"
                value={scannedPolicy.title}
                onChange={(e) => setScannedPolicy({ ...scannedPolicy, title: e.target.value })}
                placeholder="ชื่อแผนประกัน"
                className="crystal-input rounded-xl px-3 py-1.5 text-xs"
              />
              <input
                type="text"
                value={scannedPolicy.policyNumber}
                onChange={(e) => setScannedPolicy({ ...scannedPolicy, policyNumber: e.target.value })}
                placeholder="เลขกรมธรรม์"
                className="crystal-input rounded-xl px-3 py-1.5 text-xs"
              />
              <input
                type="text"
                value={scannedPolicy.providerName}
                onChange={(e) => setScannedPolicy({ ...scannedPolicy, providerName: e.target.value })}
                placeholder="บริษัทประกัน"
                className="crystal-input rounded-xl px-3 py-1.5 text-xs"
              />
              <input
                type="text"
                value={scannedPolicy.hotlinePhone}
                onChange={(e) => setScannedPolicy({ ...scannedPolicy, hotlinePhone: e.target.value })}
                placeholder="สายด่วน 24 ชม."
                className="crystal-input rounded-xl px-3 py-1.5 text-xs"
              />
              <input
                type="date"
                value={scannedPolicy.expiryDate}
                onChange={(e) => setScannedPolicy({ ...scannedPolicy, expiryDate: e.target.value })}
                className="crystal-input rounded-xl px-3 py-1.5 text-xs"
              />
              <input
                type="number"
                value={scannedPolicy.premiumAmount}
                onChange={(e) =>
                  setScannedPolicy({ ...scannedPolicy, premiumAmount: Number(e.target.value) || 0 })
                }
                placeholder="เบี้ยประกัน (฿)"
                className="crystal-input rounded-xl px-3 py-1.5 text-xs tabular-nums"
              />
            </div>
            <textarea
              rows={3}
              value={scannedPolicy.coverageSummary}
              onChange={(e) => setScannedPolicy({ ...scannedPolicy, coverageSummary: e.target.value })}
              placeholder="สรุปเงื่อนไขความคุ้มครอง"
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full"
            />
            <div className="flex flex-wrap gap-4 text-xs text-slate-300">
              <label className="flex items-center gap-1.5 cursor-pointer">
                <input
                  type="checkbox"
                  checked={createRenewalReminder}
                  onChange={(e) => setCreateRenewalReminder(e.target.checked)}
                  className="rounded accent-emerald-400"
                />
                <span>สร้างแจ้งเตือนต่ออายุรอบหน้า (ตรอ./พ.ร.บ./ประกัน)</span>
              </label>
              <label className="flex items-center gap-1.5 cursor-pointer">
                <input
                  type="checkbox"
                  checked={logPremiumExpense}
                  onChange={(e) => setLogPremiumExpense(e.target.checked)}
                  className="rounded accent-sky-400"
                />
                <span>บันทึกยอดเบี้ยส่งเข้า Money Expense Inbox</span>
              </label>
            </div>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setScannedPolicy(null)}
                className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs cursor-pointer"
              >
                ยกเลิก
              </button>
              <button
                type="button"
                onClick={handleSaveScannedPolicy}
                className="crystal-btn-primary rounded-xl px-4 py-1.5 text-xs font-semibold cursor-pointer"
              >
                บันทึกกรมธรรม์ลงกระเป๋า
              </button>
            </div>
          </div>
        )}

        {/* Saved Docs Grid */}
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-3">
          {vDocs.length === 0 && (
            <div className="crystal-card rounded-2xl p-6 text-xs text-slate-400 md:col-span-2 lg:col-span-3 text-center">
              ยังไม่มีเอกสารกรมธรรม์หรือ พ.ร.บ. ในเครื่อง กด &quot;สแกนกรมธรรม์ AI (รูป/PDF)&quot; เพื่อสรุปเงื่อนไขเก็บไว้ใช้ออฟไลน์ได้ทันที
            </div>
          )}
          {vDocs.map((doc) => (
            <div key={doc.docId} className="crystal-card rounded-2xl p-4 space-y-2.5">
              <div className="flex items-center justify-between gap-2">
                <span className="px-2 py-0.5 rounded-full text-[10px] font-semibold bg-sky-500/20 text-sky-200 border border-sky-400/30">
                  {DOC_BADGE[doc.docType] ?? doc.docType}
                </span>
                <div className="flex items-center gap-2">
                  {doc.expiryDate && (
                    <span className="text-[11px] text-slate-400 tabular-nums">
                      หมดอายุ {doc.expiryDate}
                    </span>
                  )}
                  <button
                    type="button"
                    onClick={() => onDeleteEmergencyDoc(doc.docId)}
                    className="text-slate-500 hover:text-rose-300 cursor-pointer"
                    title="ลบเอกสาร"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                  </button>
                </div>
              </div>
              <div>
                <h3 className="text-sm font-semibold text-white flex items-center gap-1.5">
                  {doc.docType === 'drivers_license' && (
                    <UserCheck className="w-4 h-4 text-emerald-300 shrink-0" />
                  )}
                  <span>{doc.title}</span>
                </h3>
                <p className="text-xs text-slate-300 tabular-nums mt-0.5">{doc.policyOrLicenseNo}</p>
                <p className="text-[11px] text-slate-400">{doc.providerName}</p>
              </div>
              {doc.notes && (
                <div className="p-2.5 rounded-xl bg-white/[0.03] border border-white/10 text-[11px] text-slate-200 leading-relaxed whitespace-pre-wrap">
                  {doc.notes}
                </div>
              )}
              {doc.hotlinePhone && (
                <a
                  href={`tel:${doc.hotlinePhone}`}
                  className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-rose-500/20 hover:bg-rose-500/30 text-rose-200 border border-rose-400/30 text-xs font-semibold"
                >
                  <Phone className="w-3.5 h-3.5" />
                  <span>โทรฉุกเฉิน {doc.hotlinePhone}</span>
                </a>
              )}
            </div>
          ))}
        </div>

        {/* Incident / Claim AI Advisor */}
        <div className="crystal-card rounded-2xl p-5 space-y-3 border border-indigo-400/30">
          <div className="flex items-center gap-2">
            <Sparkles className="w-4 h-4 text-indigo-300" />
            <h2 className="text-sm font-semibold text-white">
              ปรึกษา AI กรณีเกิดเหตุ / เคลมประกัน (อ้างอิงจากกรมธรรม์ที่คุณสแกนเก็บไว้)
            </h2>
          </div>
          <div className="flex flex-wrap gap-1.5">
            {INCIDENT_PROMPTS.map((q) => (
              <button
                key={q}
                type="button"
                onClick={() => void handleAskIncidentAi(q)}
                className="px-2.5 py-1 rounded-lg text-[11px] bg-indigo-500/15 hover:bg-indigo-500/25 text-indigo-200 border border-indigo-400/30 cursor-pointer"
              >
                {q}
              </button>
            ))}
          </div>
          <div className="flex flex-col sm:flex-row gap-2">
            <input
              type="text"
              value={incidentText}
              onChange={(e) => setIncidentText(e.target.value)}
              placeholder="พิมพ์เหตุการณ์ที่เกิดขึ้น เช่น เฉี่ยวเสาในลานจอด ไม่มีคู่กรณี เคลมยังไง?"
              className="crystal-input rounded-xl px-3 py-2 text-xs flex-1"
            />
            <button
              type="button"
              disabled={isAskingAi}
              onClick={() => void handleAskIncidentAi()}
              className="crystal-btn-primary rounded-xl px-4 py-2 text-xs font-semibold shrink-0 cursor-pointer"
            >
              {isAskingAi ? 'กำลังวิเคราะห์...' : 'ถาม AI เคลมประกัน'}
            </button>
          </div>
          {aiAdvice && (
            <div className="p-3.5 rounded-xl bg-slate-900/70 border border-indigo-400/30 text-xs text-slate-100 leading-relaxed whitespace-pre-wrap">
              {aiAdvice}
            </div>
          )}
        </div>
      </div>

      {/* Parking Memory & Auto-Timer + Geofencing */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-4">
        <div className="crystal-card rounded-2xl p-5 lg:col-span-2 space-y-3">
          <div className="flex items-center gap-2">
            <MapPin className="w-4 h-4 text-sky-300" />
            <h2 className="text-sm font-semibold text-white">บันทึกจุดจอดรถ GPS &amp; รูปเสาจอด (Parking Memory)</h2>
          </div>
          <div className="space-y-2.5">
            {vParking.map((p) => (
              <div
                key={p.parkingId}
                className="p-3.5 rounded-xl bg-white/[0.04] border border-white/10 flex flex-col sm:flex-row sm:items-center justify-between gap-3"
              >
                <div className="space-y-1">
                  <div className="flex items-center gap-2 flex-wrap">
                    <span className="font-semibold text-white text-sm">{p.locationName}</span>
                    {p.isActive && (
                      <span className="px-2 py-0.5 rounded-full text-[10px] font-semibold bg-emerald-500/20 text-emerald-200 border border-emerald-400/30">
                        กำลังจอดอยู่
                      </span>
                    )}
                    <span className="px-2 py-0.5 rounded-full text-[10px] bg-white/10 text-slate-200">
                      {p.floorZonePillar}
                    </span>
                  </div>
                  <div className="text-xs text-slate-400 tabular-nums">
                    เวลาจอด: {p.parkedAt.replace('T', ' ').slice(0, 16)} • ค่าจอด: {formatThb(p.parkingFee)}
                    {p.timerMinutes ? (
                      <span className="inline-flex items-center gap-1 ml-2 text-amber-300">
                        <Timer className="w-3 h-3" /> เตือน {p.timerMinutes} นาที
                      </span>
                    ) : null}
                  </div>
                </div>

                <a
                  href={`https://maps.google.com/?q=${p.lat},${p.lng}`}
                  target="_blank"
                  rel="noreferrer"
                  className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-medium inline-flex items-center gap-1.5 shrink-0"
                >
                  <ExternalLink className="w-3.5 h-3.5 text-sky-300" />
                  <span>นำทางเดินไปรถ</span>
                </a>
              </div>
            ))}
          </div>
        </div>

        <div className="crystal-card rounded-2xl p-5 space-y-3">
          <h2 className="text-sm font-semibold text-white">Geofencing Safe Zones ({geofences.length})</h2>
          <div className="space-y-2">
            {geofences.map((g) => (
              <div
                key={g.geofenceId}
                className="p-3 rounded-xl bg-white/[0.04] border border-white/10 space-y-1 text-xs"
              >
                <div className="flex items-center justify-between">
                  <span className="font-semibold text-white">{g.name}</span>
                  <span className="text-[10px] px-2 py-0.5 rounded-full bg-white/10 text-slate-300">
                    {g.radiusMeters} m
                  </span>
                </div>
                <div className="text-[11px] text-slate-400">
                  {g.suppressParkingAlert
                    ? 'ปิดแจ้งเตือนลืมบันทึกที่จอดอัตโนมัติ (Home/Office Safe)'
                    : 'เปิดแจ้งเตือนจับคู่ที่จอด'}
                </div>
              </div>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}
