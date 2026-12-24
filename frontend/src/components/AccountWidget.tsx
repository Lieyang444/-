"use client";
// 账户挂件：会话唯一入口。me 经 BFF（at 死则 BFF 单飞刷新重放，这里只看到最终 200/401）。
import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { apiFetch } from "../lib/api";
import { detectLocale, t } from "../lib/copy";
import { fetchMe, type Me } from "../lib/session";
import { track } from "../lib/track";
import { AuthModal, type AuthMode } from "./AuthModal";

export function AccountWidget({ className }: { className?: string } = {}) {
  const [locale] = useState(detectLocale);
  const [me, setMe] = useState<Me | null>(null);
  const [loaded, setLoaded] = useState(false);
  const [modal, setModal] = useState<AuthMode | null>(null);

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
    } finally {
      track("auth_logout");
      setMe(null);
    }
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
          <button type="button" onClick={() => setModal("login")}>{tt("auth.signIn")}</button>
          <button type="button" onClick={() => setModal("register")}>{tt("auth.signUp")}</button>
        </>
      )}
      {modal ? (
        <AuthModal
          initialMode={modal}
          onClose={() => setModal(null)}
          onAuthed={() => {
            setModal(null);
            void reload();
          }}
        />
      ) : null}
    </span>
  );
}
