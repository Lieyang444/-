"use client";
// 登录/注册表单的**唯一**实现（add-auth-pages 1.1；契约 S10.6）。
// 浮层（AuthModal，挂在 hero/ask 等即时转化位）与 /login /register 页面都渲染本组件：
// 提交、错误码文案（A1：只按 code 取字典，永不解析 message）、埋点（A5 五个既有事件名）
// 全仓只有一份定义，杜绝两套实现漂移。token 全程不可见（HttpOnly Cookie 归 BFF，S3 内核）。
import { useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { apiFetch, ApiError } from "../lib/api";
import { detectLocale, FALLBACK, t, type Locale } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey, fetchMe } from "../lib/session";
import { track } from "../lib/track";

export type AuthMode = "login" | "register";

interface Props {
  initialMode: AuthMode;
  /** 浮层态：成功回调（调用方自己决定关闭与后续跳转） */
  onDone?: (mode: AuthMode) => void;
  /** 页面态：成功后 replace 到该路径（服务端已经 safeNext 收敛，此处不再判形） */
  redirectTo?: string | null;
  /** 页面态：已登录不该停在认证页。凭据（at Path=/api/bff、rt Path=/api/bff/auth）不会随页面路由
   *  发出，服务端看不到会话，故只能由本组件挂载后经 /api/bff/auth/me 结算，命中即跳此处给定的目标。
   *  为什么不在服务端直接刷新：RSC 不能写 Set-Cookie（Next 仅允许 Server Action/Route Handler），
   *  刷新会轮换 rt 却无法落盘 → 旧 rt 二次到达即触发 S3.2 族吊销。裁决见 change 的 design.md。 */
  resumeTo?: string | null;
  /** 页面态：登录/注册互跳走真实 URL（可深链、浏览器可后退） */
  links?: boolean;
  /** 页面态：互跳链接上带上的回跳目标（切换表单不该丢登录上下文） */
  nextForSwitch?: string | null;
}

export function AuthForm({
  initialMode,
  onDone,
  redirectTo = null,
  resumeTo = null,
  links = false,
  nextForSwitch = null,
}: Props) {
  const router = useRouter();
  // 首帧恒取 FALLBACK（与 SSR 出的文本一致），挂载后才升级为浏览器语言。
  // 若在首帧就用 detectLocale()：zh 浏览器上服务端出的是 en、首帧要出 zh → hydration 失配，
  // React 整棵重建子树，表单 onSubmit 一起丢掉（zh 用户点登录没反应）——add-auth-pages 实测。
  const [locale, setLocale] = useState<Locale>(FALLBACK);
  useEffect(() => setLocale(detectLocale()), []);
  const [mode, setMode] = useState<AuthMode>(initialMode);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [busy, setBusy] = useState(false);
  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  // rt 存活但 at 不可用时，服务端把跳转权交给客户端：这里经 BFF 正常刷新（唯一能落 Cookie 的通道），
  // 成功即续接 next；失败（会话确实死了）就留在表单上，绝不把人弹进死循环。
  useEffect(() => {
    if (!resumeTo) return;
    let alive = true;
    void fetchMe()
      .then((me) => {
        if (alive && me) router.replace(resumeTo);
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, [resumeTo, router]);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setErrorKey(null);
    try {
      await apiFetch(mode === "login" ? "/auth/login" : "/auth/register", {
        method: "POST",
        body: JSON.stringify({ email, password }),
      });
      track(mode === "login" ? "auth_login_success" : "auth_register");
      if (redirectTo) router.replace(redirectTo);
      else onDone?.(mode);
    } catch (err) {
      if (err instanceof ApiError) {
        if (mode === "login") track("auth_login_fail", { code: err.code });
        setErrorKey(errCopyKey(err.code));
      } else {
        setErrorKey("auth.err.generic");
      }
    } finally {
      setBusy(false);
    }
  }

  const other: AuthMode = mode === "login" ? "register" : "login";

  return (
    <form onSubmit={submit} style={{ display: "grid", gap: 4 }}>
      <label htmlFor="auth-email">{tt("auth.email")}</label>
      <input id="auth-email" type="email" required autoComplete="email" value={email}
        onChange={(ev) => setEmail(ev.target.value)} style={{ display: "block", width: "100%", margin: "4px 0 10px" }} />
      <label htmlFor="auth-password">{tt("auth.password")}</label>
      <input id="auth-password" type="password" required autoComplete={mode === "login" ? "current-password" : "new-password"}
        value={password} onChange={(ev) => setPassword(ev.target.value)}
        style={{ display: "block", width: "100%", margin: "4px 0 10px" }} />
      {errorKey ? <p role="alert" style={{ color: "#b3261e" }}>{tt(errorKey)}</p> : null}
      <p style={{ display: "flex", gap: 8, margin: "4px 0" }}>
        <button type="submit" disabled={busy}>{tt(mode === "login" ? "auth.signIn" : "auth.signUp")}</button>
        {links ? (
          <Link
            href={nextForSwitch ? `/${other}?next=${encodeURIComponent(nextForSwitch)}` : `/${other}`}
          >
            {tt(other === "login" ? "auth.switchToLogin" : "auth.switchToRegister")}
          </Link>
        ) : (
          <button type="button" onClick={() => { setMode(other); setErrorKey(null); }}>
            {tt(other === "login" ? "auth.switchToLogin" : "auth.switchToRegister")}
          </button>
        )}
      </p>
    </form>
  );
}
