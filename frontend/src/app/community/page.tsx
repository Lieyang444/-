"use client";
// /community —— 社区 P1 占位落地页（community spec R1 / tasks 3.4）：Coming soon 说明 + waitlist 表单。
// 整页取 locale（首帧 FALLBACK=en，与 SSR 帧一致；挂载后升级为 zh）：占位页的全部价值就是让
// 一个人在这里留下邮箱，把正文留在英文、只把输入框做成中文，等于让 zh 用户读不懂自己在同意什么。
// 刻意不做：帖子列表/详情（home 已交付 /posts/[id]，本页只给一条回首页的链接）、任何私有数据请求（游客页零会话依赖）。
import { useEffect, useState } from "react";
import Link from "next/link";
import { WaitlistForm } from "../../components/WaitlistForm";
import { detectLocale, FALLBACK, t, type Locale } from "../../lib/copy";
import type { CopyKey } from "../../lib/copy/en";

export default function CommunityPage() {
  const [locale, setLocale] = useState<Locale>(FALLBACK);
  useEffect(() => {
    setLocale(detectLocale());
  }, []);
  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  return (
    <main style={{ maxWidth: 560, margin: "0 auto", padding: "32px 16px", display: "grid", gap: 14 }}>
      <p style={{ margin: 0, fontSize: 14 }}>
        <Link href="/">{tt("nav.backHome")}</Link>
      </p>
      <h1 style={{ margin: 0, fontSize: 30 }}>{tt("community.title")}</h1>
      <p style={{ margin: 0, color: "#3c3c43" }}>{tt("community.subtitle")}</p>
      <p style={{ margin: 0, color: "#3c3c43" }}>{tt("community.soon")}</p>
      <WaitlistForm />
    </main>
  );
}
