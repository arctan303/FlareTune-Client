import { useLocale } from '../../i18n';
import React from 'react';
import { ChevronRight } from 'lucide-react';

export interface SectionHeadingProps {
  id?: string;
  title: string;
  onViewAll?: (() => void) | null;
  right?: React.ReactNode;
  className?: string;
}

/**
 * Unified section heading (aligned with Web/Android):
 * - No bottom border, vertically centered
 * - When a full view exists, the title itself is a clickable `Title >` button
 * - Never places a separate "All" text button on the right
 */
export const SectionHeading: React.FC<SectionHeadingProps> = ({
  id,
  title,
  onViewAll,
  right,
  className = '',
}) => {
  useLocale();
  return (
    <div className={`flex items-center justify-between gap-3 ${className}`}>
      {onViewAll ? (
        <button
          id={id}
          type="button"
          onClick={onViewAll}
          className="group inline-flex min-w-0 items-center gap-1 font-display text-ft-section font-semibold text-ft-primary transition-colors hover:text-ft-primary/80"
        >
          <span className="truncate">{title}</span>
          <ChevronRight className="h-5 w-5 shrink-0 text-ft-secondary transition-transform duration-150 group-hover:translate-x-0.5 group-hover:text-ft-primary" />
        </button>
      ) : (
        <h2
          id={id}
          className="truncate font-display text-ft-section font-semibold text-ft-primary"
        >
          {title}
        </h2>
      )}
      {right ? <div className="flex shrink-0 items-center gap-1.5">{right}</div> : null}
    </div>
  );
};

export default SectionHeading;
