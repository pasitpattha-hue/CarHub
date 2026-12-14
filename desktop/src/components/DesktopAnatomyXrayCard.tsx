import { useMemo, useState } from 'react';
import { evaluateScheduleStatus } from '../engines/maintenanceForecast';
import type { MaintenanceLog, MaintenanceSchedule, Vehicle } from '../types/carhub';
import { formatKm, formatThb } from '../utils/formatters';

type SubsystemKey = 'all' | 'engine' | 'ac' | 'chassis';

export interface DesktopAnatomyNode {
  id: string;
  title: string;
  subsystem: Exclude<SubsystemKey, 'all'>;
  x: number;
  y: number;
  wearPct: number;
  tier: 'green' | 'yellow' | 'red';
  isPeriodic: boolean;
  lastDate: string;
  lastOdo: number;
  cost: number;
  summary: string;
}

export function resolveDesktopWearTier(wearPct: number): {
  tier: 'green' | 'yellow' | 'red';
  hex: string;
  labelTh: string;
} {
  if (wearPct <= 35) {
    return { tier: 'green', hex: '#22c55e', labelTh: '0–35% เพิ่งเปลี่ยน' };
  }
  if (wearPct <= 70) {
    return { tier: 'yellow', hex: '#f59e0b', labelTh: '36–70% ผ่านครึ่งอายุ' };
  }
  return { tier: 'red', hex: '#ef4444', labelTh: '71–100%+ ใกล้ถึง/เกินกำหนด' };
}

function classifySubsystem(title: string): Exclude<SubsystemKey, 'all'> {
  const hay = title.toLowerCase();
  if (
    ['แอร์', 'blower', 'พัดลม', 'คอยล์เย็น', 'คอยเย็น', 'evap', 'ต้านทาน', 'resistor', 'cabin', 'กรองแอร์'].some((k) =>
      hay.includes(k)
    )
  ) {
    return 'ac';
  }
  if (
    ['เบรก', 'เบรค', 'brake', 'ปีกนก', 'โช้ค', 'โช๊ค', 'shock', 'strut', 'ฝาท้าย', 'ยาง', 'tire', 'psi', 'ช่วงล่าง', 'บูช'].some(
      (k) => hay.includes(k)
    )
  ) {
    return 'chassis';
  }
  return 'engine';
}

interface DesktopAnatomyXrayCardProps {
  vehicle: Vehicle;
  schedules: MaintenanceSchedule[];
  logs: MaintenanceLog[];
  liveOdoKm: number;
  totalSpentBaht: number;
  compact?: boolean;
  onOpenMaintenance?: () => void;
}

export function DesktopAnatomyXrayCard({
  vehicle,
  schedules,
  logs,
  liveOdoKm,
  totalSpentBaht,
  compact = false,
  onOpenMaintenance,
}: DesktopAnatomyXrayCardProps) {
  const asOfDate = new Date().toISOString().slice(0, 10);
  const [zone, setZone] = useState<SubsystemKey>('all');

  const nodes = useMemo<DesktopAnatomyNode[]>(() => {
    const vScheds = schedules.filter(
      (s) => s.vehicleId === vehicle.vehicleId && s.active && s.category !== 'care_cleaning'
    );
    const vLogs = logs.filter(
      (l) => l.vehicleId === vehicle.vehicleId && l.category !== 'care_cleaning'
    );

    const engineSlots = [
      [112, 104],
      [146, 86],
      [168, 122],
      [92, 126],
      [138, 134],
    ];
    const acSlots = [
      [226, 88],
      [252, 110],
      [210, 118],
      [266, 86],
    ];
    const chassisSlots = [
      [142, 162],
      [182, 164],
      [414, 158],
      [464, 116],
      [352, 162],
    ];
    let eIdx = 0;
    let aIdx = 0;
    let cIdx = 0;

    const pickSlot = (sub: Exclude<SubsystemKey, 'all'>): [number, number] => {
      if (sub === 'engine') return engineSlots[eIdx++ % engineSlots.length] as [number, number];
      if (sub === 'ac') return acSlots[aIdx++ % acSlots.length] as [number, number];
      return chassisSlots[cIdx++ % chassisSlots.length] as [number, number];
    };

    const list: DesktopAnatomyNode[] = [];
    const seen = new Set<string>();

    for (const s of vScheds) {
      const st = evaluateScheduleStatus(s, liveOdoKm, asOfDate, vLogs);
      const wearPct = Math.max(0, Math.round(st.progressPct));
      const tierInfo = resolveDesktopWearTier(wearPct);
      const sub = classifySubsystem(s.title);
      const [x, y] = pickSlot(sub);
      const isPeriodic =
        s.category === 'pm_scheduled' ||
        ['oil', 'น้ำมันเครื่อง', 'brake', 'เบรก', 'เบรค', 'เกียร์', 'transmission', 'หล่อเย็น', 'coolant', 'กรอง', 'filter'].some(
          (k) => s.title.toLowerCase().includes(k)
        );
      seen.add(s.title.trim().toLowerCase());
      list.push({
        id: `s_${s.scheduleId}`,
        title: s.title,
        subsystem: sub,
        x,
        y,
        wearPct,
        tier: tierInfo.tier,
        isPeriodic,
        lastDate: s.lastDoneDate || '-',
        lastOdo: s.lastDoneOdo,
        cost: st.estimatedCost,
        summary: [
          st.remainingKm !== null
            ? st.remainingKm <= 0
              ? `เกิน ${Math.abs(Math.round(st.remainingKm)).toLocaleString()} กม.`
              : `เหลือ ${Math.round(st.remainingKm).toLocaleString()} กม.`
            : '',
          st.remainingDays !== null
            ? st.remainingDays <= 0
              ? `เกิน ${Math.abs(st.remainingDays)} วัน`
              : `เหลือ ${st.remainingDays} วัน`
            : '',
        ]
          .filter(Boolean)
          .join(' • ') || 'ติดตามตามรอบ',
      });
    }

    const grouped = new Map<string, MaintenanceLog>();
    for (const l of vLogs) {
      const key = l.title.trim().toLowerCase();
      if (seen.has(key)) continue;
      const prev = grouped.get(key);
      if (!prev || l.date >= prev.date) grouped.set(key, l);
    }

    for (const l of grouped.values()) {
      const sub = classifySubsystem(l.title);
      const [x, y] = pickSlot(sub);
      list.push({
        id: `l_${l.maintenanceId}`,
        title: l.title,
        subsystem: sub,
        x,
        y,
        wearPct: 16,
        tier: 'green',
        isPeriodic: false,
        lastDate: l.date,
        lastOdo: l.odoKm,
        cost: l.totalCost,
        summary: 'ประวัติซ่อมตามอาการ (ไม่สร้างเงางบรบกวนอนาคต)',
      });
    }

    return list.sort((a, b) => b.wearPct - a.wearPct);
  }, [schedules, logs, vehicle.vehicleId, liveOdoKm, asOfDate]);

  const visible = useMemo(
    () => (zone === 'all' ? nodes : nodes.filter((n) => n.subsystem === zone)),
    [nodes, zone]
  );
  const [selectedId, setSelectedId] = useState<string>('');
  const selected = visible.find((n) => n.id === selectedId) || visible[0];
  const selTier = selected ? resolveDesktopWearTier(selected.wearPct) : null;

  return (
    <section className="crystal-card rounded-2xl p-5 space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h3 className="text-sm font-bold text-slate-900 dark:text-white">
            X-Ray แผนภาพสุขภาพชิ้นส่วน &amp; ประวัติที่บำรุงไปแล้ว ({nodes.length} รายการ)
          </h3>
          <p className="text-xs text-slate-500 dark:text-slate-400">
            0–35% สีเขียว (เพิ่งเปลี่ยน) &bull; 36–70% สีเหลือง (ครึ่งอายุ) &bull; 71–100%+ สีแดง (ใกล้ถึง/เกินกำหนด ตามระยะทางหรือเวลา)
          </p>
        </div>
        <div className="flex items-center gap-3">
          <span className="text-xs font-bold text-emerald-600 dark:text-emerald-400 tabular-nums">
            เงินที่ลงคันนี้รวม {formatThb(totalSpentBaht)}
          </span>
          {onOpenMaintenance && (
            <button
              type="button"
              onClick={onOpenMaintenance}
              className="px-3 py-1.5 rounded-xl text-xs font-semibold bg-emerald-500/15 text-emerald-600 dark:text-emerald-300 border border-emerald-500/30 hover:bg-emerald-500/25 cursor-pointer"
            >
              จัดการซ่อมบำรุง
            </button>
          )}
        </div>
      </div>

      {!compact && (
        <div className="flex flex-wrap gap-2">
          {(
            [
              ['all', `ทั้งคัน (${nodes.length})`],
              ['engine', `ห้องเครื่อง & ของเหลว (${nodes.filter((n) => n.subsystem === 'engine').length})`],
              ['ac', `ระบบแอร์ (${nodes.filter((n) => n.subsystem === 'ac').length})`],
              ['chassis', `ช่วงล่าง • เบรก • โช้ค (${nodes.filter((n) => n.subsystem === 'chassis').length})`],
            ] as const
          ).map(([k, lbl]) => (
            <button
              key={k}
              type="button"
              onClick={() => setZone(k)}
              className={`px-3 py-1.5 rounded-xl text-xs font-semibold border transition-colors cursor-pointer ${
                zone === k
                  ? 'bg-sky-500/15 text-sky-600 dark:text-sky-300 border-sky-500/40'
                  : 'bg-slate-100 dark:bg-slate-900/70 text-slate-600 dark:text-slate-300 border-slate-200 dark:border-white/10'
              }`}
            >
              {lbl}
            </button>
          ))}
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 items-center">
        <div className="lg:col-span-7 rounded-2xl bg-[#0b101a] border border-white/10 p-3">
          <svg viewBox="0 0 560 220" className="w-full h-48 block">
            <g stroke="rgba(203,213,225,0.58)" fill="none" strokeWidth="1.9">
              <path
                d="M52 154 L80 102 L182 62 L362 60 L456 98 L498 118 L502 158 L48 158 Z"
                fill="rgba(30,41,59,0.46)"
              />
              <rect
                x="80"
                y="90"
                width="102"
                height="52"
                rx="8"
                stroke={zone === 'engine' ? '#38bdf8' : 'rgba(56,189,248,0.48)'}
                strokeDasharray="4 3"
              />
              <rect
                x="196"
                y="78"
                width="82"
                height="50"
                rx="8"
                stroke={zone === 'ac' ? '#c084fc' : 'rgba(192,132,252,0.48)'}
                strokeDasharray="4 3"
              />
              <line x1="136" y1="160" x2="424" y2="160" stroke="rgba(203,213,225,0.55)" strokeWidth="2.5" />
              <circle cx="138" cy="160" r="28" fill="#0b101a" stroke="rgba(203,213,225,0.68)" strokeWidth="3" />
              <circle cx="422" cy="160" r="28" fill="#0b101a" stroke="rgba(203,213,225,0.68)" strokeWidth="3" />
            </g>
            <text x="84" y="83" fill="#e2e8f0" fontSize="11" fontWeight="600">
              ห้องเครื่อง
            </text>
            <text x="200" y="71" fill="#e2e8f0" fontSize="11" fontWeight="600">
              ตู้แอร์ / Blower
            </text>
            <text x="386" y="116" fill="#e2e8f0" fontSize="11" fontWeight="600">
              โช้ค / ช่วงล่าง
            </text>

            {visible.map((n) => {
              const info = resolveDesktopWearTier(n.wearPct);
              const isSel = selected?.id === n.id;
              return (
                <g
                  key={n.id}
                  onClick={() => setSelectedId(n.id)}
                  style={{ cursor: 'pointer' }}
                >
                  {isSel && (
                    <circle
                      cx={n.x}
                      cy={n.y}
                      r="16"
                      fill="none"
                      stroke={info.hex}
                      strokeWidth="2"
                      strokeDasharray="3 3"
                    />
                  )}
                  <circle
                    cx={n.x}
                    cy={n.y}
                    r={isSel ? 9 : 7}
                    fill={info.hex}
                    stroke="#0b101a"
                    strokeWidth="2"
                  />
                </g>
              );
            })}
          </svg>
        </div>

        <div className="lg:col-span-5 space-y-2.5">
          {selected && selTier ? (
            <div className="rounded-xl p-3.5 bg-slate-100/80 dark:bg-white/[0.04] border border-slate-200 dark:border-white/10 space-y-2.5">
              <div className="flex items-start justify-between gap-2">
                <div>
                  <div className="text-sm font-bold text-slate-900 dark:text-white">{selected.title}</div>
                  <div className="text-xs font-semibold" style={{ color: selTier.hex }}>
                    ● ใช้ไป {selected.wearPct}% ({selTier.labelTh})
                  </div>
                </div>
                {selected.cost > 0 && (
                  <span className="text-xs font-bold px-2 py-1 rounded-lg bg-slate-200 dark:bg-black/40 tabular-nums">
                    {formatThb(selected.cost)}
                  </span>
                )}
              </div>

              <div className="grid grid-cols-10 gap-1">
                {Array.from({ length: 10 }).map((_, idx) => {
                  const activeBars = Math.max(1, Math.min(10, Math.round(selected.wearPct / 10)));
                  return (
                    <span
                      key={idx}
                      className="h-1.5 rounded-sm"
                      style={{
                        backgroundColor: idx < activeBars ? selTier.hex : 'rgba(148,163,184,0.22)',
                      }}
                    />
                  );
                })}
              </div>

              <div className="text-[11px] text-slate-600 dark:text-slate-300 grid grid-cols-2 gap-1 tabular-nums">
                <span>ทำล่าสุด: {selected.lastDate}</span>
                <span>ที่ไมล์: {formatKm(selected.lastOdo)}</span>
              </div>
              <div className="text-[11px] text-slate-500 dark:text-slate-400">
                {selected.summary} &bull;{' '}
                <strong className="text-sky-600 dark:text-sky-300">
                  {selected.isPeriodic ? 'อะไหล่ตามรอบ (มีเงาแจ้งเตือน)' : 'ซ่อมตามอาการ (ไม่มีเงากวน)'}
                </strong>
              </div>
            </div>
          ) : (
            <p className="text-xs text-slate-400">ยังไม่มีรายการซ่อมบำรุงในหมวดนี้</p>
          )}

          <div className="max-h-32 overflow-y-auto space-y-1 pr-1">
            {visible.slice(0, 8).map((n) => {
              const info = resolveDesktopWearTier(n.wearPct);
              return (
                <button
                  key={n.id}
                  type="button"
                  onClick={() => setSelectedId(n.id)}
                  className={`w-full flex items-center justify-between px-2.5 py-1.5 rounded-lg text-xs border cursor-pointer ${
                    selected?.id === n.id
                      ? 'bg-sky-500/15 border-sky-500/40 text-slate-900 dark:text-white font-semibold'
                      : 'bg-transparent border-slate-200/70 dark:border-white/5 text-slate-600 dark:text-slate-300'
                  }`}
                >
                  <span className="truncate">{n.title}</span>
                  <span className="tabular-nums font-bold ml-2" style={{ color: info.hex }}>
                    {n.wearPct}%
                  </span>
                </button>
              );
            })}
          </div>
        </div>
      </div>
    </section>
  );
}
