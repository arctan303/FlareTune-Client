import { useLocale } from '../../i18n';
import type { MouseEvent, ReactNode } from 'react';
import { CoverImage } from './CoverImage';

export interface EntityCardProps {
  title: ReactNode;
  subtitle?: ReactNode;
  coverSrc?: string | null;
  coverAlt?: string;
  coverShape?: 'square' | 'circle';
  coverFallback?: ReactNode;
  menu?: ReactNode;
  menuClassName?: string;
  centered?: boolean;
  onClick?: () => void;
  onContextMenu?: (e: MouseEvent<HTMLDivElement>) => void;
  className?: string;
}

/**
 * Shared entity card primitive for artist / album / playlist grids.
 * Encapsulates keyboard activation, context-menu wiring, cover fallback and hover affordances.
 */
export function EntityCard({
  title,
  subtitle,
  coverSrc,
  coverAlt,
  coverShape = 'square',
  coverFallback,
  menu,
  menuClassName,
  centered = false,
  onClick,
  onContextMenu,
  className,
}: EntityCardProps) {
  useLocale();
  return (
    <div
      role="button"
      tabIndex={0}
      onClick={onClick}
      onKeyDown={(e) => {
        if (e.target !== e.currentTarget) return;
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          onClick?.();
        }
      }}
      onContextMenu={onContextMenu}
      className={`group relative flex cursor-pointer flex-col p-2 text-left transition-colors hover:bg-ft-hover focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ft-focus ${
        centered ? 'items-center gap-2 rounded-xl text-center' : 'gap-2 rounded-xl'
      } ${className ?? ''}`}
    >
      <div
        className={`relative aspect-square w-full overflow-hidden bg-ft-elevated ${
          coverShape === 'circle' ? 'rounded-full' : 'rounded-lg'
        } ${centered ? 'max-w-[120px]' : ''}`}
      >
        <CoverImage
          src={coverSrc}
          alt={coverAlt ?? ''}
          loading="lazy"
          iconClassName="h-8 w-8"
          fallback={coverFallback}
          className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-105"
        />
        {menu ? (
          <div
            className={`absolute z-10 ${menuClassName ?? 'right-1.5 top-1.5'}`}
            onClick={(e) => e.stopPropagation()}
          >
            {menu}
          </div>
        ) : null}
      </div>
      <div className={centered ? 'w-full' : 'min-w-0'}>
        <div className="w-full truncate text-ft-nav font-medium text-ft-primary">{title}</div>
        {subtitle ? (
          <div className="mt-0.5 truncate text-ft-meta text-ft-secondary">{subtitle}</div>
        ) : null}
      </div>
    </div>
  );
}
