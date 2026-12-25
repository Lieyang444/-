// `?next=` 回跳白名单（add-auth-pages 2.x；契约见 openspec/specs/auth/spec.md R10 / S10.4）。
// 唯一用途：判定一个来自 URL query 的字符串能否安全地作为同源重定向目标。
// 放行条件——必须是"同源根相对路径"：以单个 "/" 开头，第二字符既非 "/" 也非 "\"，
// 且不含控制字符（CR/LF/NUL 一旦进 Location 就是响应头注入与开放重定向的组合面）。
// query/hash 内部的 "//"（如 `/foo?x=//evil.com`）已被首个 "/" 锚定为路径的一部分，
// 不会被浏览器解析成主机，故原样保留、不做二次扫描。

const MAX_NEXT_LEN = 2048;

/** 可作为同源重定向目标的 next；不合形一律 null（调用方回落 "/"）。 */
export function safeNext(raw: string | string[] | undefined): string | null {
  const v = Array.isArray(raw) ? raw[0] : raw;
  if (typeof v !== "string") return null;
  if (v.length === 0 || v.length > MAX_NEXT_LEN) return null;
  // eslint-disable-next-line no-control-regex
  if (/[\u0000-\u001f\u007f]/.test(v)) return null;
  if (v[0] !== "/") return null;
  if (v[1] === "/" || v[1] === "\\") return null;
  return v;
}
