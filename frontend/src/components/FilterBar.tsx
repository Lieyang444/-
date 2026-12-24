"use client";
// 城市/标签筛选（tasks 3.2）：链接式（URL 参数即状态，可分享/前进后退），点击时补埋点。
import Link from "next/link";
import { useState } from "react";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { track } from "../lib/track";

const CITIES = ["CN-BJ", "CN-SH", "CN-XA", "CN-CD", "CN-CQ", "CN-HZ", "CN-GZ", "CN-SZ"] as const;

function hrefFor(city: string, tag: string): string {
  const q = new URLSearchParams();
  if (city) q.set("city", city);
  if (tag) q.set("tag", tag);
  const s = q.toString();
  return s ? `/attractions?${s}` : "/attractions";
}

export function FilterBar({
  tags,
  city,
  tag,
}: {
  tags: { name: string; slug: string }[];
  city: string;
  tag: string;
}) {
  const [locale] = useState(detectLocale);
  // kind 前缀必需：两组 chip 同处一个 <nav> 子级列表，裸 `${c}|${tg}` 在
  // city=""&&tag=""（默认页）时城市"全部"与标签"全部"同为 "|"、选中城市 X 且
  // tag="" 时 chip(X) 与标签"全部"同为 "X|"——React 重复 key（浏览器实测复现）。
  const chip = (label: string, c: string, tg: string, active: boolean, kind: "city" | "tag") => (
    <Link
      key={`${kind}:${c}|${tg}`}
      href={hrefFor(c, tg)}
      aria-current={active ? "page" : undefined}
      onClick={() => track("guide_filter_search", { city: c, tag: tg })}
    >
      {label}
    </Link>
  );
  return (
    <nav className="filter-bar">
      <span>{t("guides.filterCity", undefined, locale)}:</span>
      {chip(t("guides.filterAll", undefined, locale), "", "", !city, "city")}
      {CITIES.map((c) => chip(t(`city.${c}` as const satisfies CopyKey, undefined, locale), c, tag, city === c, "city"))}
      <span>{t("guides.filterTags", undefined, locale)}:</span>
      {chip(t("guides.filterAll", undefined, locale), city, "", !tag, "tag")}
      {tags.map((tg) => chip(tg.name, city, tg.slug, tag === tg.slug, "tag"))}
    </nav>
  );
}
