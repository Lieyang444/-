"use client";
// 零依赖 Markdown 编辑器（仓库铁律：零 markdown 依赖 + 自带渲染子集，装库属引入第二事实源）。
// 选区变换语义全部在 lib/markdown.applyTool（tests/markdown.test.ts 钉死），本组件只接 textarea；
// 预览复用 mdToHtml——转义优先的渲染器，XSS 红线与详情页同一实现。
import { useRef, useState } from "react";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { applyTool, mdToHtml, type ToolAction } from "../lib/markdown";

const TOOLS: { action: ToolAction; label: string; key: CopyKey }[] = [
  { action: "heading", label: "H", key: "editor.heading" },
  { action: "bold", label: "B", key: "editor.bold" },
  { action: "italic", label: "I", key: "editor.italic" },
  { action: "code", label: "code", key: "editor.code" },
  { action: "link", label: "link", key: "editor.link" },
  { action: "list", label: "list", key: "editor.list" },
  { action: "fence", label: "block", key: "editor.fence" },
];

export function MarkdownEditor({
  id,
  value,
  onChange,
}: {
  id: string;
  value: string;
  onChange: (next: string) => void;
}) {
  const [locale] = useState(detectLocale);
  const [preview, setPreview] = useState(false);
  const ref = useRef<HTMLTextAreaElement | null>(null);

  function run(action: ToolAction) {
    const el = ref.current;
    if (!el) return;
    const r = applyTool(value, el.selectionStart, el.selectionEnd, action);
    onChange(r.text);
    // 受控 value 回写后光标才能复位（selection 是 DOM 态，不随 React 渲染恢复）。
    requestAnimationFrame(() => {
      el.focus();
      el.setSelectionRange(r.start, r.end);
    });
  }

  return (
    <div>
      <div
        role="toolbar"
        aria-label={t("editor.write", undefined, locale)}
        style={{ display: "flex", gap: 6, flexWrap: "wrap", marginBottom: 6 }}
      >
        {TOOLS.map((tool) => (
          <button
            key={tool.action}
            type="button"
            aria-label={t(tool.key, undefined, locale)}
            title={t(tool.key, undefined, locale)}
            onClick={() => run(tool.action)}
          >
            {tool.label}
          </button>
        ))}
        <button
          type="button"
          aria-pressed={preview}
          onClick={() => setPreview((p) => !p)}
          style={{ marginLeft: "auto" }}
        >
          {preview ? t("editor.write", undefined, locale) : t("editor.preview", undefined, locale)}
        </button>
      </div>
      {preview ? (
        <section
          aria-label={t("editor.preview", undefined, locale)}
          style={{ border: "1px solid #ccc", padding: 10, minHeight: 240 }}
          dangerouslySetInnerHTML={{ __html: mdToHtml(value) }}
        />
      ) : (
        <textarea id={id} ref={ref} value={value} onChange={(e) => onChange(e.target.value)} rows={14} />
      )}
    </div>
  );
}
