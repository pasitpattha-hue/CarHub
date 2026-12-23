import { useEffect, useRef, useState } from 'react';
import { ChevronDown, ExternalLink } from 'lucide-react';

export type PersonalOsAppId = 'money_expense' | 'health_hub' | 'car_hub' | 'condo_pop';

interface PersonalOsAppMeta {
  id: PersonalOsAppId;
  shortLabel: string;
  name: string;
  tagline: string;
  accentHex: string;
  localUrl: string;
  releaseUrl: string;
}

const APPS: PersonalOsAppMeta[] = [
  {
    id: 'money_expense',
    shortLabel: 'Money',
    name: 'Money Expense',
    tagline: 'การเงิน & Hub กลาง',
    accentHex: '#10b981',
    localUrl: 'http://127.0.0.1:4173',
    releaseUrl: 'https://github.com/pasitpattha-hue/Money-Expense/releases/latest',
  },
  {
    id: 'health_hub',
    shortLabel: 'Health',
    name: 'HealthHub',
    tagline: 'สุขภาพ & โภชนาการ',
    accentHex: '#f97316',
    localUrl: 'http://127.0.0.1:4183',
    releaseUrl: 'https://github.com/pasitpattha-hue/HealthHub/releases/latest',
  },
  {
    id: 'car_hub',
    shortLabel: 'Car',
    name: 'CarHub',
    tagline: 'รถ & ซ่อมบำรุง',
    accentHex: '#0ea5e9',
    localUrl: 'http://127.0.0.1:4185',
    releaseUrl: 'https://github.com/pasitpattha-hue/CarHub/releases/latest',
  },
  {
    id: 'condo_pop',
    shortLabel: 'Condo',
    name: 'CondoPop',
    tagline: 'คอนโด & ภาษีเช่า',
    accentHex: '#6366f1',
    localUrl: 'http://127.0.0.1:5173',
    releaseUrl: 'https://github.com/pasitpattha-hue/Condo-Pop/releases/latest',
  },
];

export interface PersonalOsSwitcherProps {
  currentApp: PersonalOsAppId;
}

export function PersonalOsSwitcher({ currentApp }: PersonalOsSwitcherProps) {
  const [open, setOpen] = useState(false);
  const [hint, setHint] = useState<{ text: string; url?: string } | null>(null);
  const rootRef = useRef<HTMLDivElement | null>(null);
  const active = APPS.find((a) => a.id === currentApp) || APPS[2];

  useEffect(() => {
    if (!open) return;
    const onDocClick = (e: MouseEvent) => {
      if (rootRef.current && !rootRef.current.contains(e.target as Node)) {
        setOpen(false);
      }
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setOpen(false);
      }
    };
    document.addEventListener('mousedown', onDocClick);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('mousedown', onDocClick);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [open]);

  const handleLaunch = async (appMeta: PersonalOsAppMeta) => {
    if (appMeta.id === currentApp) {
      setOpen(false);
      setHint(null);
      return;
    }
    const launcher = window.CarHubDesktop?.launchPersonalOsApp;
    if (launcher) {
      try {
        const res = await launcher(appMeta.id);
        if (res.ok) {
          setOpen(false);
          setHint(null);
          return;
        }
        setHint({
          text: res.message || `ยังไม่พบ ${appMeta.name} ในเครื่อง`,
          url: res.releaseUrl || appMeta.releaseUrl,
        });
        return;
      } catch {
        setHint({
          text: `เปิด ${appMeta.name} ไม่สำเร็จ`,
          url: appMeta.releaseUrl,
        });
        return;
      }
    }
    window.open(appMeta.localUrl, '_blank', 'noopener,noreferrer');
    setOpen(false);
  };

  return (
    <div ref={rootRef} className="relative">
      <button
        type="button"
        onClick={() => {
          setOpen((v) => !v);
          setHint(null);
        }}
        aria-haspopup="menu"
        aria-expanded={open}
        aria-label="สลับแอปใน Personal OS"
        className="inline-flex items-center gap-1.5 h-9 px-2.5 rounded-xl text-xs font-semibold bg-slate-100 dark:bg-slate-800 text-slate-700 dark:text-slate-200 hover:bg-slate-200 dark:hover:bg-slate-700 border border-slate-200 dark:border-slate-700 transition-colors cursor-pointer"
      >
        <span className="inline-flex items-center gap-0.5" aria-hidden="true">
          {APPS.map((a) => (
            <span
              key={a.id}
              className="w-1.5 h-1.5 rounded-full"
              style={{
                backgroundColor: a.accentHex,
                opacity: a.id === currentApp ? 1 : 0.45,
              }}
            />
          ))}
        </span>
        <span className="hidden sm:inline">{active.shortLabel}</span>
        <ChevronDown className="w-3.5 h-3.5 opacity-70" />
      </button>

      {open && (
        <div
          role="menu"
          aria-label="Personal OS Apps"
          className="absolute right-0 mt-2 w-64 rounded-2xl bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 shadow-xl p-2 z-50 space-y-1"
        >
          <div className="px-2.5 py-1 text-[10px] font-bold uppercase tracking-wider text-slate-400">
            Personal OS Plugins
          </div>
          {APPS.map((appMeta) => {
            const isCurrent = appMeta.id === currentApp;
            return (
              <button
                key={appMeta.id}
                type="button"
                role="menuitem"
                onClick={() => void handleLaunch(appMeta)}
                className={`w-full flex items-center justify-between gap-2 px-2.5 py-2 rounded-xl text-left text-xs transition-colors cursor-pointer ${
                  isCurrent
                    ? 'bg-slate-100 dark:bg-slate-800 text-slate-900 dark:text-white font-semibold'
                    : 'hover:bg-slate-50 dark:hover:bg-slate-800/70 text-slate-700 dark:text-slate-200'
                }`}
              >
                <span className="flex items-center gap-2.5 min-w-0">
                  <span
                    className="w-2.5 h-2.5 rounded-full shrink-0"
                    style={{ backgroundColor: appMeta.accentHex }}
                  />
                  <span className="min-w-0">
                    <span className="block font-semibold truncate">{appMeta.name}</span>
                    <span className="block text-[10px] text-slate-500 dark:text-slate-400 truncate">
                      {appMeta.tagline}
                    </span>
                  </span>
                </span>
                {isCurrent ? (
                  <span className="text-[10px] px-1.5 py-0.5 rounded-full bg-sky-50 dark:bg-sky-950/60 text-sky-700 dark:text-sky-300 font-semibold shrink-0">
                    ใช้งานอยู่
                  </span>
                ) : (
                  <ExternalLink className="w-3 h-3 text-slate-400 shrink-0" />
                )}
              </button>
            );
          })}
          {hint && (
            <div className="mt-1 px-2.5 py-2 rounded-xl bg-amber-50 dark:bg-amber-950/40 border border-amber-200 dark:border-amber-800 text-[11px] text-amber-800 dark:text-amber-200 space-y-1">
              <p className="leading-snug">{hint.text}</p>
              {hint.url && (
                <a
                  href={hint.url}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="inline-flex items-center gap-1 font-semibold underline"
                >
                  เปิดหน้าดาวน์โหลด
                  <ExternalLink className="w-3 h-3" />
                </a>
              )}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
