"use client";
// 账户挂件：会话唯一入口。me 经 BFF（at 死则 BFF 单飞刷新重放，这里只看到最终 200/401/403）。
// add-auth-pages 3.5：未登录态改为指向 /login 与 /register 的真实链接（可深链、可后退、
// 首屏即在 HTML 里）；即时转化仍走浮层——HeroCta / AskPanel 直接挂 AuthModal，两者共用 AuthForm。
// add-account-security 4.3：未验证提示条。判据只能是 me 自己回的 403 EMAIL_UNVERIFIED——
// me 契约不新增字段（tasks 4.3 的默认方案），而"探测 send"看着省一个字段却有副作用：
// 默认部署（EMAIL_VERIFICATION_REQUIRED=false）下所有存量用户 emailVerifiedAt 都是 NULL，
// 挂进 me 之后的探针会真的给每个人发一封信并吃掉那 5/15min 的额度。它不是只读端点，不能当探针用。
import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { apiFetch, ApiError } from "../lib/api";
import { isUnverifiedError, resendVerificationLink } from "../lib/account";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey, fetchMe, type Me } from "../lib/session";
import { track } from "../lib/track";

export function AccountWidget({ className }: { className?: string } = {}) {
  const [locale] = useState(detectLocale);
  const [me, setMe] = useState<Me | null>(null);
  const [unverified, setUnverified] = useState(false);
  const [noticeKey, setNoticeKey] = useState<CopyKey | null>(null);
  const [resending, setResending] = useState(false);
  const [loaded, setLoaded] = useState(false);

  const reload = useCallback(async () => {
    try {
      setMe(await fetchMe());
      setUnverified(false);
    } catch (e) {
      setMe(null); // 网络/后端不可达按匿名渲染，不炸页
      setUnverified(isUnverifiedError(e));
    } finally {
      setLoaded(true);
    }
  }, []);
  useEffect(() => {
    void reload();
  }, [reload]);

  /** 重发验证链接。上游三种结果一律 204，客户端只说"已发送"，不解释到底是哪一种（也无从分辨）。 */
  async function resend() {
    if (resending) return;
    setResending(true);
    setNoticeKey(null);
    try {
      setNoticeKey((await resendVerificationLink()) === "sent" ? "auth.verify.resent" : "auth.verify.noSession");
    } catch (e) {
      setNoticeKey(e instanceof ApiError ? errCopyKey(e.code) : "auth.err.generic");
    } finally {
      setResending(false);
    }
  }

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
      {unverified ? (
        // 未验证：既不是"已登录"也不是"匿名"，第四种事实要单独说（403 时 me 为空，别装作已登录）。
        <span role="status" style={{ display: "inline-flex", gap: 8, alignItems: "center" }}>
          <span>{tt("auth.verify.banner")}</span>
          <button type="button" onClick={resend} disabled={resending}>{tt("auth.verify.resend")}</button>
          {noticeKey ? <span>{tt(noticeKey)}</span> : null}
        </span>
      ) : me ? (
        <>
          <span>{tt("auth.signedInAs", { email: me.email })}</span>
          <Link href="/profile">{tt("profile.title")}</Link>
          <Link href="/settings/password">{tt("password.title")}</Link>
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
