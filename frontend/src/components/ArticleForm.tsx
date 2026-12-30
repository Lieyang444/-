"use client";
// 发布表单（spec：需登录）：守卫照 ProfileForm——at/rt Cookie 只覆盖 /api/bff*，页面路由上
// 服务端看不到会话，登录判定只能在客户端 fetchMe；未登录带 next 回跳送登录页。
// 提交 = createArticle：后端 POST 默认 draft，这里显式 status=published——
// 否则刚"发布"的文章停在 draft，公开列表（仅 published）永远看不到它。
import { useEffect, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { ApiError } from "../lib/api";
import { assistErrorKey, requestAssist, type AssistKind, type AssistSuggestion } from "../lib/ai-assist";
import {
  applySuggestion,
  browserStorage,
  initialPanel,
  isEmptySuggestion,
  previewText,
  readAssistEnabled,
  submitDisabled,
  toggleAssistPanel,
  visibleHints,
  withBusy,
  writeAssistEnabled,
  type AssistPanel,
} from "../lib/assist-form";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { articlePath, createArticle, safeCoverUrl, splitTags } from "../lib/posts";
import { errCopyKey, fetchMe } from "../lib/session";
import { track } from "../lib/track";
import { hintCopyKey, writingHints } from "../lib/writing-hints";
import { MarkdownEditor } from "./MarkdownEditor";

/** 顺序即按钮顺序（生成标题 / 推荐标签 / 润色 / 生成摘要）。 */
const ASSIST_KINDS: readonly AssistKind[] = ["title", "tags", "polish", "summary"];
const ASSIST_LABEL: Record<AssistKind, CopyKey> = {
  title: "aiAssist.title",
  tags: "aiAssist.tags",
  polish: "aiAssist.polish",
  summary: "aiAssist.summary",
};

export function ArticleForm() {
  const router = useRouter();
  const [locale] = useState(detectLocale);
  const [signedIn, setSignedIn] = useState<boolean | null>(null);
  const [title, setTitle] = useState("");
  const [content, setContent] = useState("");
  const [cover, setCover] = useState("");
  const [tags, setTags] = useState("");
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [busy, setBusy] = useState(false);
  // S9.9：建议只活在这个槽里，直到用户点采纳——`title`/`content`/`tags` 三个 state
  // 的唯一写入口是 apply()，"生成"这条路径（generate）从头到尾不碰它们。
  // R10：开关、四格 busy、已到达的建议合成一个 panel——"切换时旧建议一起撤下"
  // 因此是一次状态迁移（toggleAssistPanel），不是两个 setState 的巧合顺序。
  const [panel, setPanel] = useState<AssistPanel>(() => initialPanel(readAssistEnabled(browserStorage())));

  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const me = await fetchMe();
        if (!alive) return;
        if (!me) {
          setSignedIn(false);
          router.replace("/login?next=/articles/create");
          return;
        }
        setSignedIn(true);
      } catch {
        // 非 401（上游抖动）不跳转：停在 needAuth 文案，别把一次网络故障变成登出。
        if (alive) setSignedIn(false);
      }
    })();
    return () => {
      alive = false;
    };
  }, [router]);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setErrorKey(null);
    try {
      const dto = await createArticle({
        title: title.trim(),
        content,
        coverImage: safeCoverUrl(cover.trim()),
        tags: splitTags(tags),
        status: "published",
      });
      track("article_publish");
      router.push(articlePath(dto.id));
    } catch (err) {
      if (err instanceof ApiError) {
        setErrorKey(errCopyKey(err.code)); // A1：只认 code→key，永不解析 message
        if (err.status === 401) setSignedIn(false);
      } else {
        setErrorKey("auth.err.generic");
      }
      setBusy(false);
    }
  }

  /**
   * 四条建议腿：各自的 busy 只动自己那一格（`withBusy` 纯函数，函数式更新才不会覆盖并发的那一格）。
   * 建议到达只落面板的 `suggestion`；错误落进与提交共用的 `role="alert"` 区（同一条错误面），
   * 文案仍按 code 映射（`assistErrorKey`），message 一个字都不解析。
   * 关闭态这里再挡一道（渲染面已经不显示按钮了）——SHALL NOT 发 assist 请求是 S10.3 的口径，
   * 挡在离网络最近的地方才算真挡住（键盘/tab 到隐藏按钮也走这条路）。
   */
  async function generate(kind: AssistKind) {
    if (!panel.enabled || panel.busy[kind]) return;
    setPanel((p) => ({ ...p, busy: withBusy(p.busy, kind, true) }));
    setErrorKey(null);
    try {
      const s = await requestAssist(kind, title, content);
      setPanel((p) => ({ ...p, suggestion: s }));
      // 埋点口径（docs/tracking-events.md）：服务端 200 + 解析出非空标题才计数；
      // 429/5xx/审核拦截/本地先行拦截一律不发。登记名里只有 title 有请求事件，
      // 摘要腿因此不发请求事件——加新事件名要先去 docs/tracking-events.md 登记，不顺手加。
      if (kind === "title") track("article_ai_title_request");
    } catch (err) {
      setErrorKey(assistErrorKey(err));
      if (err instanceof ApiError && err.status === 401) setSignedIn(false);
    } finally {
      setPanel((p) => ({ ...p, busy: withBusy(p.busy, kind, false) }));
    }
  }

  /**
   * 采纳 = 用户这一击才把建议写进 state（S9.9）。多标题时 UI 每条一个按钮，
   * 传进来的就是用户选中的那一条；写完收起建议槽，避免同一版建议被重复采纳。
   * 摘要腿走不到这里（S9.10：那一支压根不给采纳按钮）；就算走到，
   * `applySuggestion` 也原样返回同一个对象。
   */
  function apply(s: AssistSuggestion) {
    const next = applySuggestion({ title, content, tags }, s);
    setTitle(next.title);
    setContent(next.content);
    setTags(next.tags);
    track("article_ai_suggest_apply", { kind: s.kind });
    setPanel((p) => ({ ...p, suggestion: null }));
  }

  /**
   * 开关（S10.3）：状态迁移交给 `toggleAssistPanel`（旧建议一并撤下），持久化尽力而为——
   * 写失败（隐私模式/配额满）不弹错也不阻断发帖，最坏是下次回到默认态。
   */
  function toggleAssist() {
    const next = toggleAssistPanel(panel);
    setPanel(next);
    writeAssistEnabled(browserStorage(), next.enabled);
  }

  // 正文空时 assist 必然 400（契约要求 content 非空白）：先在这里拦住，省一次白跑的往返与配额。
  const assistGated = !content.trim();
  const suggestion = panel.suggestion;
  // 提示层：本地纯函数，零请求、零配额（S10.1）；关闭态由 `visibleHints` 收成空数组。
  const hints = visibleHints(
    panel.enabled,
    writingHints({ title, content, tags: splitTags(tags) }),
  );

  if (signedIn === null) return <p>…</p>;
  if (!signedIn) {
    return (
      <main>
        <h1>{tt("article.createTitle")}</h1>
        <p>{tt("article.needAuth")}</p>
      </main>
    );
  }
  return (
    <main>
      <h1>{tt("article.createTitle")}</h1>
      <form onSubmit={submit} style={{ display: "grid", gap: 10, maxWidth: 640 }}>
        <label htmlFor="ar-title">{tt("article.field.title")}</label>
        <input
          id="ar-title"
          value={title}
          onChange={(e) => setTitle(e.target.value)}
          maxLength={200}
          required
        />
        <label htmlFor="ar-cover">{tt("article.field.cover")}</label>
        <input id="ar-cover" type="url" value={cover} onChange={(e) => setCover(e.target.value)} />
        <label htmlFor="ar-tags">{tt("article.field.tags")}</label>
        <input id="ar-tags" value={tags} onChange={(e) => setTags(e.target.value)} />
        <label htmlFor="ar-content">{tt("article.field.content")}</label>
        <MarkdownEditor id="ar-content" value={content} onChange={setContent} />
        <button type="button" onClick={toggleAssist}>
          {tt(panel.enabled ? "aiAssist.on" : "aiAssist.off")}
        </button>
        {panel.enabled ? (
          <>
            <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
              {ASSIST_KINDS.map((kind) => (
                <button
                  key={kind}
                  type="button"
                  onClick={() => generate(kind)}
                  disabled={panel.busy[kind] || assistGated}
                >
                  {tt(ASSIST_LABEL[kind])}
                  {panel.busy[kind] ? "…" : ""}
                </button>
              ))}
            </div>
            {/* 提示层是"随写随出"的软提示，走 live region 的 status 语义；下面那条错误面是
                alert 语义。两者分开是因为提示不是错误——抢错误的播报位会让作者以为帖子发不出去。 */}
            {hints.length > 0 ? (
              <div role="status" style={{ border: "1px solid #d9d9d9", padding: 10, display: "grid", gap: 6 }}>
                <p style={{ margin: 0 }}>{tt("writingHints.title")}</p>
                <ul style={{ margin: 0, paddingLeft: 20 }}>
                  {hints.map((hint) => (
                    <li key={hint.code}>{tt(hintCopyKey(hint.code))}</li>
                  ))}
                </ul>
              </div>
            ) : null}
            {suggestion ? (
              isEmptySuggestion(suggestion) ? (
                <p aria-live="polite">{tt("aiAssist.empty")}</p>
              ) : (
                <section aria-live="polite" style={{ border: "1px solid #d9d9d9", padding: 10, display: "grid", gap: 8 }}>
                  {suggestion.kind === "title"
                    ? suggestion.titles.map((item) => (
                        <button
                          key={item}
                          type="button"
                          onClick={() => apply({ kind: "title", titles: [item] })}
                          style={{ textAlign: "left" }}
                        >
                          {`${tt("aiAssist.apply")}: ${item}`}
                        </button>
                      ))
                    : null}
                  {suggestion.kind === "tags" ? (
                    <div style={{ display: "grid", gap: 6 }}>
                      <p>{suggestion.tags.join(" · ")}</p>
                      <button type="button" onClick={() => apply(suggestion)}>{tt("aiAssist.apply")}</button>
                    </div>
                  ) : null}
                  {suggestion.kind === "polish" ? (
                    <div style={{ display: "grid", gap: 6 }}>
                      <p style={{ whiteSpace: "pre-wrap" }}>{previewText(suggestion.content)}</p>
                      <button type="button" onClick={() => apply(suggestion)}>{tt("aiAssist.apply")}</button>
                    </div>
                  ) : null}
                  {/* S9.10：摘要只展示、可选中复制，不提供"采纳"——它没有表单落点，
                      写进哪一栏都是把一个字段当成另一个字段用。 */}
                  {suggestion.kind === "summary" ? (
                    <div style={{ display: "grid", gap: 6 }}>
                      <p style={{ margin: 0, whiteSpace: "pre-wrap", userSelect: "text" }}>{suggestion.summary}</p>
                      <p style={{ margin: 0 }}>{tt("aiAssist.summaryNote")}</p>
                    </div>
                  ) : null}
                  <button type="button" onClick={() => setPanel((p) => ({ ...p, suggestion: null }))}>
                    {tt("aiAssist.dismiss")}
                  </button>
                </section>
              )
            ) : null}
          </>
        ) : null}
        {errorKey ? (
          <p role="alert" style={{ color: "#b3261e" }}>
            {tt(errorKey)}
          </p>
        ) : null}
        <button type="submit" disabled={submitDisabled(busy, { title, content, tags })}>
          {tt(busy ? "article.publishing" : "article.publish")}
        </button>
      </form>
    </main>
  );
}
