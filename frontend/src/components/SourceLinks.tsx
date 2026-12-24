"use client";
// 来源外链（tasks 3.1）：https-only 二次防御渲染 + 复制按钮（正文内链接由 markdown.ts 管）。
import { useState } from "react";
import { detectLocale, t } from "../lib/copy";

export interface SourceLink {
  title: string;
  url: string;
}

export function SourceLinks({ links }: { links: SourceLink[] }) {
  const [locale] = useState(detectLocale);
  const [copiedUrl, setCopiedUrl] = useState<string | null>(null);
  if (!links.length) return null;

  async function copy(url: string) {
    try {
      await navigator.clipboard.writeText(url);
      setCopiedUrl(url);
    } catch {
      /* 剪贴板不可用（非安全上下文）：按钮无效即可，不发明降级 */
    }
  }

  return (
    <ul className="source-links">
      {links
        .filter((l) => /^https:\/\//i.test(l.url))
        .map((l) => (
          <li key={l.url}>
            <a href={l.url} rel="noopener noreferrer" target="_blank">
              {l.title || l.url}
            </a>{" "}
            <button type="button" onClick={() => copy(l.url)}>
              {copiedUrl === l.url ? t("guide.linkCopied", undefined, locale) : t("guide.copyLink", undefined, locale)}
            </button>
          </li>
        ))}
    </ul>
  );
}
