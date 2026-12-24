"use client";

import { useEffect } from "react";

// SW 仅在生产构建注册（dev 下 SW 缓存会干扰 HMR）；实现见 public/sw.js。
export function SwRegister() {
  useEffect(() => {
    if (process.env.NODE_ENV !== "production" || !("serviceWorker" in navigator)) return;
    navigator.serviceWorker.register("/sw.js").catch(() => {
      /* 注册失败不影响站点 */
    });
  }, []);
  return null;
}
