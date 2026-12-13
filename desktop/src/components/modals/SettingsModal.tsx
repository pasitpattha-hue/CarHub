import { useEffect, useState } from 'react';
import {
  CalendarPlus,
  Copy,
  Database,
  ExternalLink,
  FileSpreadsheet,
  FileText,
  HardDriveDownload,
  RefreshCw,
  Share2,
  SlidersHorizontal,
  X,
} from 'lucide-react';
import {
  buildExcelWorkbookXml,
  buildMultiTabCsv,
  buildXlsxBinary,
  serializeDatasetBackup,
  triggerDownload,
} from '../../engines/excelExport';
import { buildHubOutbox, buildUpcomingObligations } from '../../engines/maintenanceForecast';
import { CARHUB_APPS_SCRIPT_TEMPLATE } from '../../services/carhubCloudSync';
import {
  CARHUB_DESKTOP_VERSION,
  CARHUB_GITHUB_RELEASES_URL,
  checkLatestGithubRelease,
  type DesktopOtaReleaseInfo,
} from '../../services/carhubOtaService';
import type { CarHubDataset, CarHubYearData, ToastType } from '../../types/carhub';
import {
  DEFAULT_GAS_URL,
  DEFAULT_SPREADSHEET_ID,
  GOOGLE_DRIVE_FOLDER,
  getWorkbookNameForYear,
} from '../../utils/constants';
import { extractSpreadsheetId } from '../../utils/formatters';

interface SettingsModalProps {
  isOpen: boolean;
  spreadsheetId: string;
  gasUrl: string;
  dataset: CarHubDataset;
  yearData: CarHubYearData;
  availableYears: number[];
  onClose: () => void;
  onSave: (sheetId: string, gasUrl: string) => void;
  onSwitchYear: (year: number) => void;
  onTriggerRollover: (targetYear: number) => void;
  onResetDemoData: () => void;
  onToast: (message: string, type?: ToastType) => void;
}

export function SettingsModal({
  isOpen,
  spreadsheetId,
  gasUrl,
  dataset,
  yearData,
  availableYears,
  onClose,
  onSave,
  onSwitchYear,
  onTriggerRollover,
  onResetDemoData,
  onToast,
}: SettingsModalProps) {
  const [sheetInput, setSheetInput] = useState(spreadsheetId);
  const [gasInput, setGasInput] = useState(gasUrl);
  const [rolloverTargetYear, setRolloverTargetYear] = useState(dataset.activeYear + 1);
  const [checkingOta, setCheckingOta] = useState(false);
  const [otaInfo, setOtaInfo] = useState<DesktopOtaReleaseInfo | null>(null);
  const [otaError, setOtaError] = useState<string | null>(null);

  useEffect(() => {
    if (isOpen) {
      setSheetInput(spreadsheetId);
      setGasInput(gasUrl);
      setRolloverTargetYear(dataset.activeYear + 1);
    }
  }, [isOpen, spreadsheetId, gasUrl, dataset.activeYear]);

  if (!isOpen) return null;

  const workbookName = getWorkbookNameForYear(yearData.year);
  const stamp = new Date().toISOString().slice(0, 10);

  const handleExportXlsx = () => {
    const bin = buildXlsxBinary(yearData, stamp);
    triggerDownload(
      bin,
      `${workbookName}_${stamp}.xlsx`,
      'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
    );
    onToast(`ส่งออกไฟล์ Excel (.xlsx) ครบ 12 แท็บแล้ว (${workbookName}_${stamp}.xlsx)`, 'success');
  };

  const handleExportXml = () => {
    const xml = buildExcelWorkbookXml(yearData, stamp);
    triggerDownload(xml, `${workbookName}_${stamp}.xml`, 'application/vnd.ms-excel;charset=utf-8');
    onToast(`ส่งออกไฟล์ Excel SpreadsheetML (.xml) ครบ 12 แท็บแล้ว`, 'success');
  };

  const handleExportCsv = () => {
    const csv = buildMultiTabCsv(yearData, stamp);
    triggerDownload(csv, `${workbookName}_${stamp}.csv`, 'text/csv;charset=utf-8');
    onToast(`ส่งออกไฟล์ Multi-Tab CSV ครบ 12 แท็บแล้ว`, 'success');
  };

  const handleExportJson = () => {
    const json = serializeDatasetBackup(dataset);
    triggerDownload(json, `${workbookName}_backup.json`, 'application/json;charset=utf-8');
    onToast(`ส่งออก JSON Backup สำหรับ ${GOOGLE_DRIVE_FOLDER} แล้ว`, 'success');
  };

  const handleExportHubOutbox = () => {
    const payload = {
      sourceApp: 'car_hub',
      sourceYear: yearData.year,
      exportedAt: new Date().toISOString(),
      HUB_OUTBOX: buildHubOutbox({
        year: yearData.year,
        vehicles: yearData.vehicles,
        fuelLogs: yearData.fuelLogs,
        maintenanceLogs: yearData.maintenanceLogs,
        tollsOther: yearData.tollsOther,
      }),
      UPCOMING_OBLIGATIONS: buildUpcomingObligations({
        vehicles: yearData.vehicles,
        schedules: yearData.maintenanceSchedules,
        history: yearData.maintenanceLogs,
        pendingTrips: yearData.tripLogs,
        asOfDate: stamp,
      }),
    };
    triggerDownload(
      JSON.stringify(payload, null, 2),
      `carhub_hub_outbox_${yearData.year}.json`,
      'application/json;charset=utf-8'
    );
    onToast(
      `ส่งออก HUB_OUTBOX (${payload.HUB_OUTBOX.length}) & UPCOMING_OBLIGATIONS (${payload.UPCOMING_OBLIGATIONS.length}) แล้ว`,
      'success'
    );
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
      <div className="crystal-card rounded-3xl max-w-xl w-full p-6 space-y-5 max-h-[90vh] overflow-y-auto">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2.5">
            <span className="w-9 h-9 rounded-xl bg-sky-400/15 border border-sky-400/30 flex items-center justify-center text-sky-300">
              <SlidersHorizontal className="w-5 h-5" />
            </span>
            <div>
              <h2 className="text-base font-bold text-white">ตั้งค่า CarHub, Drive Sync &amp; Yearly Rollover</h2>
              <p className="text-xs text-slate-400">
                12-Tab {workbookName} &bull; Money Hub Outbox &bull; Local Config (carhub-local.json)
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="p-1.5 rounded-lg text-slate-400 hover:text-white hover:bg-white/10 cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Google Sheets & GAS Sync */}
        <div className="space-y-3 crystal-well rounded-2xl p-4">
          <div className="flex items-center gap-2 text-xs font-semibold text-sky-200">
            <Database className="w-4 h-4" />
            <span>Google Drive / Sheets ({GOOGLE_DRIVE_FOLDER}{workbookName})</span>
          </div>
          <div>
            <label className="block text-[11px] text-slate-400 mb-1">
              Google Spreadsheet ID หรือ URL (อ่านค่าเริ่มต้นจาก carhub-local.json)
            </label>
            <input
              type="text"
              value={sheetInput}
              onChange={(e) => {
                const v = e.target.value;
                if (v.trim().startsWith('https://script.google.com/')) {
                  setGasInput(v.trim());
                  if (sheetInput.startsWith('AKfycb') || !extractSpreadsheetId(sheetInput)) {
                    setSheetInput('');
                  }
                  onToast('ตรวจพบลิงก์ Apps Script — ย้ายไปช่อง Apps Script URL ให้อัตโนมัติแล้ว', 'info');
                  return;
                }
                setSheetInput(v);
              }}
              placeholder={DEFAULT_SPREADSHEET_ID}
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full font-mono"
            />
          </div>
          <div>
            <label className="block text-[11px] text-slate-400 mb-1">Apps Script Web App URL (GAS)</label>
            <input
              type="text"
              value={gasInput}
              onChange={(e) => setGasInput(e.target.value)}
              placeholder={DEFAULT_GAS_URL}
              className="crystal-input rounded-xl px-3 py-2 text-xs w-full font-mono"
            />
          </div>
          <div className="flex items-center justify-between pt-1 gap-2 flex-wrap">
            <div className="flex items-center gap-3">
              <button
                type="button"
                onClick={() => {
                  void navigator.clipboard
                    .writeText(CARHUB_APPS_SCRIPT_TEMPLATE)
                    .then(() =>
                      onToast(
                        'คัดลอกโค้ด Apps Script แล้ว! นำไปวางที่ script.google.com แล้วกด Deploy > Web App',
                        'success'
                      )
                    );
                }}
                className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-medium inline-flex items-center gap-1.5 cursor-pointer"
              >
                <Copy className="w-3.5 h-3.5" />
                <span>คัดลอกโค้ด Apps Script</span>
              </button>
              <button
                type="button"
                onClick={onResetDemoData}
                className="text-[11px] text-slate-400 hover:text-rose-500 cursor-pointer"
              >
                รีเซ็ตข้อมูล Dummy
              </button>
            </div>
            <button
              type="button"
              onClick={() => {
                const cleanId = extractSpreadsheetId(sheetInput) || DEFAULT_SPREADSHEET_ID;
                onSave(cleanId, gasInput.trim() || DEFAULT_GAS_URL);
              }}
              className="crystal-btn-primary rounded-xl px-4 py-1.5 text-xs font-semibold cursor-pointer"
            >
              บันทึก &amp; ซิงค์ 2 ทาง
            </button>
          </div>
        </div>

        {/* Yearly Rollover & Year Switcher */}
        <div className="space-y-3 crystal-well rounded-2xl p-4">
          <div className="flex items-center gap-2 text-xs font-semibold text-amber-200">
            <CalendarPlus className="w-4 h-4" />
            <span>Yearly Rollover ({dataset.activeYear}_CarHub → {rolloverTargetYear}_CarHub)</span>
          </div>
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <div className="flex items-center gap-2 text-xs">
              <span className="text-slate-400">สลับปีสมุดงาน:</span>
              {availableYears.map((yr) => (
                <button
                  key={yr}
                  type="button"
                  onClick={() => onSwitchYear(yr)}
                  className={`px-2.5 py-1 rounded-lg text-xs font-semibold cursor-pointer ${
                    yr === dataset.activeYear
                      ? 'bg-sky-400/25 text-sky-200 border border-sky-400/40'
                      : 'bg-white/5 text-slate-300 hover:bg-white/10'
                  }`}
                >
                  {yr}
                </button>
              ))}
            </div>

            <div className="flex items-center gap-2">
              <input
                type="number"
                value={rolloverTargetYear}
                onChange={(e) => setRolloverTargetYear(Number(e.target.value))}
                className="crystal-input rounded-lg px-2 py-1 text-xs w-20 tabular-nums"
              />
              <button
                type="button"
                onClick={() => onTriggerRollover(rolloverTargetYear)}
                className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-semibold text-amber-200 cursor-pointer"
              >
                ยกยอดขึ้นปี {rolloverTargetYear}
              </button>
            </div>
          </div>
        </div>

        {/* Exports */}
        <div className="space-y-2.5">
          <div className="text-xs font-semibold text-slate-200">
            ส่งออกข้อมูล 12-Tab Excel &amp; Money Hub Contract
          </div>
          <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
            <button
              type="button"
              onClick={handleExportXlsx}
              className="crystal-btn-ghost rounded-xl px-3 py-2 text-xs flex items-center justify-center gap-1.5 cursor-pointer"
            >
              <FileSpreadsheet className="w-3.5 h-3.5 text-emerald-300" />
              <span>Excel (.xlsx)</span>
            </button>
            <button
              type="button"
              onClick={handleExportXml}
              className="crystal-btn-ghost rounded-xl px-3 py-2 text-xs flex items-center justify-center gap-1.5 cursor-pointer"
            >
              <FileSpreadsheet className="w-3.5 h-3.5 text-sky-300" />
              <span>Excel (.xml)</span>
            </button>
            <button
              type="button"
              onClick={handleExportCsv}
              className="crystal-btn-ghost rounded-xl px-3 py-2 text-xs flex items-center justify-center gap-1.5 cursor-pointer"
            >
              <FileText className="w-3.5 h-3.5 text-amber-300" />
              <span>Multi-Tab CSV</span>
            </button>
            <button
              type="button"
              onClick={handleExportJson}
              className="crystal-btn-ghost rounded-xl px-3 py-2 text-xs flex items-center justify-center gap-1.5 cursor-pointer"
            >
              <HardDriveDownload className="w-3.5 h-3.5 text-violet-300" />
              <span>JSON Backup</span>
            </button>
            <button
              type="button"
              onClick={handleExportHubOutbox}
              className="crystal-btn-ghost rounded-xl px-3 py-2 text-xs col-span-2 flex items-center justify-center gap-1.5 cursor-pointer"
            >
              <Share2 className="w-3.5 h-3.5 text-sky-300" />
              <span>Export HUB_OUTBOX &amp; OBLIGATIONS</span>
            </button>
          </div>
        </div>

        {/* GitHub Releases OTA Version Check */}
        <div className="space-y-2.5 crystal-well rounded-2xl p-4">
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <div className="flex items-center gap-2 text-xs font-semibold text-emerald-300">
              <RefreshCw className={`w-4 h-4 ${checkingOta ? 'animate-spin' : ''}`} />
              <span>อัปเดตแอป OTA (GitHub Releases) • ปัจจุบัน v{CARHUB_DESKTOP_VERSION}</span>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                disabled={checkingOta}
                onClick={async () => {
                  setCheckingOta(true);
                  setOtaError(null);
                  try {
                    const info = await checkLatestGithubRelease(CARHUB_DESKTOP_VERSION);
                    setOtaInfo(info);
                  } catch (err) {
                    setOtaError(err instanceof Error ? err.message : 'เช็กอัปเดตไม่สำเร็จ');
                  } finally {
                    setCheckingOta(false);
                  }
                }}
                className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-semibold cursor-pointer disabled:opacity-50"
              >
                {checkingOta ? 'กำลังเช็ก...' : 'เช็กอัปเดตล่าสุด'}
              </button>
              <button
                type="button"
                onClick={() => {
                  window.open(
                    otaInfo?.releaseUrl || CARHUB_GITHUB_RELEASES_URL,
                    '_blank',
                    'noopener,noreferrer'
                  );
                }}
                className="crystal-btn-primary rounded-xl px-3 py-1.5 text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer"
              >
                <ExternalLink className="w-3.5 h-3.5" />
                <span>เปิดหน้า GitHub Release</span>
              </button>
            </div>
          </div>

          {otaError && <div className="text-xs text-rose-400">{otaError}</div>}

          {otaInfo && (
            <div
              className={`rounded-xl p-3 text-xs space-y-1 border ${
                otaInfo.isUpdateAvailable
                  ? 'bg-emerald-500/10 border-emerald-400/30 text-emerald-200'
                  : 'bg-white/5 border-white/10 text-slate-300'
              }`}
            >
              <div className="font-semibold">
                {otaInfo.noReleasePublishedYet
                  ? `ยังไม่มี Release บน GitHub (v${otaInfo.currentVersionName})`
                  : otaInfo.isUpdateAvailable
                    ? `พบเวอร์ชันใหม่ ${otaInfo.tagName}!`
                    : `เป็นเวอร์ชันล่าสุดแล้ว (${otaInfo.tagName})`}
              </div>
              <div className="text-[11px] opacity-90 whitespace-pre-line">{otaInfo.changelog}</div>
              {otaInfo.apkDownloadUrl && (
                <div className="pt-1">
                  <button
                    type="button"
                    onClick={() =>
                      window.open(otaInfo.apkDownloadUrl, '_blank', 'noopener,noreferrer')
                    }
                    className="text-[11px] font-semibold text-sky-300 hover:underline cursor-pointer"
                  >
                    ดาวน์โหลด Android OTA APK ({otaInfo.apkFileName || 'CarHub.apk'})
                  </button>
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
