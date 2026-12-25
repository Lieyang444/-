"use client";
// 登录/注册**浮层壳**（add-auth-pages 1.2）：只负责遮罩、标题、关闭；
// 表单实现已收敛到 AuthForm（S10.6：全仓一份提交逻辑，浮层与 /login /register 同源）。
// 浮层保留的理由：hero CTA 与 /ask 的即时转化要"不打断当前页面"就能登录，
// 页面路由负责可深链/可后退/SSR，两种入口共用同一个 AuthForm，不存在第二套表单。
import { createPortal } from "react-dom";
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

  // 必须挂到 body：浮层由 HeroCta（首页）/ AskPanel（/ask）就地渲染时，祖先只要建了层叠上下文
  // 就把这里的 zIndex:50 关进笼子 —— 首页 .coverInner{position:relative;z-index:1} 实测让
  // 后出现的装饰跑马灯 .ticker（同为 z-index:1，按 DOM 顺序压过）整片盖在 dialog 上，
  // Close 按钮位置被它接管命中测试，真实鼠标点击永远点不到（WT-HOME-08 实测超时）。
  // dialog 本就该脱离文档流的层叠上下文，挂 body 是一劳永逸的解法，不是调 z-index 能追平的。
  return createPortal(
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
    </div>,
    document.body,
  );
}
