"use client";
// 登录/注册**浮层壳**（add-auth-pages 1.2）：只负责遮罩、标题、关闭；
// 表单实现已收敛到 AuthForm（S10.6：全仓一份提交逻辑，浮层与 /login /register 同源）。
// 浮层保留的理由：hero CTA 与 /ask 的即时转化要"不打断当前页面"就能登录，
// 页面路由负责可深链/可后退/SSR，两种入口共用同一个 AuthForm，不存在第二套表单。
import { useState } from "react";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { AuthForm, type AuthMode } from "./AuthForm";

export type { AuthMode };

interface Props {
  initialMode: AuthMode;
  onClose: () => void;
  onAuthed: (mode: AuthMode) => void;
}

export function AuthModal({ initialMode, onClose, onAuthed }: Props) {
  const [locale] = useState(detectLocale);
  const tt = (key: CopyKey) => t(key, undefined, locale);

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={tt(initialMode === "login" ? "auth.signIn" : "auth.signUp")}
      style={{
        position: "fixed", inset: 0, background: "rgba(0,0,0,.45)",
        display: "grid", placeItems: "center", zIndex: 50,
      }}
      onClick={(ev) => ev.target === ev.currentTarget && onClose()}
    >
      <div style={{ background: "#fff", padding: 20, borderRadius: 8, width: 320 }}>
        <h2 style={{ margin: "0 0 12px" }}>{tt(initialMode === "login" ? "auth.signIn" : "auth.signUp")}</h2>
        <AuthForm initialMode={initialMode} onDone={() => onAuthed(initialMode)} />
        <p>
          <button type="button" onClick={onClose}>
            {tt("auth.close")}
          </button>
        </p>
      </div>
    </div>
  );
}
