"use client";
// 验证落地页的三态（add-account-security R12 / tasks 4.2）：checking → done | 失败文案。
// token 已由服务端过形态闸门（不合形根本不会渲染本组件），所以这里只可能打一次真请求。
// 两条实现约束：
// 1) 票是一次性的，React StrictMode 会把 effect 双跑一次——不加 ref 闸门的话第二次必拿 400
//    VERIFICATION_INVALID，用户看到的是"验证成功却报失效"。
// 2) 成功后不自动跳转：人是从小伙伴（邮件）跳进来的，浏览器里可能开着别的标签页；
//    给一条明确的 /login 链接更诚实。带活会话点它会被 AuthForm 的 resumeTo 直接续回首页，
//    这正是"验证完成后刷新会话"的落点（会话能不能续，只有客户端经 BFF 说了才算）。
import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import { ApiError } from "../lib/api";
import { verifyEmail } from "../lib/account";
import { detectLocale, FALLBACK, t, type Locale } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey } from "../lib/session";

export function VerifyPanel({ token }: { token: string }) {
  const [locale, setLocale] = useState<Locale>(FALLBACK);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [done, setDone] = useState(false);
  const fired = useRef(false);
  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  useEffect(() => {
    setLocale(detectLocale());
    if (fired.current) return;
    fired.current = true;
    let alive = true;
    verifyEmail(token)
      .then(() => {
        if (alive) setDone(true);
      })
      .catch((e) => {
        if (!alive) return;
        setErrorKey(e instanceof ApiError ? errCopyKey(e.code) : "auth.err.generic");
      });
    return () => {
      alive = false;
    };
  }, [token]);

  if (done) {
    return (
      <>
        <p role="status">{tt("verify.done")}</p>
        <p>
          <Link href="/login">{tt("verify.signIn")}</Link>
        </p>
      </>
    );
  }
  return <p role="status">{errorKey ? tt(errorKey) : tt("verify.checking")}</p>;
}
