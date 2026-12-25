"use client";
// 账户挂件：会话唯一入口。me 经 BFF（at 死则 BFF 单飞刷新重放，这里只看到最终 200/401）。
// add-auth-pages 3.5：未登录态改为指向 /login 与 /register 的真实链接（可深链、可后退、
// 首屏即在 HTML 里）；即时转化仍走浮层——HeroCta / AskPanel 直接挂 AuthModal，两者共用 AuthForm。
import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { apiFetch } from "../lib/api";
import { detectLocale, t } from "../lib/copy";
import { fetchMe, type Me } from "../lib/session";
import { track } from "../lib/track";

export function AccountWidget({ className }: { className?: string } = {}) {
  const [locale] = useState(detectLocale);
  const [me, setMe] = useState<Me | null>(null);
  const [loaded, setLoaded] = useState(false);

  const reload = useCallback(async () => {
    try {
      setMe(await fetchMe());
    } catch {
      setMe(null); // 网络/后端不可达按匿名渲染，不炸页
    } finally {
      setLoaded(true);
    }
  }, []);
  useEffect(() => {
    void reload();
  }, [reload]);

  async function signOut() {
    try {
      await apiFetch("/auth/logout", { method: "POST" });
    } catch {
      // 登出没成就不装作登出：凭据可能还在（写门/上游失败），此时清 me 就是假登出。
      // 回读一次 me，让 UI 回到事实态——宁可用不上按钮，不能骗用户会话已死。
      await reload();
      return;
    }
    track("auth_logout"); // A5：事件语义是"真的登出了"，失败不计数
    setMe(null);
  }

  if (!loaded) return null;
  const tt = (key: Parameters<typeof t>[0], vars?: Record<string, string | number>) => t(key, vars, locale);
  return (
    <span className={className} style={{ display: "inline-flex", gap: 8, alignItems: "center" }}>
      {me ? (
        <>
          <span>{tt("auth.signedInAs", { email: me.email })}</span>
          <Link href="/profile">{tt("profile.title")}</Link>
          <button type="button" onClick={signOut}>{tt("auth.signOut")}</button>
        </>
      ) : (
        <>
          <Link href="/login">{tt("auth.signIn")}</Link>
          <Link href="/register">{tt("auth.signUp")}</Link>
        </>
      )}
    </span>
  );
}
