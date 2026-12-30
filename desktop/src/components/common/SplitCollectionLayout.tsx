import { useLocale, t as translate } from '../../i18n';
import React from 'react';
import { MoreVertical, Play, Shuffle } from 'lucide-react';
import { CascadeMenu, type CascadeMenuItem } from './CascadeMenu';

export interface SplitCollectionLayoutProps {
  cover: React.ReactNode;
  title: string;
  subtitle?: React.ReactNode;
  description?: React.ReactNode;
  meta?: React.ReactNode;
  extraMeta?: React.ReactNode;
  /** Primary Play action (larger C-position circle button) */
  onPlay?: () => void;
  playDisabled?: boolean;
  playTitle?: string;
  /** Optional Shuffle action — when provided, renders symmetric trio `[⋮] [▶] [🔀]`; otherwise `[▶] [⋮]` */
  onShuffle?: () => void;
  shuffleDisabled?: boolean;
  shuffleTitle?: string;
  /** Complete scene menu items placed inline beside the cover actions */
  moreMenuItems?: CascadeMenuItem[];
  moreMenuAriaLabel?: string;
  /** Subtle 6px indicator dot on top-right of `⋮` when a filter is active or warning exists */
  moreMenuBadge?: 'active' | 'warning' | null;
  /** Right column content (starts cleanly at the top, scrolls independently on lg+) */
  children: React.ReactNode;
}

/**
 * Unified Windows Split Collection Layout (History / Album / Playlist):
 * - Wide screens (lg+): Left cover/meta/action column is 100% physically fixed (`lg:overflow-hidden` outer),
 *   while the right list pane scrolls independently (`lg:h-full lg:overflow-y-auto`).
 * - Narrow screens (<lg): Gracefully falls back to single vertical page scroll.
 * - Symmetric action layout under cover:
 *   - 3 buttons (has Shuffle): `[⋮ 42px] [▶ 52px C-position] [🔀 42px]`
 *   - 2 buttons (no Shuffle):  `[▶ 52px] [⋮ 42px]`
 */
export const SplitCollectionLayout: React.FC<SplitCollectionLayoutProps> = ({
  cover,
  title,
  subtitle,
  description,
  meta,
  extraMeta,
  onPlay,
  playDisabled = false,
  playTitle = translate("播放全部"),
  onShuffle,
  shuffleDisabled = false,
  shuffleTitle = translate("随机播放"),
  moreMenuItems,
  moreMenuAriaLabel = translate("更多操作"),
  moreMenuBadge = null,
  children,
}) => {
  useLocale();
  const hasMoreMenu = Boolean(moreMenuItems && moreMenuItems.length > 0);
  const hasAnyAction = Boolean(onPlay || onShuffle || hasMoreMenu);

  const playButton = onPlay ? (
    <button
      type="button"
      disabled={playDisabled}
      onClick={onPlay}
      title={playTitle}
      aria-label={playTitle}
      className="flex h-[52px] w-[52px] items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg shadow-md transition-transform duration-150 hover:scale-105 hover:bg-ft-accent-hover active:scale-95 disabled:cursor-not-allowed disabled:opacity-40"
    >
      <Play className="ml-0.5 h-5 w-5 fill-current" />
    </button>
  ) : null;

  const shuffleButton = onShuffle ? (
    <button
      type="button"
      disabled={shuffleDisabled}
      onClick={onShuffle}
      title={shuffleTitle}
      aria-label={shuffleTitle}
      className="flex h-[42px] w-[42px] items-center justify-center rounded-full border border-ft-border bg-ft-elevated text-ft-primary transition-transform duration-150 hover:scale-105 hover:bg-ft-active active:scale-95 disabled:cursor-not-allowed disabled:opacity-40"
    >
      <Shuffle className="h-[18px] w-[18px]" />
    </button>
  ) : null;

  const moreButton =
    hasMoreMenu && moreMenuItems ? (
      <CascadeMenu
        items={moreMenuItems}
        ariaLabel={moreMenuAriaLabel}
        align="left"
        triggerClassName="relative flex h-[42px] w-[42px] items-center justify-center rounded-full border border-ft-border bg-ft-elevated text-ft-primary transition-transform duration-150 hover:scale-105 hover:bg-ft-active active:scale-95"
        trigger={
          <span className="relative flex items-center justify-center">
            <MoreVertical className="h-[18px] w-[18px]" />
            {moreMenuBadge && (
              <span
                aria-hidden="true"
                className={`absolute -right-2.5 -top-2.5 h-1.5 w-1.5 rounded-full ring-2 ring-ft-base ${
                  moreMenuBadge === 'warning' ? 'bg-ft-warning' : 'bg-ft-primary'
                }`}
              />
            )}
          </span>
        }
      />
    ) : null;

  return (
    <div className="ft-content-fade flex h-full min-h-0 w-full flex-1 flex-col overflow-y-auto bg-ft-base text-ft-primary transition-colors duration-200 lg:overflow-hidden">
      <div className="flex w-full flex-col lg:h-full lg:min-h-0 lg:flex-row">
        {/* Left Column: Centered (horizontally & safely vertically on lg+) & Physically Fixed */}
        <aside className="no-scrollbar flex shrink-0 flex-col items-center px-6 pb-6 pt-8 text-center lg:h-full lg:w-[296px] lg:overflow-y-auto lg:px-6 lg:py-8">
          <div className="flex w-full flex-col items-center lg:my-auto">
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

            {hasAnyAction && (
              <div className="mt-5 flex w-full items-center justify-center gap-3.5">
                {onShuffle ? (
                  <>
                    {moreButton}
                    {playButton}
                    {shuffleButton}
                  </>
                ) : (
                  <>
                    {playButton}
                    {moreButton}
                  </>
                )}
              </div>
            )}
          </div>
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
