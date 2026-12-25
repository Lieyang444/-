"use client";
// 地址复制（improve-guide-practical-info tasks 3.1）：详情页是服务端组件，剪贴板只能在客户端做，
// 故单独一个极小组件；降级口径同 SourceLinks——非安全上下文剪贴板不可用时按钮无效即可，不发明降级。
import { useState } from "react";
import { detectLocale, t } from "../lib/copy";

export function CopyAddress({ address }: { address: string }) {
  const [locale] = useState(detectLocale);
  const [copied, setCopied] = useState(false);
  if (!address) return null;

  async function copy() {
    try {
      await navigator.clipboard.writeText(address);
      setCopied(true);
    } catch {
      /* 剪贴板不可用：保持原标签，不报错 */
    }
  }

  return (
    <button type="button" onClick={copy}>
      {copied ? t("guide.linkCopied", undefined, locale) : t("guide.copyAddress", undefined, locale)}
    </button>
  );
}
