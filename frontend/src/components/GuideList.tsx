"use client";
// 列表主体（tasks 3.2）：RSC 取首页作 props，游标"加载更多"走 BFF（apiFetch 同源，零 CORS）。
import { useState } from "react";
import Link from "next/link";
import { apiFetch } from "../lib/api";
import { detectLocale, t } from "../lib/copy";

export interface GuideListItem {
  slug: string;
  nameEn: string;
  cityCode: string;
  coverUrl: string | null;
  ticketPriceNote: string | null;
  publishedAt: string;
  stale: boolean;
}

interface ListDto {
  items: GuideListItem[];
  nextCursor: string | null;
}

export function GuideList({
  initialItems,
  initialNextCursor,
  city,
  tag,
}: {
  initialItems: GuideListItem[];
  initialNextCursor: string | null;
  city: string;
  tag: string;
}) {
  const [locale] = useState(detectLocale);
  const [items, setItems] = useState(initialItems);
  const [cursor, setCursor] = useState(initialNextCursor);
  const [busy, setBusy] = useState(false);

  async function loadMore() {
    if (busy || !cursor) return;
    setBusy(true);
    try {
      const q = new URLSearchParams();
      if (city) q.set("city", city);
      if (tag) q.set("tag", tag);
      q.set("cursor", cursor);
      const page = await apiFetch<ListDto>(`/attractions?${q.toString()}`);
      setItems((prev) => [...prev, ...page.items]);
      setCursor(page.nextCursor);
    } catch {
      setCursor(null); // 游标失效/上游抖动：收起按钮，刷新筛选即可恢复
    } finally {
      setBusy(false);
    }
  }

  if (!items.length) {
    return (
      <div>
        <p>{t("guides.empty", undefined, locale)}</p>
        <Link href="/">
          <button type="button">{t("guides.askAi", undefined, locale)}</button>
        </Link>
      </div>
    );
  }

  return (
    <div>
      <ul className="guide-list">
        {items.map((it) => (
          <li key={it.slug}>
            <Link href={`/attractions/${it.slug}`}>
              {it.nameEn}
              {it.stale ? " ⚠" : ""}
            </Link>{" "}
            <span>
              {it.cityCode}
              {it.ticketPriceNote ? ` · ${it.ticketPriceNote}` : ""}
            </span>
          </li>
        ))}
      </ul>
      {cursor && (
        <button type="button" onClick={loadMore} disabled={busy}>
          {t("guides.loadMore", undefined, locale)}
        </button>
      )}
    </div>
  );
}
