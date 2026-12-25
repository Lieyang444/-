"use client";
// waitlist 表单（community spec R1/R2 / tasks 3.3）：社区还没有账号，所以这里不碰会话、不碰登录跳转，
// 提交成功与"已在名单"是同一屏的两句提示——重复提交被后端判为幂等，不该被前端演成一次失败。
// 语言取法同 VerifyPanel：首帧恒 FALLBACK（与 SSR 文本一致），挂载后才升级为浏览器语言。
import { useEffect, useState, type FormEvent } from "react";
import Link from "next/link";
import { ApiError } from "../lib/api";
import { joinWaitlist, waitlistEmailError } from "../lib/community";
import { detectLocale, FALLBACK, t, type Locale } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { track } from "../lib/track";

export function WaitlistForm() {
  const [locale, setLocale] = useState<Locale>(FALLBACK);
  const [email, setEmail] = useState("");
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [alreadyOnList, setAlreadyOnList] = useState<boolean | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    setLocale(detectLocale());
  }, []);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    // 形状不过就别打后端（公开端点的额度与 IP 桶都是要省着用的）
    const shapeError = waitlistEmailError(email);
    if (shapeError) {
      setErrorKey(shapeError);
      setAlreadyOnList(null);
      return;
    }
    setBusy(true);
    setErrorKey(null);
    try {
      const result = await joinWaitlist(email);
      setAlreadyOnList(result.alreadyOnList);
      track("community_waitlist_join", { already_on_list: result.alreadyOnList });
    } catch (err) {
      // A1：只认 code。后端字段级拒绝（VALIDATION_FAILED）与前端形状判据是同一句文案，
      // 其余（429 限流 / 上游抖动）一律归通用重试文案，不解析 message 文本。
      setErrorKey(err instanceof ApiError && err.code === "VALIDATION_FAILED" ? "community.err.email" : "community.error");
      setAlreadyOnList(null);
    } finally {
      setBusy(false);
    }
  }

  const doneKey: CopyKey | null = alreadyOnList === null ? null : alreadyOnList ? "community.alreadyOnList" : "community.success";

  return (
    <section style={{ border: "1px solid #e5e5ea", borderRadius: 12, padding: "16px 18px" }}>
      <h2 style={{ marginTop: 0, fontSize: 18 }}>{tt("community.waitlistTitle")}</h2>
      <form onSubmit={submit} style={{ display: "grid", gap: 10 }}>
        <input
          type="email"
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          placeholder={tt("community.emailPlaceholder")}
          aria-label={tt("community.waitlistTitle")}
          maxLength={254}
          autoComplete="email"
          required
        />
        <button type="submit" disabled={busy}>
          {tt(busy ? "community.joining" : "community.submit")}
        </button>
      </form>
      {errorKey ? (
        <p role="alert" style={{ color: "#b3261e", fontSize: 14, marginBottom: 0 }}>
          {tt(errorKey)}
        </p>
      ) : null}
      {doneKey ? (
        <p role="status" style={{ color: "#1c7c4a", fontSize: 14, marginBottom: 0 }}>
          {tt(doneKey)}
        </p>
      ) : null}
      <p style={{ fontSize: 13, color: "#8a8a8e", marginBottom: 0 }}>
        <Link href="/">{tt("community.browseThreads")}</Link>
      </p>
    </section>
  );
}
