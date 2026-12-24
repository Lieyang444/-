import { en, type CopyKey } from "../copy/en";
import { zh } from "../copy/zh";

const dict = { en, zh } as const;
export type Locale = keyof typeof dict;

// A1：en 为主语言，词典缺键一律回落 en。
const FALLBACK: Locale = "en";

export function detectLocale(): Locale {
  return navigator.language.toLowerCase().startsWith("zh") ? "zh" : FALLBACK;
}

export function t(
  key: CopyKey,
  vars?: Record<string, string | number>,
  locale: Locale = detectLocale(),
): string {
  const template = dict[locale]?.[key] ?? dict[FALLBACK][key];
  if (!vars) return template;
  return template.replace(/\{(\w+)\}/g, (whole, name: string) =>
    name in vars ? String(vars[name]) : whole,
  );
}
