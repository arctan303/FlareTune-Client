import { languageTag, type ResolvedLocale } from './locales';

let localeProvider: () => ResolvedLocale = () => 'en';

export function setFormatLocaleProvider(provider: () => ResolvedLocale): void {
  localeProvider = provider;
}

function currentTag(locale?: ResolvedLocale): string {
  return languageTag(locale ?? localeProvider());
}

const collatorCache = new Map<string, Intl.Collator>();
const listFormatCache = new Map<string, Intl.ListFormat>();

/** Locale-appropriate label/value separator for inline error banners. */
export function formatColon(): string {
  const tag = currentTag().toLowerCase();
  return tag.startsWith('zh') || tag.startsWith('ja') ? '：' : ': ';
}

/** Locale-aware list separator (avoids leaking Chinese enumeration commas into other locales). */
export function formatList(items: string[]): string {
  if (items.length <= 1) return items[0] ?? '';
  const tag = currentTag();
  let formatter = listFormatCache.get(tag);
  if (!formatter) {
    formatter = new Intl.ListFormat(tag, { style: 'short', type: 'conjunction' });
    listFormatCache.set(tag, formatter);
  }
  return formatter.format(items);
}

export function getCollator(locale?: ResolvedLocale): Intl.Collator {
  const tag = currentTag(locale);
  let collator = collatorCache.get(tag);
  if (!collator) {
    collator = new Intl.Collator(tag, { numeric: true, sensitivity: 'base' });
    collatorCache.set(tag, collator);
  }
  return collator;
}

export function compareByLocale(
  a: string,
  b: string,
  locale?: ResolvedLocale
): number {
  return getCollator(locale).compare(a, b);
}

export function formatNumber(value: number, locale?: ResolvedLocale): string {
  return new Intl.NumberFormat(currentTag(locale), {
    maximumFractionDigits: 1,
  }).format(value);
}

export function formatDate(
  value: Date | number | string,
  locale?: ResolvedLocale,
  options?: Intl.DateTimeFormatOptions
): string {
  return new Intl.DateTimeFormat(currentTag(locale), options ?? {
    year: 'numeric',
    month: 'short',
    day: 'numeric',
  }).format(new Date(value));
}

export function formatDateTime(
  value: Date | number | string,
  locale?: ResolvedLocale,
  options?: Intl.DateTimeFormatOptions
): string {
  return new Intl.DateTimeFormat(currentTag(locale), options ?? {
    year: 'numeric',
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(value));
}

export function formatRelative(
  value: Date | number | string,
  locale?: ResolvedLocale,
  now: Date | number = Date.now()
): string {
  const target = new Date(value).getTime();
  const diffSec = Math.round((target - new Date(now).getTime()) / 1000);
  const abs = Math.abs(diffSec);
  const rtf = new Intl.RelativeTimeFormat(currentTag(locale), {
    numeric: 'auto',
  });
  if (abs < 60) return rtf.format(diffSec, 'second');
  if (abs < 3600) return rtf.format(Math.round(diffSec / 60), 'minute');
  if (abs < 86400) return rtf.format(Math.round(diffSec / 3600), 'hour');
  return rtf.format(Math.round(diffSec / 86400), 'day');
}
