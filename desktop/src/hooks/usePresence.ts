import { useEffect, useRef, useState } from 'react';

export interface PresenceState {
  /** Whether the element should remain mounted in the DOM */
  mounted: boolean;
  /** Whether the element is currently playing its exit animation */
  exiting: boolean;
}

/**
 * Delayed unmount presence hook so modals, popovers, menus and bars can play
 * smooth GPU exit animations before leaving the DOM. Fully interruptible.
 */
export function usePresence(open: boolean, exitMs = 150): PresenceState {
  const [mounted, setMounted] = useState(open);
  const timerRef = useRef<number | null>(null);

  useEffect(() => {
    if (timerRef.current !== null) {
      window.clearTimeout(timerRef.current);
      timerRef.current = null;
    }

    if (open) {
      setMounted(true);
      return;
    }

    if (!mounted) return;

    timerRef.current = window.setTimeout(() => {
      setMounted(false);
      timerRef.current = null;
    }, exitMs);

    return () => {
      if (timerRef.current !== null) {
        window.clearTimeout(timerRef.current);
        timerRef.current = null;
      }
    };
  }, [open, exitMs, mounted]);

  return { mounted: open || mounted, exiting: !open && mounted };
}

/**
 * Keeps the last non-null value alive while a presence-managed dialog exits,
 * preventing content from blanking out during its exit transition.
 */
export function useRetainedValue<T>(value: T | null): T | null {
  const ref = useRef<T | null>(value);
  if (value !== null) {
    ref.current = value;
  }
  return value ?? ref.current;
}
