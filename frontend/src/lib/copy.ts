import { en, type CopyKey } from "./copy/en";
import { zh } from "./copy/zh";

const dict = { en, zh } as const;
export type Locale = keyof typeof dict;

// A1：en 为主语言，词典缺键一律回落 en。
// 导出给 SSR 渲染的客户端组件当首帧语言用：服务端 navigator 缺失时 detectLocale() 也是 en，
// 若客户端首帧直接取 detectLocale()（可能是 zh），SSR 文本就对不上 → hydration 失配，
// React 会整棵重建子树，连表单的 onSubmit 都会丢（add-auth-pages 实测：zh 浏览器下登录按钮点不动）。
export const FALLBACK: Locale = "en";

export function detectLocale(): Locale {
  // SSR 下无 navigator：默认语言 en（A1"UI 默认英文"）。
  if (typeof navigator === "undefined") return FALLBACK;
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
