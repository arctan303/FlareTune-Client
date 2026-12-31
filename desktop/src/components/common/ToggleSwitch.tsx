import { useLocale } from '../../i18n';
export interface ToggleSwitchProps {
  checked: boolean;
  onChange: (next: boolean) => void;
  ariaLabel: string;
  disabled?: boolean;
  size?: 'sm' | 'md';
  className?: string;
}

/**
 * Shared accessible sliding toggle switch (`Design-Principles.md §4`).
 */
export function ToggleSwitch({
  checked,
  onChange,
  ariaLabel,
  disabled = false,
  size = 'md',
  className = '',
}: ToggleSwitchProps) {
  useLocale();
  const trackSize = size === 'sm' ? 'h-5 w-9' : 'h-[22px] w-10';
  const thumbSize = size === 'sm' ? 'h-3.5 w-3.5' : 'h-4 w-4';
  const thumbOffset = checked
    ? size === 'sm'
      ? 'translate-x-[18px]'
      : 'translate-x-[20px]'
    : 'translate-x-[3px]';

  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={ariaLabel}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={`relative inline-flex shrink-0 items-center rounded-full border transition-colors duration-150 focus:outline-none focus-visible:ring-2 focus-visible:ring-ft-border-strong disabled:cursor-not-allowed disabled:opacity-45 ${trackSize} ${
        checked
          ? 'border-ft-accent bg-ft-accent'
          : 'border-ft-border-strong bg-ft-elevated'
      } ${className}`}
    >
      <span
        className={`pointer-events-none block rounded-full transition-transform duration-150 ease-[cubic-bezier(0.22,1,0.36,1)] ${thumbSize} ${thumbOffset} ${
          checked ? 'bg-ft-accent-fg' : 'bg-ft-secondary'
        }`}
      />
    </button>
  );
}
