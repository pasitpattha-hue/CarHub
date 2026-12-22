import React, { useEffect, useState } from 'react';
import { motion, useMotionValue, useSpring } from 'motion/react';

export const BENTO_SPRING = {
  type: 'spring' as const,
  stiffness: 380,
  damping: 30,
  mass: 0.9,
};

function readPrefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return false;
  }
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  return Boolean(mq?.matches);
}

function useSafeReducedMotion(): boolean {
  const [reduced, setReduced] = useState<boolean>(() => readPrefersReducedMotion());

  useEffect(() => {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return;
    const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
    if (!mq) return;
    setReduced(Boolean(mq.matches));
    const onChange = (event: MediaQueryListEvent) => setReduced(Boolean(event.matches));
    if (typeof mq.addEventListener === 'function') {
      mq.addEventListener('change', onChange);
      return () => mq.removeEventListener('change', onChange);
    }
    return undefined;
  }, []);

  return reduced;
}

export interface AnimatedNumberProps {
  value: number;
  format: (n: number) => string;
  className?: string;
}

export const AnimatedNumber: React.FC<AnimatedNumberProps> = ({
  value,
  format,
  className = '',
}) => {
  const prefersReduced = useSafeReducedMotion();
  const safeValue = Number.isFinite(value) ? value : 0;
  const motionVal = useMotionValue(safeValue);
  const springVal = useSpring(motionVal, { stiffness: 220, damping: 28, mass: 0.7 });
  const [display, setDisplay] = useState(() => format(safeValue));

  useEffect(() => {
    motionVal.set(safeValue);
    if (prefersReduced) {
      setDisplay(format(safeValue));
    }
  }, [safeValue, prefersReduced, motionVal, format]);

  useEffect(() => {
    if (prefersReduced) return;
    return springVal.on('change', (latest) => {
      if (Math.abs(latest - safeValue) < 0.01) {
        setDisplay(format(safeValue));
      } else {
        setDisplay(format(latest));
      }
    });
  }, [springVal, safeValue, format, prefersReduced]);

  return <span className={`tabular-nums ${className}`}>{display}</span>;
};

export interface SegmentedProgressBarProps {
  percentage: number;
  segments?: number;
  activeColorClass?: string;
  trackColorClass?: string;
  heightClass?: string;
  className?: string;
  ariaLabel?: string;
}

export const SegmentedProgressBar: React.FC<SegmentedProgressBarProps> = ({
  percentage,
  segments = 10,
  activeColorClass = 'bg-sky-600 dark:bg-sky-400',
  trackColorClass = 'bg-black/10 dark:bg-white/15',
  heightClass = 'h-3',
  className = '',
  ariaLabel,
}) => {
  const safePct = Math.max(0, Math.min(100, Number.isFinite(percentage) ? percentage : 0));
  const filledCount = Math.round((safePct / 100) * segments);

  return (
    <div
      role="progressbar"
      aria-valuenow={Math.round(safePct)}
      aria-valuemin={0}
      aria-valuemax={100}
      aria-label={ariaLabel}
      className={`flex items-center gap-1 ${className}`}
    >
      {Array.from({ length: segments }).map((_, idx) => {
        const isFilled = idx < filledCount;
        return (
          <motion.span
            key={idx}
            data-segment="true"
            data-filled={isFilled ? 'true' : 'false'}
            initial={{ scaleY: 0.5, opacity: 0.5 }}
            animate={{ scaleY: 1, opacity: 1 }}
            transition={{ ...BENTO_SPRING, delay: Math.min(idx * 0.025, 0.22) }}
            className={`flex-1 rounded-full transition-colors ${heightClass} ${
              isFilled ? activeColorClass : trackColorClass
            }`}
          />
        );
      })}
    </div>
  );
};
