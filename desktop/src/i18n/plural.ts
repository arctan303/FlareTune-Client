import { languageTag, type ResolvedLocale } from './locales';

export interface PluralMessage {
  one: string;
  other: string;
}

const pluralRulesCache = new Map<string, Intl.PluralRules>();

function getPluralRules(locale: ResolvedLocale): Intl.PluralRules {
  const tag = languageTag(locale);
  let rules = pluralRulesCache.get(tag);
  if (!rules) {
    rules = new Intl.PluralRules(tag);
    pluralRulesCache.set(tag, rules);
  }
  return rules;
}

export function selectPluralForm(
  message: PluralMessage,
  count: number,
  locale: ResolvedLocale
): string {
  const category = getPluralRules(locale).select(count);
  return category === 'one' ? message.one : message.other;
}
