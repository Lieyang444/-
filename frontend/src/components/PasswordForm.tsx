"use client";
// 改密表单（add-account-security R11 / tasks 4.1；契约 specs/auth R11 S11.1–S11.6）。
// 两条硬语义决定这里的收尾方式：
// 1) 成功是 204 且 BFF 已把 at/rt 一起清掉（bff.ts 的 sessionEndOnSuccess）——本机也在"全端下线"之列，
//    所以不做"假装还登录着"的收尾：把用户送去 /login，并用 ?changed=1 让登录页服务端出同一条说明。
//    为什么不用 setTimeout 延迟跳转：计时器让跳转时机变成不可预测的竞速，而文案该出现在哪一页本来就很确定。
// 2) 错误只按 code 取字典（A1），永不解析 message；改密失败与登录失败本就是同一份封套（S11.2）。
import { useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { ApiError } from "../lib/api";
import { changePassword } from "../lib/account";
import { detectLocale, FALLBACK, t, type Locale } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey, fetchMe } from "../lib/session";

export function PasswordForm() {
  const router = useRouter();
  // 首帧恒 FALLBACK（与 SSR 文本一致），挂载后才升级为浏览器语言——同 AuthForm 的 hydration 取舍。
  const [locale, setLocale] = useState<Locale>(FALLBACK);
  const [signedIn, setSignedIn] = useState<boolean | null>(null);
  const [current, setCurrent] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    setLocale(detectLocale());
    let alive = true;
    (async () => {
      try {
        const me = await fetchMe();
        if (!alive) return;
        if (!me) {
          // 无会话：带上下文送回登录页（S10.3）。判定只能在客户端——at/rt 的 Cookie Path 只覆盖
          // /api/bff*，页面路由上服务端永远看不到会话（add-auth-pages 的实测结论）。
          setSignedIn(false);
          router.replace("/login?next=/settings/password");
          return;
        }
        setSignedIn(true);
      } catch {
        // 非 401（上游故障、未验证 403 等）不跳转：留在 needAuth 文案上，别把一次抖动变成套登出。
        if (alive) setSignedIn(false);
      }
    })();
    return () => {
      alive = false;
    };
  }, [router]);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || done) return;
    setBusy(true);
    setErrorKey(null);
    try {
      await changePassword(current, newPassword);
      setDone(true);
      router.replace("/login?changed=1");
    } catch (err) {
      setErrorKey(err instanceof ApiError ? errCopyKey(err.code) : "auth.err.generic");
    } finally {
      setBusy(false);
    }
  }

  if (signedIn === null) return null;
  return (
    <main style={{ maxWidth: 380, margin: "48px auto", padding: "0 16px" }}>
      <h1 style={{ marginTop: 0 }}>{tt("password.title")}</h1>
      <p>{tt("password.subtitle")}</p>
      {!signedIn ? (
        <p>
          {tt("password.needAuth")} <Link href="/login?next=/settings/password">{tt("auth.signIn")}</Link>
        </p>
      ) : (
        <form onSubmit={submit} style={{ display: "grid", gap: 4 }}>
          <label htmlFor="pw-current">{tt("password.current")}</label>
          <input id="pw-current" type="password" required autoComplete="current-password" value={current}
            onChange={(ev) => setCurrent(ev.target.value)}
            style={{ display: "block", width: "100%", margin: "4px 0 10px" }} />
          <label htmlFor="pw-new">{tt("password.new")}</label>
          <input id="pw-new" type="password" required autoComplete="new-password" value={newPassword}
            onChange={(ev) => setNewPassword(ev.target.value)}
            style={{ display: "block", width: "100%", margin: "4px 0 10px" }} />
          {errorKey ? <p role="alert" style={{ color: "#b3261e" }}>{tt(errorKey)}</p> : null}
          {done ? <p role="status">{tt("password.done")}</p> : null}
          <p style={{ margin: "4px 0" }}>
            <button type="submit" disabled={busy || done}>{tt(busy ? "password.submitting" : "password.submit")}</button>
          </p>
        </form>
      )}
    </main>
  );
}
