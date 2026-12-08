import { snapTickHalf, ticksToLiters } from '../engines/fuelConsumption';

interface FuelTickGaugeBarProps {
  label: string;
  ticks: number;
  totalTicks: number;
  capacityLiters: number;
  unitLabel?: string;
  interactive?: boolean;
  onChange?: (nextTicks: number) => void;
}

export function FuelTickGaugeBar({
  label,
  ticks,
  totalTicks,
  capacityLiters,
  unitLabel = 'L',
  interactive = false,
  onChange,
}: FuelTickGaugeBarProps) {
  const safeTotal = totalTicks > 0 ? totalTicks : 8;
  const snapped = snapTickHalf(ticks, safeTotal);
  const pct = Math.round((snapped / safeTotal) * 100);
  const estUnits = ticksToLiters(snapped, capacityLiters, safeTotal);

  const segments = Array.from({ length: safeTotal }, (_, i) => i + 1);

  return (
    <div className="space-y-1.5">
      <div className="flex items-center justify-between text-xs">
        <span className="text-slate-300 font-medium">{label}</span>
        <span className="tabular-nums text-sky-300 font-semibold">
          {snapped} / {safeTotal} ขีด ({pct}%)
          {capacityLiters > 0 ? ` • ~${estUnits} ${unitLabel}` : ''}
        </span>
      </div>

      <div className="grid gap-1" style={{ gridTemplateColumns: `repeat(${safeTotal}, minmax(0, 1fr))` }}>
        {segments.map((seg) => {
          const isFullSeg = snapped >= seg;
          const isHalfSeg = !isFullSeg && snapped >= seg - 0.5;
          const colorClass =
            pct <= 20
              ? 'from-rose-500 to-rose-400'
              : pct <= 45
                ? 'from-amber-400 to-amber-300'
                : 'from-sky-400 to-emerald-400';

          return (
            <button
              key={seg}
              type="button"
              disabled={!interactive}
              onClick={() => {
                if (!interactive || !onChange) return;
                // Clicking same full segment toggles to half-step (.5) for intuitive 0.5 granularity
                if (snapped === seg) {
                  onChange(seg - 0.5);
                } else {
                  onChange(seg);
                }
              }}
              title={interactive ? `คลิกเพื่อตั้งค่า ${seg} หรือ ${seg - 0.5} ขีด` : `${snapped}/${safeTotal}`}
              className={`relative h-3.5 rounded-md overflow-hidden border border-white/10 bg-slate-900/80 ${
                interactive ? 'cursor-pointer hover:border-sky-300/60' : 'cursor-default'
              }`}
            >
              {isFullSeg && <span className={`absolute inset-0 bg-gradient-to-r ${colorClass}`} />}
              {isHalfSeg && (
                <span className={`absolute inset-y-0 left-0 w-1/2 bg-gradient-to-r ${colorClass}`} />
              )}
            </button>
          );
        })}
      </div>

      {interactive && onChange && (
        <div className="flex items-center gap-2 pt-0.5">
          <input
            type="range"
            min={0}
            max={safeTotal}
            step={0.5}
            value={snapped}
            onChange={(e) => onChange(Number(e.target.value))}
            className="w-full accent-sky-400 h-1.5 bg-slate-800 rounded-lg cursor-pointer"
          />
          <span className="text-[11px] text-slate-400 shrink-0 tabular-nums">0.5 step</span>
        </div>
      )}
    </div>
  );
}
