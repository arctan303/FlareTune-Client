import { t as translate, useLocale, useT } from '../../i18n';
import React, { useMemo } from 'react';
import { ArrowUpDown, Filter, ListFilter, RefreshCw } from 'lucide-react';
import { getSourceBadge, getSourceFullName } from '../../lib/media';
import type { SortOption } from '../../lib/menuBuilders';
import type { SourceWarning } from '../../types/ipc';
import { CascadeMenu, type CascadeMenuItem } from './CascadeMenu';

export interface SourceFilterButtonProps {
  /** Available source IDs (e.g. ['local', 'kugou', 'youtube']) */
  sources: string[];
  /** Currently selected source ID, or null/'all' for all sources */
  value: string | null;
  onChange: (source: string | null) => void;
  /** Optional sort group merged into the same dropdown */
  sortValue?: string;
  sortOptions?: SortOption[];
  sortDefaultValue?: string;
  onSortChange?: (sort: string) => void;
  /** Partial source failures (shows amber dot + per-source retry) */
  warnings?: SourceWarning[];
  onRetrySource?: (source: string) => void;
  /** Hero overlay style (white icon on translucent dark glass) */
  onHero?: boolean;
  ariaLabel?: string;
}

/**
 * Unified 34×34px circular filter & sort trigger (aligned with Web ActionCircleButton / SourceFilterMenuButton):
 * - Unfiltered: filter icon
 * - Source filtered: short badge (R2 / YT / KG) inside the 34×34 circle
 * - Sort changed: highlighted active ring/fill
 * - Partial failure: amber dot on top-right + retry entry inside menu
 */
export const SourceFilterButton: React.FC<SourceFilterButtonProps> = ({
  sources,
  value,
  onChange,
  sortValue,
  sortOptions,
  sortDefaultValue,
  onSortChange,
  warnings = [],
  onRetrySource,
  onHero = false,
  ariaLabel = translate("筛选与排序"),
}) => {
  const locale = useLocale();
  const translate = useT();
  const normalizedValue = value && value !== 'all' ? value : null;
  const hasMultipleSources = sources.length > 1 || Boolean(normalizedValue);
  const hasSort = Boolean(sortOptions && sortOptions.length > 0 && onSortChange);

  const warningBySource = useMemo(() => {
    const map = new Map<string, SourceWarning>();
    for (const w of warnings) {
      if (w.source) map.set(w.source, w);
    }
    return map;
  }, [warnings]);

  const hasWarnings = warningBySource.size > 0;
  const isSortActive = Boolean(
    hasSort && sortValue !== undefined && sortDefaultValue !== undefined && sortValue !== sortDefaultValue
  );
  const isActive = Boolean(normalizedValue) || isSortActive;
  const shortBadge = normalizedValue ? getSourceBadge(normalizedValue) || normalizedValue.slice(0, 2).toUpperCase() : null;

  const items = useMemo<CascadeMenuItem[]>(() => {
    const list: CascadeMenuItem[] = [];

    if (hasSort && sortOptions && onSortChange) {
      const activeSortLabel = sortOptions.find((o) => o.value === sortValue)?.label;
      if (hasMultipleSources) {
        // When both sort & source exist, group them cleanly as submenus
        list.push({
          id: 'sort-group',
          label: translate("排序方式"),
          valueLabel: activeSortLabel,
          icon: <ArrowUpDown className="h-4 w-4" />,
          children: sortOptions.map((opt) => ({
            id: `sort-${opt.value}`,
            label: opt.label,
            checked: sortValue === opt.value,
            onSelect: () => onSortChange(opt.value),
          })),
        });
      } else {
        for (const opt of sortOptions) {
          list.push({
            id: `sort-${opt.value}`,
            label: opt.label,
            checked: sortValue === opt.value,
            onSelect: () => onSortChange(opt.value),
          });
        }
      }
    }

    if (hasMultipleSources) {
      const sourceChildren: CascadeMenuItem[] = [
        {
          id: 'src-all',
          label: translate("全部来源"),
          checked: !normalizedValue,
          onSelect: () => onChange(null),
        },
        ...sources.map((src) => {
          const warn = warningBySource.get(src);
          return {
            id: `src-${src}`,
            label: getSourceFullName(src),
            valueLabel: warn ? translate("暂不可用") : undefined,
            checked: normalizedValue === src,
            onSelect: () => onChange(src),
          };
        }),
      ];

      if (hasWarnings && onRetrySource) {
        for (const [src] of warningBySource) {
          sourceChildren.push({
            id: `retry-${src}`,
            label: translate("重试 {p0}", { p0: (getSourceFullName(src)) }),
            icon: <RefreshCw className="h-3.5 w-3.5" />,
            dividerBefore: src === Array.from(warningBySource.keys())[0],
            onSelect: () => onRetrySource(src),
          });
        }
      }

      if (hasSort) {
        list.push({
          id: 'source-group',
          label: translate("按音源筛选"),
          valueLabel: normalizedValue ? shortBadge ?? normalizedValue : translate("全部"),
          icon: <Filter className="h-4 w-4" />,
          children: sourceChildren,
        });
      } else {
        list.push(...sourceChildren);
      }
    }

    return list;
    // locale intentionally retriggers translated menu items
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [
    hasSort,
    sortOptions,
    sortValue,
    onSortChange,
    hasMultipleSources,
    sources,
    normalizedValue,
    shortBadge,
    onChange,
    warningBySource,
    hasWarnings,
    onRetrySource,
    translate,
    locale,
  ]);

  if (!hasMultipleSources && !hasSort) return null;

  const triggerClassName = onHero
    ? `relative flex h-[34px] w-[34px] items-center justify-center rounded-full backdrop-blur-md transition-all duration-150 ${
        isActive
          ? 'bg-white text-zinc-950 font-bold shadow-sm'
          : 'bg-black/35 text-white hover:bg-black/55'
      }`
    : `relative flex h-[34px] w-[34px] items-center justify-center rounded-full border transition-all duration-150 ${
        isActive
          ? 'border-ft-accent bg-ft-accent text-ft-accent-fg font-bold'
          : 'border-ft-border bg-ft-surface text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
      }`;

  return (
    <CascadeMenu
      items={items}
      ariaLabel={ariaLabel}
      align="right"
      triggerClassName={triggerClassName}
      trigger={
        <span className="relative flex items-center justify-center">
          {shortBadge ? (
            <span className="text-[11px] font-bold tracking-tight leading-none">{shortBadge}</span>
          ) : (
            <ListFilter className="h-4 w-4" />
          )}
          {hasWarnings && (
            <span
              aria-hidden="true"
              className="absolute -right-2 -top-2 h-2 w-2 rounded-full bg-ft-warning ring-2 ring-ft-base"
            />
          )}
        </span>
      }
    />
  );
};

export default SourceFilterButton;
