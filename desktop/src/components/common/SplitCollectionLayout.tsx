import React from 'react';
import { CascadeMenu, type CascadeMenuItem } from './CascadeMenu';

export interface SplitCollectionLayoutProps {
  cover: React.ReactNode;
  title: string;
  subtitle?: React.ReactNode;
  description?: React.ReactNode;
  meta?: React.ReactNode;
  extraMeta?: React.ReactNode;
  /** Primary action buttons (Play / Shuffle) rendered centered next to the `⋮` button */
  actions?: React.ReactNode;
  /** Complete scene menu items placed directly beside the left cover actions */
  moreMenuItems?: CascadeMenuItem[];
  moreMenuAriaLabel?: string;
  /** Right column content (starts cleanly at the top, scrolls independently on lg+) */
  children: React.ReactNode;
}

/**
 * Unified Windows Split Collection Layout (History / Album / Playlist):
 * - Wide screens (lg+): Left cover/meta/action column is 100% physically fixed (`lg:overflow-hidden` outer),
 *   while the right list pane scrolls independently (`lg:h-full lg:overflow-y-auto`).
 * - Narrow screens (<lg): Gracefully falls back to single vertical page scroll.
 * - No top-right action bar cluttering the right pane: `⋮` full menu lives right beside Play/Shuffle under the cover.
 */
export const SplitCollectionLayout: React.FC<SplitCollectionLayoutProps> = ({
  cover,
  title,
  subtitle,
  description,
  meta,
  extraMeta,
  actions,
  moreMenuItems,
  moreMenuAriaLabel = '更多操作',
  children,
}) => {
  const hasMoreMenu = Boolean(moreMenuItems && moreMenuItems.length > 0);

  return (
    <div className="ft-content-fade flex h-full min-h-0 w-full flex-1 flex-col overflow-y-auto bg-ft-base text-ft-primary transition-colors duration-200 lg:overflow-hidden">
      <div className="mx-auto flex w-full max-w-6xl flex-col lg:h-full lg:min-h-0 lg:flex-row">
        {/* Left Column: Centered & Physically Fixed on lg+ */}
        <aside className="flex shrink-0 flex-col items-center px-6 pb-6 pt-8 text-center lg:h-full lg:w-[296px] lg:overflow-y-auto lg:px-6 lg:py-8">
          <div className="h-52 w-52 shrink-0 overflow-hidden rounded-2xl border border-ft-border bg-ft-elevated shadow-[0_20px_50px_rgba(0,0,0,0.24)] lg:h-60 lg:w-60">
            {cover}
          </div>

          <h1 className="mt-5 w-full break-words font-display text-ft-page font-bold leading-snug tracking-tight text-ft-primary">
            {title}
          </h1>

          {subtitle ? <div className="mt-1.5 w-full">{subtitle}</div> : null}

          {description ? (
            <div className="mt-1.5 w-full text-ft-nav leading-relaxed text-ft-secondary">
              {description}
            </div>
          ) : null}

          {meta ? (
            <div className="mt-1.5 w-full text-ft-meta tabular-nums text-ft-muted">{meta}</div>
          ) : null}

          {extraMeta ? <div className="mt-2 flex justify-center">{extraMeta}</div> : null}

          {(actions || hasMoreMenu) && (
            <div className="mt-5 flex w-full items-center justify-center gap-3">
              {actions}
              {hasMoreMenu && moreMenuItems && (
                <CascadeMenu
                  items={moreMenuItems}
                  ariaLabel={moreMenuAriaLabel}
                  align="left"
                  triggerClassName="flex h-[42px] w-[42px] items-center justify-center rounded-full border border-ft-border bg-ft-elevated text-ft-primary transition-transform duration-150 hover:scale-105 hover:bg-ft-active active:scale-95"
                />
              )}
            </div>
          )}
        </aside>

        {/* Right Column: Clean Top-Aligned Independent Scroll Stream */}
        <section className="min-w-0 flex-1 px-6 pb-16 lg:h-full lg:overflow-y-auto lg:py-8 lg:pl-4 lg:pr-6">
          {children}
        </section>
      </div>
    </div>
  );
};

export default SplitCollectionLayout;
