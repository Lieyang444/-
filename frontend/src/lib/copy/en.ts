// A1：en 为主语言词典，键即语义 key；接口不返回文案（只回 code）。
export const en = {
  "app.title": "My First Project",
  "health.button": "Check backend health",
  "health.ok": "Backend is UP",
  "health.error": "Backend request failed ({code})",
  "health.serverUp": "Server-rendered status: backend UP",
  "health.serverDown": "Server-rendered status: backend unreachable",
  "offline.title": "You are offline",
  "offline.body": "Reconnect and refresh to continue.",
} as const;

export type CopyKey = keyof typeof en;
