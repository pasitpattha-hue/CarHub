import { useEffect, useState } from 'react';
import {
  CalendarPlus,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Copy,
  Database,
  ExternalLink,
  Eye,
  EyeOff,
  FileSpreadsheet,
  FileText,
  HardDriveDownload,
  KeyRound,
  Loader2,
  LogIn,
  LogOut,
  RefreshCw,
  RotateCcw,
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
import {
  CARHUB_APPS_SCRIPT_TEMPLATE,
  isValidSpreadsheetId,
} from '../../services/carhubCloudSync';
import {
  getCarHubGeminiApiKey,
  setCarHubGeminiApiKey,
} from '../../services/carhubGeminiService';
import {
  CARHUB_DESKTOP_VERSION,
  CARHUB_GITHUB_RELEASES_URL,
  checkLatestGithubRelease,
  type DesktopOtaReleaseInfo,
} from '../../services/carhubOtaService';
import {
  CARHUB_ELECTRON_REDIRECT_URI,
  setStoredGoogleClientId,
  type DesktopGoogleAuthStatus,
  type GoogleDriveAuthState,
} from '../../services/googleDriveAuth';
import type { CarHubDataset, CarHubYearData, ToastType } from '../../types/carhub';
import {
  DEFAULT_GAS_URL,
  DEFAULT_SPREADSHEET_ID,
  GOOGLE_DRIVE_FOLDER,
  getWorkbookNameForYear,
} from '../../utils/constants';
import { extractSpreadsheetId } from '../../utils/formatters';

export type DesktopSettingsSection = 'sync_update' | 'data_rollover';

export function shouldCollapseDesktopSyncFallback(
  isGoogleSignedIn: boolean,
  spreadsheetId: string
): boolean {
  return Boolean(isGoogleSignedIn || isValidSpreadsheetId(spreadsheetId));
}

interface SettingsModalProps {
  isOpen: boolean;
  spreadsheetId: string;
  gasUrl: string;
  dataset: CarHubDataset;
  yearData: CarHubYearData;
  availableYears: number[];
  googleAuth: GoogleDriveAuthState;
  desktopAuthStatus?: DesktopGoogleAuthStatus;
  isGoogleAuthBusy: boolean;
  isSyncing: boolean;
  onClose: () => void;
  onSave: (sheetId: string, gasUrl: string) => void | Promise<void>;
  onGoogleSignIn: (clientIdInput: string) => void;
  onGoogleSyncNow: () => void;
  onGoogleSignOut: () => void;
  onSaveGoogleClientSecret?: (secret: string) => Promise<void> | void;
  onSwitchYear: (year: number) => void;
  onTriggerRollover: (targetYear: number) => void;
  onOpenFuelioImport?: () => void;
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
  googleAuth,
  desktopAuthStatus = { hasRefreshToken: false, hasClientSecret: false },
  isGoogleAuthBusy,
  isSyncing,
  onClose,
  onSave,
  onGoogleSignIn,
  onGoogleSyncNow,
  onGoogleSignOut,
  onSaveGoogleClientSecret,
  onSwitchYear,
  onTriggerRollover,
  onOpenFuelioImport,
  onResetDemoData,
  onToast,
}: SettingsModalProps) {
  const [activeSection, setActiveSection] = useState<DesktopSettingsSection>('sync_update');
  const [sheetInput, setSheetInput] = useState(spreadsheetId);
  const [gasInput, setGasInput] = useState(gasUrl);
  const [googleClientIdInput, setGoogleClientIdInput] = useState(googleAuth.clientId);
  const [googleClientSecretInput, setGoogleClientSecretInput] = useState('');
  const [rolloverTargetYear, setRolloverTargetYear] = useState(dataset.activeYear + 1);
  const [showAdvancedFallback, setShowAdvancedFallback] = useState(
    () => !shouldCollapseDesktopSyncFallback(googleAuth.isSignedIn, spreadsheetId)
  );
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [confirmResetDemo, setConfirmResetDemo] = useState(false);
  const [checkingOta, setCheckingOta] = useState(false);
  const [otaInfo, setOtaInfo] = useState<DesktopOtaReleaseInfo | null>(null);
  const [otaError, setOtaError] = useState<string | null>(null);
  const [geminiKeyInput, setGeminiKeyInput] = useState(() => getCarHubGeminiApiKey());
  const [showGeminiKey, setShowGeminiKey] = useState(false);

  useEffect(() => {
    if (isOpen) {
      setSheetInput(spreadsheetId);
      setGasInput(gasUrl);
      setGoogleClientIdInput(googleAuth.clientId);
      setGeminiKeyInput(getCarHubGeminiApiKey());
      setShowGeminiKey(false);
      setRolloverTargetYear(dataset.activeYear + 1);
      setShowAdvancedFallback(
        !shouldCollapseDesktopSyncFallback(googleAuth.isSignedIn, spreadsheetId)
      );
      setIsSubmitting(false);
      setConfirmResetDemo(false);
    }
  }, [isOpen, spreadsheetId, gasUrl, googleAuth.clientId, googleAuth.isSignedIn, dataset.activeYear]);

  if (!isOpen) return null;

  const workbookName = getWorkbookNameForYear(yearData.year);
  const stamp = new Date().toISOString().slice(0, 10);
  const hasValidSheetId = isValidSpreadsheetId(spreadsheetId);

  const handleSaveFallbackSync = async () => {
    if (isSubmitting || isSyncing) return;
    setIsSubmitting(true);
    try {
      const cleanId = extractSpreadsheetId(sheetInput) || DEFAULT_SPREADSHEET_ID;
      await Promise.resolve(onSave(cleanId, gasInput.trim() || DEFAULT_GAS_URL));
    } finally {
      setIsSubmitting(false);
    }
  };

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
      aria-label="ตั้งค่า CarHub"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
      className="fixed inset-0 bg-black/75 backdrop-blur-md z-50 flex items-center justify-center p-4"
    >
      <div className="crystal-card rounded-3xl max-w-xl w-full p-6 space-y-4 max-h-[90vh] overflow-y-auto">
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <span className="w-9 h-9 rounded-xl bg-emerald-500/15 border border-emerald-400/30 flex items-center justify-center text-emerald-300">
              <SlidersHorizontal className="w-5 h-5" />
            </span>
            <div>
              <h2 className="text-base font-bold text-slate-900 dark:text-white">ตั้งค่า CarHub</h2>
              <p className="text-xs text-slate-400">
                {workbookName} (12 แท็บ) &bull; ซิงค์มือถือ &bull; Money Expense Hub
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="ปิดหน้าต่างตั้งค่า"
            className="p-2 min-h-10 min-w-10 rounded-xl text-slate-400 hover:text-slate-900 dark:hover:text-white hover:bg-slate-200/70 dark:hover:bg-white/10 inline-flex items-center justify-center cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Sticky ECRS Segmented Tab Bar */}
        <div
          role="tablist"
          aria-label="หมวดหมู่การตั้งค่า"
          className="grid grid-cols-2 gap-1.5 p-1 rounded-2xl crystal-well"
        >
          <button
            type="button"
            role="tab"
            aria-selected={activeSection === 'sync_update'}
            onClick={() => setActiveSection('sync_update')}
            className={`min-h-11 px-3 py-2 rounded-xl text-xs font-semibold transition-colors cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500 ${
              activeSection === 'sync_update'
                ? 'bg-emerald-600 text-white shadow-sm'
                : 'text-slate-400 hover:text-slate-900 dark:hover:text-white hover:bg-white/5'
            }`}
          >
            1. ซิงค์ &amp; อัปเดต
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeSection === 'data_rollover'}
            onClick={() => setActiveSection('data_rollover')}
            className={`min-h-11 px-3 py-2 rounded-xl text-xs font-semibold transition-colors cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500 ${
              activeSection === 'data_rollover'
                ? 'bg-emerald-600 text-white shadow-sm'
                : 'text-slate-400 hover:text-slate-900 dark:hover:text-white hover:bg-white/5'
            }`}
          >
            2. ข้อมูล &amp; ข้ามปี
          </button>
        </div>

        {activeSection === 'sync_update' ? (
          <div className="space-y-4">
            {/* Primary 1: Gmail OAuth + Google Drive 1-Tap Direct Sync */}
            <div className="space-y-3 crystal-well rounded-2xl p-4 border border-emerald-400/25">
              <div className="flex items-center justify-between gap-2 flex-wrap">
                <div className="flex items-center gap-2 text-xs font-semibold text-emerald-300">
                  {googleAuth.isSignedIn ? (
                    <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                  ) : (
                    <LogIn className="w-4 h-4 text-emerald-400" />
                  )}
                  <span>บัญชี Google &amp; ซิงค์อัตโนมัติ (Gmail 1-Tap Sync)</span>
                </div>
                {googleAuth.isSignedIn && (
                  <span className="text-[11px] px-2.5 py-0.5 rounded-full bg-emerald-500/15 text-emerald-300 font-medium">
                    เชื่อมต่อแล้ว
                  </span>
                )}
              </div>

              {googleAuth.isSignedIn ? (
                <div className="space-y-2.5">
                  <div className="rounded-xl bg-slate-100/80 dark:bg-white/5 border border-slate-200 dark:border-white/10 p-3 text-xs space-y-1">
                    <div className="font-semibold text-slate-900 dark:text-white">
                      {googleAuth.user?.name || googleAuth.user?.email || 'บัญชี Gmail'}
                    </div>
                    {googleAuth.user?.email && (
                      <div className="text-slate-600 dark:text-slate-300 font-mono text-[11px]">{googleAuth.user.email}</div>
                    )}
                    <div className="text-[11px] text-slate-400">
                      ซิงค์ตรงผ่าน Google Drive &amp; Sheets API v4 ({workbookName}) โดยไม่ต้องวางลิงก์ Apps Script
                    </div>
                  </div>
                  <div className="flex items-center gap-2 flex-wrap">
                    <button
                      type="button"
                      disabled={isGoogleAuthBusy || isSyncing}
                      onClick={onGoogleSyncNow}
                      className="crystal-btn-primary rounded-xl px-4 py-2 min-h-11 text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                    >
                      <RefreshCw className={`w-3.5 h-3.5 ${isSyncing ? 'animate-spin' : ''}`} />
                      <span>{isSyncing ? 'กำลังซิงค์ Drive...' : 'ซิงค์ Google Drive ทันที'}</span>
                    </button>
                    <button
                      type="button"
                      disabled={isGoogleAuthBusy || isSyncing}
                      onClick={onGoogleSignOut}
                      className="crystal-btn-ghost rounded-xl px-3.5 py-2 min-h-11 text-xs font-medium inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                    >
                      <LogOut className="w-3.5 h-3.5" />
                      <span>ออกจากระบบ</span>
                    </button>
                  </div>
                </div>
              ) : (
                <div className="space-y-2.5">
                  <p className="text-[11px] text-slate-600 dark:text-slate-300 leading-relaxed">
                    เข้าสู่ระบบด้วย Gmail ครั้งเดียวเพื่อดึงสมุดงาน{' '}
                    <span className="font-mono text-sky-300">{workbookName}</span>{' '}
                    และค่าตั้งเดิมจาก Google Drive กลับมาทันทีโดยไม่ต้องวาง Apps Script URL
                  </p>
                  <div>
                    <label className="block text-[11px] text-slate-400 mb-1">
                      Google OAuth Web Client ID (อ่านจาก carhub-local.json อัตโนมัติได้)
                    </label>
                    <input
                      type="text"
                      value={googleClientIdInput}
                      onChange={(e) => {
                        setGoogleClientIdInput(e.target.value);
                        setStoredGoogleClientId(e.target.value);
                      }}
                      placeholder="xxxxxxxxxxxx-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx.apps.googleusercontent.com"
                      className="crystal-input rounded-xl px-3 py-2 text-xs w-full font-mono"
                    />
                  </div>
                  <div className="text-[10px] text-slate-400 leading-relaxed">
                    Redirect URI สำหรับ Electron:{' '}
                    <span className="font-mono text-sky-300 select-all">{CARHUB_ELECTRON_REDIRECT_URI}</span>
                  </div>
                  <button
                    type="button"
                    disabled={isGoogleAuthBusy || isSyncing}
                    onClick={() => onGoogleSignIn(googleClientIdInput)}
                    className="crystal-btn-primary rounded-xl px-4 py-2.5 min-h-11 text-xs font-semibold inline-flex items-center gap-2 cursor-pointer disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                  >
                    {isGoogleAuthBusy ? (
                      <Loader2 className="w-3.5 h-3.5 animate-spin" />
                    ) : (
                      <LogIn className="w-3.5 h-3.5" />
                    )}
                    <span>
                      {isGoogleAuthBusy
                        ? 'กำลังเปิดเบราว์เซอร์เข้าสู่ระบบ Gmail...'
                        : 'เข้าสู่ระบบด้วย Gmail & กู้คืนจาก Drive'}
                    </span>
                  </button>
                </div>
              )}

              {typeof window !== 'undefined' && window.CarHubDesktop?.saveGoogleClientSecret && (
                <div className="pt-2.5 border-t border-slate-200 dark:border-white/10 space-y-1.5">
                  <div className="flex items-center justify-between gap-2 flex-wrap">
                    <span className="text-[11px] font-semibold text-slate-700 dark:text-slate-200">
                      ต่ออายุอัตโนมัติ (PKCE Refresh Token)
                    </span>
                    <span
                      className={`text-[10px] px-2 py-0.5 rounded-full font-semibold ${
                        desktopAuthStatus.hasRefreshToken
                          ? 'bg-emerald-500/20 text-emerald-300 border border-emerald-400/30'
                          : 'bg-slate-100/80 dark:bg-white/5 text-slate-600 dark:text-slate-300 border border-slate-200 dark:border-white/10'
                      }`}
                    >
                      {desktopAuthStatus.hasRefreshToken
                        ? 'เปิดใช้งานแล้ว'
                        : desktopAuthStatus.hasClientSecret
                          ? 'มี Secret แล้ว (ล็อกอินใหม่เพื่อรับ Token)'
                          : 'ยังไม่ตั้งค่า Client Secret'}
                    </span>
                  </div>
                  <div className="flex items-center gap-2">
                    <input
                      type="password"
                      value={googleClientSecretInput}
                      onChange={(e) => setGoogleClientSecretInput(e.target.value)}
                      placeholder="Google Client Secret (เข้ารหัสด้วย DPAPI ในเครื่อง)"
                      className="crystal-input rounded-xl px-3 py-1.5 text-xs flex-1 font-mono"
                    />
                    <button
                      type="button"
                      onClick={() => {
                        void onSaveGoogleClientSecret?.(googleClientSecretInput);
                        setGoogleClientSecretInput('');
                      }}
                      className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs font-semibold shrink-0 cursor-pointer"
                    >
                      บันทึก
                    </button>
                  </div>
                </div>
              )}
            </div>

            {/* Primary 1.5: Gemini AI API Key (Cross-Device Sync Ready) */}
            <div className="space-y-2.5 crystal-well rounded-2xl p-4">
              <div className="flex items-center justify-between gap-2 flex-wrap">
                <div className="flex items-center gap-2 text-xs font-semibold text-amber-300">
                  <KeyRound className="w-4 h-4 shrink-0" />
                  <span>Gemini AI API Key (สแกนใบเสร็จ / กรมธรรม์ / OBD AI)</span>
                </div>
                {getCarHubGeminiApiKey() && (
                  <span className="text-[11px] px-2.5 py-0.5 rounded-full bg-emerald-500/15 text-emerald-300 font-medium">
                    ตั้งค่าแล้ว
                  </span>
                )}
              </div>
              <p className="text-[11px] text-slate-400 leading-relaxed">
                ใช้สำหรับวิเคราะห์โค้ด OBD-II สแกนใบเสร็จซ่อม และอ่านกรมธรรม์ประกันภัย (ซิงค์เข้า Drive <span className="font-mono text-sky-300">carhub-config.json</span> ร่วมกับ Android อัตโนมัติเมื่อซิงค์)
              </p>
              <div className="flex items-center gap-2 flex-wrap">
                <div className="relative flex-1 min-w-[200px]">
                  <input
                    type={showGeminiKey ? 'text' : 'password'}
                    value={geminiKeyInput}
                    onChange={(e) => setGeminiKeyInput(e.target.value)}
                    placeholder="AIza..."
                    className="crystal-input rounded-xl px-3 py-2 pr-9 text-xs w-full font-mono"
                  />
                  <button
                    type="button"
                    aria-label={showGeminiKey ? 'ซ่อน Gemini API Key' : 'แสดง Gemini API Key'}
                    onClick={() => setShowGeminiKey((prev) => !prev)}
                    className="absolute right-2 top-1/2 -translate-y-1/2 text-slate-400 hover:text-slate-900 dark:hover:text-white p-1 cursor-pointer"
                  >
                    {showGeminiKey ? <EyeOff className="w-3.5 h-3.5" /> : <Eye className="w-3.5 h-3.5" />}
                  </button>
                </div>
                <button
                  type="button"
                  onClick={() => {
                    const clean = geminiKeyInput.trim();
                    setCarHubGeminiApiKey(clean);
                    setGeminiKeyInput(clean);
                    onToast(
                      clean
                        ? 'บันทึก Gemini API Key แล้ว (ซิงค์ข้ามเครื่องอัตโนมัติเมื่อกดซิงค์ Drive)'
                        : 'ล้าง Gemini API Key แล้ว',
                      'success'
                    );
                  }}
                  className="crystal-btn-primary rounded-xl px-3.5 py-2 min-h-10 text-xs font-semibold cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                >
                  บันทึก Key
                </button>
                {geminiKeyInput.trim() && (
                  <button
                    type="button"
                    onClick={() => {
                      setCarHubGeminiApiKey('');
                      setGeminiKeyInput('');
                      onToast('ล้าง Gemini API Key แล้ว', 'info');
                    }}
                    className="crystal-btn-ghost rounded-xl px-3 py-2 min-h-10 text-xs font-medium cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                  >
                    ล้าง
                  </button>
                )}
              </div>
            </div>

            {/* Primary 2: GitHub Releases OTA Version Check */}
            <div className="space-y-2.5 crystal-well rounded-2xl p-4">
              <div className="flex items-center justify-between gap-2 flex-wrap">
                <div className="flex items-center gap-2 text-xs font-semibold text-emerald-300">
                  <RefreshCw className={`w-4 h-4 ${checkingOta ? 'animate-spin' : ''}`} />
                  <span className="tabular-nums">
                    อัปเดตแอป OTA (GitHub Releases) &bull; v{CARHUB_DESKTOP_VERSION}
                  </span>
                </div>
                <div className="flex items-center gap-2 flex-wrap">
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
                    className="crystal-btn-ghost rounded-xl px-3.5 py-2 min-h-10 text-xs font-semibold cursor-pointer disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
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
                    className="crystal-btn-primary rounded-xl px-3.5 py-2 min-h-10 text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                  >
                    <ExternalLink className="w-3.5 h-3.5" />
                    <span>เปิด GitHub Release</span>
                  </button>
                </div>
              </div>

              {otaError && <div className="text-xs text-rose-400">{otaError}</div>}

              {otaInfo && (
                <div
                  className={`rounded-xl p-3 text-xs space-y-1 border ${
                    otaInfo.isUpdateAvailable
                      ? 'bg-emerald-500/10 border-emerald-400/30 text-emerald-200'
                      : 'bg-slate-100/80 dark:bg-white/5 border-slate-200 dark:border-white/10 text-slate-600 dark:text-slate-300'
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

            {/* Progressive Disclosure: Google Sheets ID & Apps Script Fallback */}
            <div className="crystal-well rounded-2xl p-4 space-y-3">
              <div className="flex items-center justify-between gap-2 flex-wrap">
                <button
                  type="button"
                  aria-expanded={showAdvancedFallback}
                  onClick={() => setShowAdvancedFallback((prev) => !prev)}
                  className="flex-1 min-h-10 flex items-center justify-between gap-2 text-left cursor-pointer rounded-xl px-1 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                >
                  <span className="flex items-center gap-2 text-xs font-semibold text-sky-200">
                    <Database className="w-4 h-4 shrink-0" />
                    <span>ตั้งค่า URL ขั้นสูง (Apps Script Fallback)</span>
                  </span>
                  <span className="inline-flex items-center gap-1.5 text-[11px] text-slate-400">
                    {hasValidSheetId && (
                      <span className="px-2 py-0.5 rounded-full bg-emerald-500/15 text-emerald-300 font-medium">
                        ผูก Sheet แล้ว
                      </span>
                    )}
                    {showAdvancedFallback ? (
                      <ChevronUp className="w-4 h-4" />
                    ) : (
                      <ChevronDown className="w-4 h-4" />
                    )}
                  </span>
                </button>
              </div>

              {hasValidSheetId && !showAdvancedFallback && (
                <div className="flex items-center gap-2 flex-wrap pt-0.5">
                  <button
                    type="button"
                    onClick={() => {
                      void navigator.clipboard
                        .writeText(spreadsheetId)
                        .then(() =>
                          onToast(
                            'คัดลอก Sheet ID แล้ว (นำไปวางเชื่อม Money Expense Hub ได้ทันที)',
                            'success'
                          )
                        );
                    }}
                    className="crystal-btn-ghost rounded-xl px-3 py-1.5 min-h-9 text-xs font-medium inline-flex items-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                  >
                    <Copy className="w-3.5 h-3.5" />
                    <span>คัดลอก Sheet ID เชื่อม Hub</span>
                  </button>
                  <button
                    type="button"
                    onClick={() =>
                      window.open(
                        `https://docs.google.com/spreadsheets/d/${spreadsheetId}/edit`,
                        '_blank',
                        'noopener,noreferrer'
                      )
                    }
                    className="crystal-btn-ghost rounded-xl px-3 py-1.5 min-h-9 text-xs font-medium inline-flex items-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                  >
                    <ExternalLink className="w-3.5 h-3.5" />
                    <span>เปิด Google Sheet</span>
                  </button>
                </div>
              )}

              {showAdvancedFallback && (
                <div className="space-y-3 pt-1 border-t border-slate-200 dark:border-white/10">
                  <div>
                    <label className="block text-[11px] text-slate-400 mb-1">
                      Google Spreadsheet ID หรือ URL ({GOOGLE_DRIVE_FOLDER}{workbookName})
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
                          onToast(
                            'ตรวจพบลิงก์ Apps Script — ย้ายไปช่อง Apps Script URL ให้อัตโนมัติแล้ว',
                            'info'
                          );
                          return;
                        }
                        setSheetInput(v);
                      }}
                      placeholder={DEFAULT_SPREADSHEET_ID}
                      className="crystal-input rounded-xl px-3 py-2 text-xs w-full font-mono"
                    />
                  </div>
                  <div>
                    <label className="block text-[11px] text-slate-400 mb-1">
                      Apps Script Web App URL (GAS Fallback)
                    </label>
                    <input
                      type="text"
                      value={gasInput}
                      onChange={(e) => setGasInput(e.target.value)}
                      placeholder={DEFAULT_GAS_URL}
                      className="crystal-input rounded-xl px-3 py-2 text-xs w-full font-mono"
                    />
                  </div>
                  <div className="flex items-center justify-between pt-1 gap-2 flex-wrap">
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
                      className="crystal-btn-ghost rounded-xl px-3.5 py-2 min-h-10 text-xs font-medium inline-flex items-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                    >
                      <Copy className="w-3.5 h-3.5" />
                      <span>คัดลอกโค้ด Apps Script</span>
                    </button>
                    <button
                      type="button"
                      disabled={isSubmitting || isSyncing}
                      onClick={() => void handleSaveFallbackSync()}
                      className="crystal-btn-primary rounded-xl px-4 py-2 min-h-10 text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer disabled:opacity-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                    >
                      {(isSubmitting || isSyncing) && (
                        <Loader2 className="w-3.5 h-3.5 animate-spin" />
                      )}
                      <span>
                        {isSubmitting || isSyncing ? 'กำลังบันทึกและซิงค์...' : 'บันทึก & ซิงค์ 2 ทาง'}
                      </span>
                    </button>
                  </div>
                </div>
              )}
            </div>
          </div>
        ) : (
          <div className="space-y-4">
            {/* Yearly Rollover & Year Switcher */}
            <div className="space-y-3 crystal-well rounded-2xl p-4">
              <div className="flex items-center gap-2 text-xs font-semibold text-amber-200">
                <CalendarPlus className="w-4 h-4" />
                <span className="tabular-nums">
                  สมุดงานประจำปี &amp; ข้ามปีอัตโนมัติ ({dataset.activeYear}_CarHub → {rolloverTargetYear}_CarHub)
                </span>
              </div>
              <div className="flex items-center justify-between gap-2 flex-wrap">
                <div className="flex items-center gap-1.5 text-xs flex-wrap">
                  <span className="text-slate-400">สลับปีสมุดงาน:</span>
                  {availableYears.map((yr) => (
                    <button
                      key={yr}
                      type="button"
                      aria-selected={yr === dataset.activeYear}
                      onClick={() => onSwitchYear(yr)}
                      className={`px-3 py-1.5 min-h-9 rounded-xl text-xs font-semibold tabular-nums cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500 ${
                        yr === dataset.activeYear
                          ? 'bg-emerald-600 text-white shadow-sm'
                          : 'bg-slate-100/80 dark:bg-white/5 text-slate-600 dark:text-slate-300 hover:bg-slate-200/70 dark:hover:bg-white/10'
                      }`}
                    >
                      {yr}
                    </button>
                  ))}
                </div>

                <div className="flex items-center gap-2">
                  <input
                    type="number"
                    aria-label="ปีที่ต้องการยกยอด"
                    value={rolloverTargetYear}
                    onChange={(e) => setRolloverTargetYear(Number(e.target.value))}
                    className="crystal-input rounded-xl px-2.5 py-1.5 min-h-9 text-xs w-20 tabular-nums"
                  />
                  <button
                    type="button"
                    onClick={() => onTriggerRollover(rolloverTargetYear)}
                    className="crystal-btn-ghost rounded-xl px-3.5 py-2 min-h-9 text-xs font-semibold text-amber-200 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                  >
                    ยกยอดขึ้นปี {rolloverTargetYear}
                  </button>
                </div>
              </div>
            </div>

            {/* Fuelio CSV Import & 12-Tab Exports */}
            <div className="space-y-2.5 crystal-well rounded-2xl p-4">
              <div className="flex items-center justify-between gap-2 flex-wrap">
                <div className="text-xs font-semibold text-slate-700 dark:text-slate-200">
                  นำเข้า Fuelio CSV &amp; ส่งออกข้อมูล 12 แท็บ (Excel / Money Hub)
                </div>
                {onOpenFuelioImport && (
                  <button
                    type="button"
                    onClick={() => {
                      onClose();
                      onOpenFuelioImport();
                    }}
                    className="crystal-btn-primary rounded-xl px-3.5 py-1.5 min-h-9 text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                  >
                    <FileSpreadsheet className="w-3.5 h-3.5" />
                    <span>นำเข้า Fuelio CSV</span>
                  </button>
                )}
              </div>
              <div className="grid grid-cols-2 sm:grid-cols-3 gap-2 pt-1">
                <button
                  type="button"
                  onClick={handleExportXlsx}
                  className="crystal-btn-ghost rounded-xl px-3 py-2.5 min-h-10 text-xs flex items-center justify-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                >
                  <FileSpreadsheet className="w-3.5 h-3.5 text-emerald-300" />
                  <span>Excel (.xlsx)</span>
                </button>
                <button
                  type="button"
                  onClick={handleExportXml}
                  className="crystal-btn-ghost rounded-xl px-3 py-2.5 min-h-10 text-xs flex items-center justify-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                >
                  <FileSpreadsheet className="w-3.5 h-3.5 text-sky-300" />
                  <span>Excel (.xml)</span>
                </button>
                <button
                  type="button"
                  onClick={handleExportCsv}
                  className="crystal-btn-ghost rounded-xl px-3 py-2.5 min-h-10 text-xs flex items-center justify-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                >
                  <FileText className="w-3.5 h-3.5 text-amber-300" />
                  <span>Multi-Tab CSV</span>
                </button>
                <button
                  type="button"
                  onClick={handleExportJson}
                  className="crystal-btn-ghost rounded-xl px-3 py-2.5 min-h-10 text-xs flex items-center justify-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                >
                  <HardDriveDownload className="w-3.5 h-3.5 text-violet-300" />
                  <span>JSON Backup</span>
                </button>
                <button
                  type="button"
                  onClick={handleExportHubOutbox}
                  className="crystal-btn-ghost rounded-xl px-3 py-2.5 min-h-10 text-xs col-span-2 flex items-center justify-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-emerald-500"
                >
                  <Share2 className="w-3.5 h-3.5 text-sky-300" />
                  <span>Export HUB_OUTBOX &amp; OBLIGATIONS</span>
                </button>
              </div>
            </div>

            {/* Safe Demo Data Reset Zone */}
            <div className="crystal-well rounded-2xl p-4 border border-rose-500/20 flex items-center justify-between gap-3 flex-wrap">
              <div>
                <div className="text-xs font-semibold text-slate-700 dark:text-slate-200">จัดการข้อมูลตัวอย่าง (Demo Data)</div>
                <p className="text-[11px] text-slate-400">
                  รีเซ็ตข้อมูลในเครื่องกลับเป็นชุดตัวอย่างเริ่มต้น (ไม่กระทบไฟล์บน Google Drive จนกว่าจะกดซิงค์)
                </p>
              </div>
              {confirmResetDemo ? (
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => setConfirmResetDemo(false)}
                    className="crystal-btn-ghost rounded-xl px-3 py-1.5 min-h-9 text-xs cursor-pointer"
                  >
                    ยกเลิก
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      onResetDemoData();
                      setConfirmResetDemo(false);
                    }}
                    className="rounded-xl px-3.5 py-1.5 min-h-9 text-xs font-semibold bg-rose-600 hover:bg-rose-700 text-white cursor-pointer"
                  >
                    ยืนยันรีเซ็ตข้อมูล Dummy
                  </button>
                </div>
              ) : (
                <button
                  type="button"
                  onClick={() => setConfirmResetDemo(true)}
                  className="crystal-btn-ghost rounded-xl px-3.5 py-2 min-h-9 text-xs font-medium text-rose-400 inline-flex items-center gap-1.5 cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-rose-500"
                >
                  <RotateCcw className="w-3.5 h-3.5" />
                  <span>รีเซ็ตข้อมูล Dummy</span>
                </button>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
