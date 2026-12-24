"use client";
// 登录/注册浮层（tasks 3.2）。A4：成功签发后 token 只在 Set-Cookie（HttpOnly）里，
// 本组件与 apiFetch 全程见不到 token 字段（BFF tokenIssue 剥离）。
import { useState, type FormEvent } from "react";
import { apiFetch, ApiError } from "../lib/api";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey } from "../lib/session";
import { track } from "../lib/track";

export type AuthMode = "login" | "register";

interface Props {
  initialMode: AuthMode;
  onClose: () => void;
  onAuthed: (mode: AuthMode) => void;
}

export function AuthModal({ initialMode, onClose, onAuthed }: Props) {
  const [locale] = useState(detectLocale);
  const [mode, setMode] = useState<AuthMode>(initialMode);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [busy, setBusy] = useState(false);
  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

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
      onAuthed(mode);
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

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={tt(mode === "login" ? "auth.signIn" : "auth.signUp")}
      style={{
        position: "fixed", inset: 0, background: "rgba(0,0,0,.45)",
        display: "grid", placeItems: "center", zIndex: 50,
      }}
      onClick={(ev) => ev.target === ev.currentTarget && onClose()}
    >
      <form onSubmit={submit} style={{ background: "#fff", padding: 20, borderRadius: 8, width: 320 }}>
        <h2 style={{ margin: "0 0 12px" }}>{tt(mode === "login" ? "auth.signIn" : "auth.signUp")}</h2>
        <label htmlFor="auth-email">{tt("auth.email")}</label>
        <input id="auth-email" type="email" required autoComplete="email" value={email}
          onChange={(ev) => setEmail(ev.target.value)} style={{ display: "block", width: "100%", margin: "4px 0 10px" }} />
        <label htmlFor="auth-password">{tt("auth.password")}</label>
        <input id="auth-password" type="password" required autoComplete={mode === "login" ? "current-password" : "new-password"}
          value={password} onChange={(ev) => setPassword(ev.target.value)}
          style={{ display: "block", width: "100%", margin: "4px 0 10px" }} />
        {errorKey ? <p role="alert" style={{ color: "#b3261e" }}>{tt(errorKey)}</p> : null}
        <button type="submit" disabled={busy}>{tt(mode === "login" ? "auth.signIn" : "auth.signUp")}</button>{" "}
        <button type="button" onClick={onClose}>{tt("auth.close")}</button>
        <p>
          <button type="button" onClick={() => { setMode(mode === "login" ? "register" : "login"); setErrorKey(null); }}>
            {tt(mode === "login" ? "auth.switchToRegister" : "auth.switchToLogin")}
          </button>
        </p>
      </form>
    </div>
  );
}
