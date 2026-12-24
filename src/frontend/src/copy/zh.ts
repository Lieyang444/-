import type { CopyKey } from "./en";

// zh 辅助词典：类型强制与 en 键集完全一致，缺键即编译失败。
export const zh: Record<CopyKey, string> = {
  "app.title": "我的第一个项目",
  "health.button": "探测后端健康状态",
  "health.ok": "后端正常（UP）",
  "health.error": "后端请求失败（{code}）",
};
