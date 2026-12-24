"use client";
// 出处卡（qa tasks 3.2）：挂载时经同源探测面判来源是否下线（S3.3：仅 404 → 灰卡，
// 网络/5xx 不灰——误伤在线来源比漏灰一条更伤信任）；点击埋点 ai_citation_click。
import { useEffect, useState } from "react";
import { detectLocale, t } from "../lib/copy";
import type { CitationItem } from "../lib/chat";
import { track } from "../lib/track";

const KIND: Record<string, { probe: string; href: (slug: string) => string; label: "ask.source.guide" | "ask.source.card" }> = {
  guide: { probe: "attractions", href: (s) => `/attractions/${encodeURIComponent(s)}`, label: "ask.source.guide" },
  card: { probe: "scene-cards", href: (s) => `/cards/${encodeURIComponent(s)}`, label: "ask.source.card" },
};

export function CitationCard({ item, index }: { item: CitationItem; index: number }) {
  const [locale] = useState(detectLocale);
  const [offline, setOffline] = useState(false);
  const kind = KIND[item.sourceType];

  useEffect(() => {
    if (!kind) return;
    let alive = true;
    fetch(`/api/bff/probe/${kind.probe}/${encodeURIComponent(item.slug)}`, { cache: "no-store" })
      .then((r) => {
        if (r.status === 404 && alive) setOffline(true);
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, [kind, item.slug]);

  const tt = (key: "ask.source.guide" | "ask.source.card" | "ask.source.offline") => t(key, undefined, locale);
  const dim = { color: "#8a8a8e" } as const;
  return (
    <li
      id={`cite-${index + 1}`}
      style={{ scrollMarginTop: 16, fontSize: 14, ...(offline ? dim : {}) }}
    >
      {kind && !offline ? (
        <a
          href={kind.href(item.slug)}
          onClick={() => track("ai_citation_click", { sourceType: item.sourceType, sourceId: item.sourceId })}
        >
          {item.title}
        </a>
      ) : (
        <span>{item.title}</span>
      )}{" "}
      <span style={{ border: "1px solid #d0d0d4", borderRadius: 10, padding: "0 8px", fontSize: 12 }}>
        {kind ? tt(kind.label) : item.sourceType}
      </span>
      {offline ? (
        <span style={{ marginLeft: 6, fontSize: 12, color: "#8a8a8e" }}>{tt("ask.source.offline")}</span>
      ) : null}
    </li>
  );
}
