import { useRef, useState } from 'react';
import { AlertTriangle, CheckCircle2, FileSpreadsheet, Upload, X } from 'lucide-react';
import {
  applyFuelioAnomalyResolutions,
  type FuelioAnomaly,
  type FuelioImportPreview,
  parseFuelioCsv,
} from '../../engines/fuelioImporter';
import type { MaintenanceSchedule, Vehicle } from '../../types/carhub';

interface FuelioImportModalProps {
  isOpen: boolean;
  vehicle: Vehicle;
  activeYear: number;
  existingSchedules: MaintenanceSchedule[];
  onClose: () => void;
  onApplyImport: (resolved: FuelioImportPreview) => void;
  onToast: (msg: string, type?: 'success' | 'error' | 'info') => void;
}

const SAMPLE_DUMMY_FUELIO_CSV = `## Vehicle
Name,Description,DistUnit,FuelUnit,ConsumptionUnit,TankCapacity
Sedan Demo 1.8,Civic Touring Demo,0,0,0,47
## Log
Data,Odo (km),Fuel (litres),Full,Price,l/100km,City,Notes,Missed,StationID
2025-12-10,39800,34.2,1,1299.60,7.1,PTT Demo 2025,Archive 2025,0,1
2026-02-14,40300,33.0,1,1254.00,6.6,Shell Demo,Normal 2026,0,2
2026-04-01,43100,35.0,1,1330.00,5.0,Bangchak Demo,ODO jump >2500km demo,0,1
2011-01-01,0,0,0,0,0,Ignored,Placeholder row,0,1
## CostCategories
CostTypeID,Name,Priority,Color
1,Engine Oil & Fluid,1,#38BDF8
## Costs
CostTitle,Date,Odo,CostTypeID,Cost,Notes,RemindOdo,RemindDate,isIncome
เปลี่ยนน้ำมันเครื่อง,2026-02-14,40300,1,2150.00,10k service,50300,2011-01-01,0
เปลี่ยนน้ำมันเครื่อง,2026-02-14,40300,1,2150.00,10k service,50300,2011-01-01,0
ตรวจเช็กลมยางฟรี,2011-01-01,0,1,0,Zero-cost reminder,45000,2026-12-20,0
## Reminders
Title,IntervalOdo,IntervalDays,LastOdo,LastDate,EstimatedCost,Notes
เปลี่ยนน้ำมันเกียร์,40000,730,20000,2025-05-01,2800,Imported reminder
## FavStations
StationID,Name,Latitude,Longitude
1,PTT Demo Highway,13.75,100.55
2,Shell Demo City,13.72,100.53
## Tires
Name,FrontPSI,RearPSI,Notes
Demo Touring 215/50R17,33,32,All season`;

export function FuelioImportModal({
  isOpen,
  vehicle,
  activeYear,
  existingSchedules,
  onClose,
  onApplyImport,
  onToast,
}: FuelioImportModalProps) {
  const [preview, setPreview] = useState<FuelioImportPreview | null>(null);
  const [fileName, setFileName] = useState<string>('');
  const [isDragging, setIsDragging] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  if (!isOpen) return null;

  const parseCsvText = (text: string, label: string) => {
    try {
      const parsed = parseFuelioCsv(text, {
        vehicleId: vehicle.vehicleId,
        activeYear,
        existingSchedules,
        powertrain: vehicle.powertrain,
      });
      setPreview(parsed);
      setFileName(label);
      onToast(
        `วิเคราะห์ ${label}: พบ ${parsed.sectionsParsed.length} Sections, ${parsed.anomalies.length} จุดต้องตรวจสอบ`,
        parsed.anomalies.length > 0 ? 'info' : 'success'
      );
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'ไม่สามารถอ่านไฟล์ Fuelio CSV ได้';
      onToast(msg, 'error');
    }
  };

  const handleFileSelected = async (file: File | undefined) => {
    if (!file) return;
    const text = await file.text();
    parseCsvText(text, file.name);
  };

  const updateAnomalyResolution = (
    anomalyId: string,
    resolution: FuelioAnomaly['resolution'],
    editedOdoKm?: number
  ) => {
    if (!preview) return;
    setPreview({
      ...preview,
      anomalies: preview.anomalies.map((a) =>
        a.anomalyId === anomalyId ? { ...a, resolution, editedOdoKm } : a
      ),
    });
  };

  const handleApply = () => {
    if (!preview || isSubmitting) return;
    setIsSubmitting(true);
    try {
      const resolved = applyFuelioAnomalyResolutions(preview);
      onApplyImport(resolved);
      setPreview(null);
      onClose();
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
      <div className="crystal-card rounded-3xl max-w-3xl w-full p-6 space-y-5 max-h-[90vh] overflow-y-auto">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2.5">
            <span className="w-9 h-9 rounded-xl bg-emerald-400/15 border border-emerald-400/30 flex items-center justify-center text-emerald-300">
              <FileSpreadsheet className="w-5 h-5" />
            </span>
            <div>
              <h2 className="text-base font-bold text-slate-900 dark:text-white">One-Click Fuelio CSV Importer</h2>
              <p className="text-xs text-slate-400">
                รองรับทั้ง 7 Sections ของ vehicle-1-sync.csv • ล้าง 2011-01-01 • รวม Reminder • แยกปี Archive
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

        {/* Drag & Drop zone */}
        <div
          onDragOver={(e) => {
            e.preventDefault();
            setIsDragging(true);
          }}
          onDragLeave={() => setIsDragging(false)}
          onDrop={(e) => {
            e.preventDefault();
            setIsDragging(false);
            const file = e.dataTransfer.files?.[0];
            void handleFileSelected(file);
          }}
          className={`rounded-2xl border-2 border-dashed p-6 text-center space-y-3 transition ${
            isDragging
              ? 'border-sky-400 bg-sky-400/10'
              : 'border-white/15 bg-slate-900/50 hover:border-sky-400/40'
          }`}
        >
          <Upload className="w-7 h-7 text-sky-300 mx-auto" />
          <div className="text-xs text-slate-700 dark:text-slate-200">
            ลากไฟล์ <span className="font-mono text-sky-300">vehicle-1-sync.csv</span> มาวางที่นี่ หรือเลือกไฟล์จากเครื่อง
          </div>
          <div className="flex items-center justify-center gap-2 flex-wrap">
            <button
              type="button"
              onClick={() => fileInputRef.current?.click()}
              className="crystal-btn-primary rounded-xl px-4 py-1.5 text-xs font-semibold cursor-pointer"
            >
              เลือกไฟล์ CSV
            </button>
            <button
              type="button"
              onClick={() => parseCsvText(SAMPLE_DUMMY_FUELIO_CSV, 'dummy-fuelio-sample.csv')}
              className="crystal-btn-ghost rounded-xl px-4 py-1.5 text-xs cursor-pointer"
            >
              โหลดตัวอย่าง Dummy CSV
            </button>
            <input
              ref={fileInputRef}
              type="file"
              accept=".csv,text/csv"
              className="hidden"
              onChange={(e) => {
                void handleFileSelected(e.target.files?.[0]);
                e.target.value = '';
              }}
            />
          </div>
        </div>

        {/* Parsed Preview & Anomaly Review Table */}
        {preview && (
          <div className="space-y-4">
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5 text-xs">
              <div className="crystal-well rounded-xl p-3">
                <div className="text-[11px] text-slate-400">ไฟล์ / Sections</div>
                <div className="font-semibold text-slate-900 dark:text-white mt-0.5 truncate">{fileName}</div>
                <div className="text-[11px] text-sky-300">{preview.sectionsParsed.length} / 7 Sections</div>
              </div>
              <div className="crystal-well rounded-xl p-3">
                <div className="text-[11px] text-slate-400">ปีปัจจุบัน ({activeYear})</div>
                <div className="font-semibold text-emerald-300 mt-0.5">
                  {preview.fuelLogsActive.length} เติมน้ำมัน • {preview.maintenanceLogsActive.length} ซ่อมบำรุง
                </div>
              </div>
              <div className="crystal-well rounded-xl p-3">
                <div className="text-[11px] text-slate-400">ปี Archive (&lt;{activeYear})</div>
                <div className="font-semibold text-amber-200 mt-0.5">
                  {preview.stats.archiveRecordCount} รายการ
                </div>
              </div>
              <div className="crystal-well rounded-xl p-3">
                <div className="text-[11px] text-slate-400">ทำความสะอาดข้อมูล</div>
                <div className="text-[11px] text-slate-700 dark:text-slate-200 mt-0.5">
                  ลบซ้ำ {preview.stats.deduplicatedCosts} • รวม Reminder {preview.stats.mergedZeroCostReminders} • ล้าง 2011 {preview.stats.strippedPlaceholderDates}
                </div>
              </div>
            </div>

            {preview.anomalies.length > 0 ? (
              <div className="crystal-card crystal-card-champagne rounded-2xl p-4 space-y-3">
                <div className="flex items-center gap-2 text-xs font-semibold text-amber-200">
                  <AlertTriangle className="w-4 h-4 text-amber-300" />
                  <span>
                    Anomaly Review Table ({preview.anomalies.length} รายการ): ตรวจสอบก่อนนำเข้า
                  </span>
                </div>
                <div className="overflow-x-auto">
                  <table className="w-full text-xs">
                    <thead>
                      <tr className="text-left text-slate-400 border-b border-slate-200 dark:border-white/10">
                        <th className="py-1.5 pr-2">วันที่ / Section</th>
                        <th className="py-1.5 pr-2">ODO (เดิม → ใหม่)</th>
                        <th className="py-1.5 pr-2">คำเตือน</th>
                        <th className="py-1.5">การจัดการ</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-white/[0.06]">
                      {preview.anomalies.map((anom) => (
                        <tr key={anom.anomalyId}>
                          <td className="py-2 pr-2">
                            <div className="text-slate-100 font-medium">{anom.date}</div>
                            <div className="text-[10px] text-slate-400">
                              ## {anom.sourceSection} — {anom.title}
                            </div>
                          </td>
                          <td className="py-2 pr-2 tabular-nums text-sky-300">
                            {anom.previousOdoKm.toLocaleString()} → {anom.reportedOdoKm.toLocaleString()} km
                          </td>
                          <td className="py-2 pr-2 text-rose-200">
                            {anom.alerts.map((al) => al.messageTh).join(' • ')}
                          </td>
                          <td className="py-2">
                            <div className="flex items-center gap-1.5 flex-wrap">
                              <select
                                value={anom.resolution}
                                onChange={(e) =>
                                  updateAnomalyResolution(
                                    anom.anomalyId,
                                    e.target.value as FuelioAnomaly['resolution'],
                                    anom.editedOdoKm ?? anom.reportedOdoKm
                                  )
                                }
                                className="crystal-input rounded-lg px-2 py-1 text-[11px]"
                              >
                                <option value="pending">รอตัดสินใจ (นำเข้า)</option>
                                <option value="accept">ยอมรับค่านี้</option>
                                <option value="skip">ข้ามแถวนี้</option>
                                <option value="edit_odo">แก้เลขไมล์</option>
                              </select>
                              {anom.resolution === 'edit_odo' && (
                                <input
                                  type="number"
                                  value={anom.editedOdoKm ?? anom.reportedOdoKm}
                                  onChange={(e) =>
                                    updateAnomalyResolution(
                                      anom.anomalyId,
                                      'edit_odo',
                                      Number(e.target.value)
                                    )
                                  }
                                  className="crystal-input rounded-lg px-2 py-1 text-[11px] w-24 tabular-nums"
                                />
                              )}
                            </div>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            ) : (
              <div className="crystal-card crystal-card-emerald rounded-xl p-3 text-xs text-emerald-200 flex items-center gap-2">
                <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                <span>ไม่พบ ODO Anomaly ในไฟล์ CSV นี้ พร้อมนำเข้าทันที</span>
              </div>
            )}

            <div className="flex justify-end gap-2">
              <button
                type="button"
                disabled={isSubmitting}
                onClick={onClose}
                className="crystal-btn-ghost rounded-xl px-4 py-2 min-h-11 text-xs cursor-pointer disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
              >
                ยกเลิก
              </button>
              <button
                type="button"
                disabled={isSubmitting}
                onClick={handleApply}
                className="crystal-btn-primary rounded-xl px-4 py-2 min-h-11 text-xs font-semibold cursor-pointer disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
              >
                {isSubmitting ? 'กำลังนำเข้าข้อมูล...' : 'ยืนยันนำเข้าข้อมูล Fuelio'}
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
