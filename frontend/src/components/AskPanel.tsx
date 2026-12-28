"use client";
// /ask 对话页主体（qa tasks 3.1/3.4 + upgrade-ai-chat-window 2.x/3.x/4.2）。态口径：
//  - 流式渲染：meta→delta*→citations→done（lib/ask 解析，断流保留已收 + 手动重试 S1.3）；
//  - 预检错误（未进流）= 回滚乐观 user 消息 + 保留输入（后端拒绝不建会话不发消息）；
//  - 埋点：submit/answer_shown 在 askOnce 收口处发（answer_shown 仅 done/moderated——
//    断流无 finishReason 不发，口径登记于 tasks 3.1 证据）；主动停止改发 ai_answer_stop（S9.2）。
//  - 呈现层（S9.1/S9.4/S2.6/S2.7）：滚动跟随、播报节流、消息时间、复制、停止、常驻窗口提示、
//    ?session 深链；判据全部在 lib/chat.ts 纯函数（本仓无组件渲染测试设施）。
import { useCallback, useEffect, useRef, useState, type FormEvent, type MouseEvent } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { ApiError } from "../lib/api";
import { mdToHtml } from "../lib/markdown";
import { detectLocale, FALLBACK, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import {
  QUESTION_MAX_CODEPOINTS,
  anchorCitations,
  askOnce,
  chatInstantIso,
  fallbackBannerKey,
  formatChatTime,
  listMessages,
  shouldAnnounce,
  shouldFollowScroll,
  showCommunityCta,
  stoppedTurn,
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
import styles from "./AskChat.module.css";

interface UiMsg {
  key: number;
  /** assistant 的落库 id（meta 帧/历史行）；user 与未达 meta 的回答为 null（无反馈组件） */
  id: string | null;
  role: "user" | "assistant";
  content: string;
  /** 本地发起的消息取客户端瞬时，历史行取后端 UTC 裸串（chatInstantIso 统一成机器可读） */
  createdAt: string;
  citations?: CitationItem[];
  bannerKey?: CopyKey | null;
  community?: boolean;
  solvedStatus?: boolean | null;
  /** 断流/流内错误：保留已收 + 重试按钮（复用原题与原图） */
  retry?: { message: string; imageId?: string };
  /** S2.6：该轮 done.contextTruncated=true → 答案下挂不可关闭的窗口提示（随消息常驻） */
  contextTruncated?: boolean;
}

export function AskPanel() {
  // A1 水合纪律：SSR 与客户端首帧一律 FALLBACK，挂载后才升级（detectLocale 直取会整棵子树重建）
  const [locale, setLocale] = useState(FALLBACK);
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
  const [following, setFollowing] = useState(true); // S9.1 是否贴着底部跟随
  const [announce, setAnnounce] = useState(""); // S9.4 播报位（稳定点写入）
  const [copiedKey, setCopiedKey] = useState<number | null>(null);
  const keyRef = useRef(1);
  const abortRef = useRef<AbortController | null>(null);
  const stoppedRef = useRef(false); // S9.2：区分"用户停止"与"卸载/网络断"
  const accRef = useRef<{ text: string; cites: CitationItem[] | null; mid: string | null; sid: string | null } | null>(null);
  const logRef = useRef<HTMLDivElement | null>(null);
  const followingRef = useRef(true);
  const lastAnnounceRef = useRef<number | null>(null);
  const copyTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const bootedRef = useRef(false);
  const router = useRouter();
  const search = useSearchParams();
  const initialSessionRef = useRef<string | null>(search.get("session"));

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  /** 深链同步（3.5）：只改地址栏，不滚动、不触发服务端重取（本页 force-dynamic 且零取数）。 */
  const syncUrl = useCallback(
    (sid: string | null) => {
      const want = sid ? `/ask?session=${encodeURIComponent(sid)}` : "/ask";
      if (window.location.pathname + window.location.search === want) return;
      router.replace(want, { scroll: false });
    },
    [router],
  );

  const scrollToBottom = useCallback(() => {
    const el = logRef.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, []);

  const syncFollowing = useCallback(() => {
    const el = logRef.current;
    if (!el) return;
    const f = shouldFollowScroll({
      scrollTop: el.scrollTop,
      scrollHeight: el.scrollHeight,
      clientHeight: el.clientHeight,
    });
    followingRef.current = f;
    setFollowing(f);
  }, []);

  useEffect(() => {
    setLocale(detectLocale());
    fetchMe()
      .then((me) => setSignedIn(me != null))
      .catch(() => setSignedIn(false));
    // 深链首帧载入（3.5）：只在挂载时一次，之后地址栏由本组件自己维护
    if (!bootedRef.current) {
      bootedRef.current = true;
      const sid = initialSessionRef.current;
      if (sid) void selectSession(sid);
    }
    return () => {
      abortRef.current?.abort(); // 卸载断流（后端照常落库，S1.3）
      if (copyTimerRef.current) clearTimeout(copyTimerRef.current);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 挂载一次；selectSession 每次渲染同源
  }, []);

  // S9.1 跟随：新消息/新 token 到来时，若仍贴底则跟到底；用户上翻即停（见 syncFollowing）
  useEffect(() => {
    if (followingRef.current) scrollToBottom();
  }, [messages.length, stream, scrollToBottom]);

  const resetDraft = useCallback(() => {
    setImage(null);
    setImageSeq((n) => n + 1);
  }, []);

  async function ask(message: string, sid: string | null, imgId: string | null) {
    if (!validateQuestion(message) || busy) return;
    setBusy(true);
    setErrorKey(null);
    stoppedRef.current = false;
    lastAnnounceRef.current = null;
    const userKey = keyRef.current++;
    setMessages((prev) => [
      ...prev,
      { key: userKey, id: null, role: "user", content: message, createdAt: new Date().toISOString() },
    ]);
    track("ai_question_submit", { sessionId: sid ?? "", hasImage: imgId != null });
    const ac = new AbortController();
    abortRef.current = ac;
    // 累加器收进对象：回调内的赋值不受闭包外控制流收窄影响（TS never 陷阱判例）
    const acc = {
      text: "",
      cites: null as CitationItem[] | null,
      mid: null as string | null,
      meta: false,
      sid: null as string | null,
    };
    accRef.current = acc;
    setStream({ content: "", citations: [] });
    const thinking = tt("ask.thinking");
    try {
      const outcome = await askOnce(
        { message, sessionId: sid ?? undefined, imageId: imgId ?? undefined },
        {
          onMeta: (sid2, mid2) => {
            acc.meta = true;
            acc.mid = mid2;
            acc.sid = sid2;
            if (!sid) {
              setSessionId(sid2);
              syncUrl(sid2); // 3.5：新建会话即写回地址栏，刷新可续
            }
            setHistoryRefresh((n) => n + 1);
          },
          onDelta: (text) => {
            acc.text += text;
            setStream({ content: acc.text, citations: acc.cites ?? [] });
            // S9.4 稳定点播报：逐 token 写 aria-live 会把读屏炸成一锅粥
            const now = Date.now();
            if (shouldAnnounce(now, lastAnnounceRef.current)) {
              lastAnnounceRef.current = now;
              setAnnounce((prev) => (prev === thinking ? `${thinking}\u200B` : thinking));
            }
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
      let contextTruncated = false;
      let retry: UiMsg["retry"] | undefined;
      if (outcome.kind === "done") {
        bannerKey = fallbackBannerKey(outcome.finishReason);
        community = showCommunityCta(outcome.finishReason);
        contextTruncated = outcome.contextTruncated;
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
          createdAt: new Date().toISOString(),
          citations: acc.cites ?? undefined,
          bannerKey,
          community,
          retry,
          contextTruncated,
        },
      ]);
    } catch (e) {
      if (e instanceof DOMException && e.name === "AbortError") {
        // S9.2 主动停止：已收文本落为一条正常 assistant 消息（不挂重试、不发 ai_answer_shown）
        if (stoppedRef.current) {
          const st = stoppedTurn(acc.text);
          setMessages((prev) => [
            ...prev,
            {
              key: keyRef.current++,
              id: acc.mid,
              role: "assistant" as const,
              content: st.content,
              createdAt: new Date().toISOString(),
              citations: acc.cites ?? undefined,
              bannerKey: st.bannerKey,
            },
          ]);
          track("ai_answer_stop", { sessionId: acc.sid ?? sid ?? "", charsShown: st.content.length });
        }
        return;
      }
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
      setAnnounce("");
      setHistoryRefresh((n) => n + 1);
      if (acc.meta) {
        setInput("");
        resetDraft();
      }
    }
  }

  /** S9.2：客户端断流即停——服务端不感知写出成败，落库照常（design §0），无需取消端点。 */
  function stopStream() {
    if (!busy) return;
    stoppedRef.current = true;
    abortRef.current?.abort();
  }

  async function selectSession(id: string | null) {
    if (busy) return;
    if (id === null) {
      setMessages([]);
      setSessionId(null);
      setErrorKey(null);
      syncUrl(null);
      resetDraft();
      return;
    }
    setErrorKey(null);
    try {
      const p = await listMessages(id);
      setSessionId(id);
      syncUrl(id);
      setMessages(
        [...p.items].reverse().map((r) => ({
          key: keyRef.current++,
          id: r.role === "assistant" ? r.id : null,
          role: r.role === "assistant" ? ("assistant" as const) : ("user" as const),
          content: r.content,
          createdAt: r.createdAt,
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
      // 3.5 深链 404：原地提示 + 清参数（不跳走，保留当前可见内容）
      setErrorKey(e instanceof ApiError ? errCopyKey(e.code) : "auth.err.generic");
      if (e instanceof ApiError && e.code === "SESSION_NOT_FOUND") syncUrl(null);
    }
  }

  /** 侧栏删除回报：删的正是当前会话 → 回新会话并清 ?session（3.4）。 */
  function onSessionDeleted(id: string) {
    setHistoryRefresh((n) => n + 1);
    if (id !== sessionId) return;
    setMessages([]);
    setSessionId(null);
    setErrorKey(null);
    syncUrl(null);
    resetDraft();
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
      <div className={styles.answer} onClick={onClick ? (e) => onClick(e) : undefined}>
        <div dangerouslySetInnerHTML={{ __html: anchorCitations(mdToHtml(msg.content), cites.length) }} />
        {cites.length > 0 ? (
          <>
            <h3 className={styles.sources}>{tt("ask.sources")}</h3>
            <ol className={styles.sourceList}>
              {cites.map((c, i) => (
                <CitationCard key={`${c.sourceType}:${c.sourceId}`} item={c} index={i} />
              ))}
            </ol>
          </>
        ) : null}
      </div>
    );
  }

  /** S9.4 复制入口：无剪贴板权限（非安全上下文/老浏览器）时静默失败，文本仍可手选。 */
  async function copyAnswer(m: UiMsg) {
    try {
      await navigator.clipboard.writeText(m.content);
      setCopiedKey(m.key);
      if (copyTimerRef.current) clearTimeout(copyTimerRef.current);
      copyTimerRef.current = setTimeout(() => setCopiedKey(null), 2000);
    } catch {
      setErrorKey("auth.err.generic");
    }
  }

  if (signedIn === null) return <p className={styles.muted}>…</p>;
  if (!signedIn) {
    return (
      <div className={styles.page}>
        <h1 className={styles.title}>{tt("ask.title")}</h1>
        <p className={styles.subtitle}>{tt("ask.needAuth")}</p>
        <button type="button" className={styles.button} onClick={() => setShowAuth(true)}>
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
    <div className={styles.page}>
      <div className={styles.layout}>
        <aside>
          <SessionHistory
            activeId={sessionId}
            onSelect={(id) => void selectSession(id)}
            onDeleted={onSessionDeleted}
            refreshToken={historyRefresh}
          />
        </aside>
        <section className={styles.main}>
          <p className={styles.back}>
            <a href="/">{tt("nav.backHome")}</a>
          </p>
          <h1 className={styles.title}>{tt("ask.title")}</h1>
          <p className={styles.subtitle}>{tt("ask.subtitle")}</p>

          <div className={styles.logWrap}>
            {/* S9.4：role=log（读屏按"日志"只播新增）+ polite；流式气泡挂 aria-busy 抑制逐 token */}
            <div
              ref={logRef}
              onScroll={syncFollowing}
              className={styles.log}
              role="log"
              aria-live="polite"
              aria-label={tt("ask.title")}
            >
              {messages.map((m) => (
                <article
                  key={m.key}
                  className={`${styles.bubble} ${m.role === "user" ? styles.bubbleUser : styles.bubbleAssistant}`}
                >
                  <div className={styles.bubbleMeta}>
                    <time dateTime={chatInstantIso(m.createdAt)} className={styles.time}>
                      {formatChatTime(m.createdAt, locale)}
                    </time>
                    {m.role === "assistant" && m.content ? (
                      <button type="button" className={styles.ghost} onClick={() => void copyAnswer(m)}>
                        {copiedKey === m.key ? tt("ask.copied") : tt("ask.copy")}
                      </button>
                    ) : null}
                  </div>
                  {m.role === "user" ? (
                    <p className={styles.userText}>{m.content}</p>
                  ) : (
                    renderAnswer(m, (e) => onAnswerClick(e, m.citations ?? []))
                  )}
                  {m.bannerKey ? (
                    <p role="status" className={styles.banner}>
                      {tt(m.bannerKey)}
                    </p>
                  ) : null}
                  {m.contextTruncated ? <p className={styles.ctxHint}>{tt("ask.contextWindow")}</p> : null}
                  {m.community ? (
                    <p className={styles.banner}>
                      <button type="button" className={styles.ghost} disabled title={tt("ask.communitySoon")}>
                        {tt("ask.communityCta")}
                      </button>{" "}
                      <span className={styles.muted}>
                        ({tt("ask.communitySoon")}){" "}
                        <a href="/community">{tt("ask.communityLink")}</a>
                      </span>
                    </p>
                  ) : null}
                  {m.retry ? (
                    <button
                      type="button"
                      className={styles.ghost}
                      onClick={() => void ask(m.retry!.message, sessionId, m.retry!.imageId ?? null)}
                    >
                      {tt("ask.retry")}
                    </button>
                  ) : null}
                  {m.role === "assistant" && m.id ? <FeedbackWidget messageId={m.id} initialSolved={m.solvedStatus ?? null} /> : null}
                </article>
              ))}
              {stream ? (
                <article className={`${styles.bubble} ${styles.bubbleAssistant} ${styles.bubbleStream}`} aria-busy="true">
                  {stream.content === "" && stream.citations.length === 0 ? (
                    <p role="status" className={styles.muted}>
                      {tt("ask.thinking")}
                    </p>
                  ) : (
                    renderAnswer(stream, (e) => onAnswerClick(e, stream.citations))
                  )}
                </article>
              ) : null}
            </div>
            {following ? null : (
              <button
                type="button"
                className={styles.jump}
                onClick={() => {
                  followingRef.current = true;
                  setFollowing(true);
                  scrollToBottom();
                }}
              >
                {tt("ask.scrollToBottom")}
              </button>
            )}
          </div>
          {/* S9.4 稳定点播报位：节流 ≥1200ms，收尾即清空 */}
          <p role="status" className={styles.srOnly}>
            {announce}
          </p>
          {errorKey ? (
            <p role="alert" className={styles.alert}>
              {tt(errorKey)}
            </p>
          ) : null}
          <form className={styles.form} onSubmit={submit}>
            <textarea
              className={styles.textarea}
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
              /* S1.2 同口径硬限（maxLength 数 UTF-16 单元，比码点更严一档，只可能少不可能多） */
              maxLength={QUESTION_MAX_CODEPOINTS}
            />
            <ImageUpload
              key={imageSeq}
              disabled={busy}
              onAttached={(r) => setImage(r)}
              onDetached={() => setImage(null)}
            />
            <div className={styles.actions}>
              <button type="submit" className={styles.button} disabled={!canSend}>
                {tt("ask.send")}
              </button>
              {busy ? (
                <button type="button" className={styles.ghost} onClick={stopStream}>
                  {tt("ask.stop")}
                </button>
              ) : null}
            </div>
          </form>
        </section>
      </div>
    </div>
  );
}
