"use client";
// /ask 对话页主体（qa tasks 3.1/3.4）。态口径：
//  - 流式渲染：meta→delta*→citations→done（lib/ask 解析，断流保留已收 + 手动重试 S1.3）；
//  - 预检错误（未进流）= 回滚乐观 user 消息 + 保留输入（后端拒绝不建会话不发消息）；
//  - 埋点：submit/answer_shown 在 askOnce 收口处发（answer_shown 仅 done/moderated——
//    断流无 finishReason 不发，口径登记于 tasks 3.1 证据）。
import { useCallback, useEffect, useRef, useState, type FormEvent, type MouseEvent } from "react";
import { ApiError } from "../lib/api";
import { mdToHtml } from "../lib/markdown";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import {
  anchorCitations,
  askOnce,
  fallbackBannerKey,
  listMessages,
  showCommunityCta,
  validateQuestion,
  type CitationItem,
  type UploadResult,
} from "../lib/chat";
import { errCopyKey, fetchMe } from "../lib/session";
import { track } from "../lib/track";
import { AuthModal } from "./AuthModal";
import { CitationCard } from "./CitationCard";
import { FeedbackWidget } from "./FeedbackWidget";
import { ImageUpload } from "./ImageUpload";
import { SessionHistory } from "./SessionHistory";

interface UiMsg {
  key: number;
  /** assistant 的落库 id（meta 帧/历史行）；user 与未达 meta 的回答为 null（无反馈组件） */
  id: string | null;
  role: "user" | "assistant";
  content: string;
  citations?: CitationItem[];
  bannerKey?: CopyKey | null;
  community?: boolean;
  solvedStatus?: boolean | null;
  /** 断流/流内错误：保留已收 + 重试按钮（复用原题与原图） */
  retry?: { message: string; imageId?: string };
}

export function AskPanel() {
  const [locale] = useState(detectLocale);
  const [signedIn, setSignedIn] = useState<boolean | null>(null);
  const [showAuth, setShowAuth] = useState(false);
  const [messages, setMessages] = useState<UiMsg[]>([]);
  const [input, setInput] = useState("");
  const [image, setImage] = useState<UploadResult | null>(null);
  const [imageSeq, setImageSeq] = useState(0); // ImageUpload 重置 key
  const [busy, setBusy] = useState(false);
  const [stream, setStream] = useState<{ content: string; citations: CitationItem[] } | null>(null);
  const [sessionId, setSessionId] = useState<string | null>(null);
  const [historyRefresh, setHistoryRefresh] = useState(0);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const keyRef = useRef(1);
  const abortRef = useRef<AbortController | null>(null);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  useEffect(() => {
    fetchMe()
      .then((me) => setSignedIn(me != null))
      .catch(() => setSignedIn(false));
    return () => abortRef.current?.abort(); // 卸载断流（后端照常落库，S1.3）
  }, []);

  const resetDraft = useCallback(() => {
    setImage(null);
    setImageSeq((n) => n + 1);
  }, []);

  async function ask(message: string, sid: string | null, imgId: string | null) {
    if (!validateQuestion(message) || busy) return;
    setBusy(true);
    setErrorKey(null);
    const userKey = keyRef.current++;
    setMessages((prev) => [...prev, { key: userKey, id: null, role: "user", content: message }]);
    track("ai_question_submit", { sessionId: sid ?? "", hasImage: imgId != null });
    const ac = new AbortController();
    abortRef.current = ac;
    // 累加器收进对象：回调内的赋值不受闭包外控制流收窄影响（TS never 陷阱判例）
    const acc = { text: "", cites: null as CitationItem[] | null, mid: null as string | null, meta: false };
    setStream({ content: "", citations: [] });
    try {
      const outcome = await askOnce(
        { message, sessionId: sid ?? undefined, imageId: imgId ?? undefined },
        {
          onMeta: (sid2, mid2) => {
            acc.meta = true;
            acc.mid = mid2;
            if (!sid) setSessionId(sid2);
            setHistoryRefresh((n) => n + 1);
          },
          onDelta: (text) => {
            acc.text += text;
            setStream({ content: acc.text, citations: acc.cites ?? [] });
          },
          onCitations: (items) => {
            acc.cites = items;
            setStream({ content: acc.text, citations: items });
          },
        },
        ac.signal,
      );
      let bannerKey: CopyKey | null = null;
      let community = false;
      let retry: UiMsg["retry"] | undefined;
      if (outcome.kind === "done") {
        bannerKey = fallbackBannerKey(outcome.finishReason);
        community = showCommunityCta(outcome.finishReason);
        track("ai_answer_shown", {
          finishReason: outcome.finishReason,
          citationCount: acc.cites?.length ?? 0,
        });
      } else if (outcome.kind === "moderated") {
        bannerKey = "ask.banner.moderated";
        track("ai_answer_shown", { finishReason: "moderated", citationCount: acc.cites?.length ?? 0 });
      } else if (outcome.kind === "streamError") {
        bannerKey = errCopyKey(outcome.code);
        retry = { message, ...(imgId ? { imageId: imgId } : {}) };
      } else {
        bannerKey = "ask.streamInterrupted";
        retry = { message, ...(imgId ? { imageId: imgId } : {}) };
      }
      setMessages((prev) => [
        ...prev,
        {
          key: keyRef.current++,
          id: acc.mid,
          role: "assistant" as const,
          content: acc.text,
          citations: acc.cites ?? undefined,
          bannerKey,
          community,
          retry,
        },
      ]);
    } catch (e) {
      if (e instanceof DOMException && e.name === "AbortError") return;
      if (e instanceof ApiError) {
        if (e.status === 401) setSignedIn(false);
        if (!acc.meta) setMessages((prev) => prev.filter((m) => m.key !== userKey)); // 未落库：回滚
        setErrorKey(errCopyKey(e.code));
      } else {
        setErrorKey("auth.err.generic");
      }
    } finally {
      setStream(null);
      setBusy(false);
      setHistoryRefresh((n) => n + 1);
      if (acc.meta) {
        setInput("");
        resetDraft();
      }
    }
  }

  async function selectSession(id: string | null) {
    if (busy) return;
    if (id === null) {
      setMessages([]);
      setSessionId(null);
      setErrorKey(null);
      resetDraft();
      return
    }
    setErrorKey(null);
    try {
      const p = await listMessages(id);
      setSessionId(id);
      setMessages(
        [...p.items].reverse().map((r) => ({
          key: keyRef.current++,
          id: r.role === "assistant" ? r.id : null,
          role: r.role === "assistant" ? ("assistant" as const) : ("user" as const),
          content: r.content,
          citations: r.citations?.items ?? undefined,
          bannerKey: r.moderated
            ? ("ask.banner.moderated" as CopyKey)
            : r.truncated
              ? ("ask.banner.truncated" as CopyKey)
              : null,
          solvedStatus: r.solvedStatus,
        })),
      );
      resetDraft();
    } catch (e) {
      setErrorKey(e instanceof ApiError ? errCopyKey(e.code) : "auth.err.generic");
    }
  }

  /** 正文 [n] 锚点点击与出处卡共用一个埋点入口（容器委托，S3.2 判例）。 */
  function onAnswerClick(e: MouseEvent<HTMLDivElement>, citations: CitationItem[]) {
    const a = (e.target as HTMLElement).closest?.("a[data-cite]");
    if (!a) return;
    const item = citations[Number(a.getAttribute("data-cite")) - 1];
    if (item) track("ai_citation_click", { sourceType: item.sourceType, sourceId: item.sourceId });
  }

  function renderAnswer(msg: Pick<UiMsg, "content" | "citations">, onClick?: (e: MouseEvent<HTMLDivElement>) => void) {
    const cites = msg.citations ?? [];
    return (
      <div onClick={onClick ? (e) => onClick(e) : undefined}>
        <div dangerouslySetInnerHTML={{ __html: anchorCitations(mdToHtml(msg.content), cites.length) }} />
        {cites.length > 0 ? (
          <>
            <h3 style={{ fontSize: 13, margin: "8px 0 4px" }}>{tt("ask.sources")}</h3>
            <ol style={{ margin: 0, paddingLeft: 20 }}>
              {cites.map((c, i) => (
                <CitationCard key={`${c.sourceType}:${c.sourceId}`} item={c} index={i} />
              ))}
            </ol>
          </>
        ) : null}
      </div>
    );
  }

  if (signedIn === null) return <p>…</p>;
  if (!signedIn) {
    return (
      <div>
        <h1>{tt("ask.title")}</h1>
        <p>{tt("ask.needAuth")}</p>
        <button type="button" onClick={() => setShowAuth(true)}>
          {tt("auth.signIn")}
        </button>
        {showAuth ? (
          <AuthModal
            initialMode="login"
            onClose={() => setShowAuth(false)}
            onAuthed={() => {
              setShowAuth(false);
              setSignedIn(true);
            }}
          />
        ) : null}
      </div>
    );
  }

  const canSend = validateQuestion(input) && !busy;

  function submit(e: FormEvent) {
    e.preventDefault();
    void ask(input, sessionId, image?.imageId ?? null);
  }

  return (
    <div style={{ display: "flex", gap: 24, alignItems: "flex-start" }}>
      <aside style={{ flex: "0 0 220px" }}>
        <SessionHistory activeId={sessionId} onSelect={(id) => void selectSession(id)} refreshToken={historyRefresh} />
      </aside>
      <section style={{ flex: 1, maxWidth: 680 }}>
        <p style={{ margin: "0 0 8px", fontSize: 14 }}>
          <a href="/">{tt("nav.backHome")}</a>
        </p>
        <h1 style={{ marginTop: 0 }}>{tt("ask.title")}</h1>
        <p style={{ color: "#3c3c43" }}>{tt("ask.subtitle")}</p>
        <div style={{ display: "grid", gap: 14, margin: "16px 0" }}>
          {messages.map((m) => (
            <article
              key={m.key}
              style={
                m.role === "user"
                  ? { background: "#f2f2f7", borderRadius: 10, padding: "8px 12px", justifySelf: "end", maxWidth: "85%", whiteSpace: "pre-wrap" }
                  : { border: "1px solid #e5e5ea", borderRadius: 10, padding: "8px 12px" }
              }
            >
              {m.role === "user" ? <span>{m.content}</span> : renderAnswer(m, (e) => onAnswerClick(e, m.citations ?? []))}
              {m.bannerKey ? (
                <p role="status" style={{ color: "#8a5a00", fontSize: 13, margin: "6px 0 0" }}>
                  {tt(m.bannerKey)}
                </p>
              ) : null}
              {m.community ? (
                <p style={{ fontSize: 13, margin: "4px 0 0" }}>
                  <button type="button" disabled title={tt("ask.communitySoon")}>
                    {tt("ask.communityCta")}
                  </button>{" "}
                  <span style={{ color: "#8a8a8e" }}>
                    ({tt("ask.communitySoon")}){" "}
                    <a href="/community">{tt("ask.communityLink")}</a>
                  </span>
                </p>
              ) : null}
              {m.retry ? (
                <button
                  type="button"
                  style={{ marginTop: 6 }}
                  onClick={() => void ask(m.retry!.message, sessionId, m.retry!.imageId ?? null)}
                >
                  {tt("ask.retry")}
                </button>
              ) : null}
              {m.role === "assistant" && m.id ? <FeedbackWidget messageId={m.id} initialSolved={m.solvedStatus ?? null} /> : null}
            </article>
          ))}
          {stream ? (
            <article style={{ border: "1px solid #e5e5ea", borderRadius: 10, padding: "8px 12px" }}>
              {stream.content === "" && stream.citations.length === 0 ? (
                <p role="status" style={{ margin: 0 }}>
                  {tt("ask.thinking")}
                </p>
              ) : (
                renderAnswer(stream, (e) => onAnswerClick(e, stream.citations))
              )}
            </article>
          ) : null}
        </div>
        {errorKey ? (
          <p role="alert" style={{ color: "#b3261e" }}>
            {tt(errorKey)}
          </p>
        ) : null}
        <form onSubmit={submit} style={{ display: "grid", gap: 8 }}>
          <textarea
            value={input}
            onChange={(ev) => setInput(ev.target.value)}
            onKeyDown={(ev) => {
              if (ev.key === "Enter" && !ev.shiftKey) {
                ev.preventDefault();
                if (canSend) void ask(input, sessionId, image?.imageId ?? null);
              }
            }}
            placeholder={tt("ask.placeholder")}
            rows={3}
            aria-label={tt("ask.title")}
          />
          <ImageUpload
            key={imageSeq}
            disabled={busy}
            onAttached={(r) => setImage(r)}
            onDetached={() => setImage(null)}
          />
          <div>
            <button type="submit" disabled={!canSend}>
              {tt("ask.send")}
            </button>
          </div>
        </form>
      </section>
    </div>
  );
}
