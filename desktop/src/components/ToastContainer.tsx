import type { ToastItem } from '../types/carhub';

interface ToastContainerProps {
  toasts: ToastItem[];
}

const TOAST_STYLE: Record<ToastItem['type'], string> = {
  success: 'border-emerald-400/40 text-emerald-200',
  error: 'border-rose-400/45 text-rose-200',
  info: 'border-sky-400/40 text-sky-100',
};

const DOT_STYLE: Record<ToastItem['type'], string> = {
  success: 'bg-emerald-400',
  error: 'bg-rose-400',
  info: 'bg-sky-400',
};

export function ToastContainer({ toasts }: ToastContainerProps) {
  return (
    <div className="fixed bottom-5 right-5 z-[100] flex flex-col gap-2.5 max-w-sm w-[calc(100%-2.5rem)] pointer-events-none">
      {toasts.map((t) => (
        <div
          key={t.id}
          className={`pointer-events-auto crystal-card rounded-2xl px-4 py-3 text-xs font-medium flex items-center gap-2.5 border ${TOAST_STYLE[t.type]}`}
        >
          <span className={`w-2 h-2 rounded-full shrink-0 ${DOT_STYLE[t.type]}`} />
          <span className="leading-snug">{t.message}</span>
        </div>
      ))}
    </div>
  );
}
