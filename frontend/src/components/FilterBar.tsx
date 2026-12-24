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
  const chip = (label: string, c: string, tg: string, active: boolean) => (
    <Link
      key={`${c}|${tg}`}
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
      {chip(t("guides.filterAll", undefined, locale), "", "", !city)}
      {CITIES.map((c) => chip(t(`city.${c}` as const satisfies CopyKey, undefined, locale), c, tag, city === c))}
      <span>{t("guides.filterTags", undefined, locale)}:</span>
      {chip(t("guides.filterAll", undefined, locale), city, "", !tag)}
      {tags.map((tg) => chip(tg.name, city, tg.slug, tag === tg.slug))}
    </nav>
  );
}
