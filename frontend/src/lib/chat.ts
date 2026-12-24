// /ask 编排层（qa tasks 3.1–3.4）：SSE 消费、会话/反馈/上传 API、可测纯逻辑预检。
// 组件只做薄壳渲染（无 jsdom 判例：断言全部落本文件，tests/chat.test.ts）。
import { apiFetch, ApiError, type ApiErrorBody } from "./api";
import { feedSse, type AskFrame, type CitationItem } from "./ask";
import type { CopyKey } from "./copy/en";

export type { CitationItem };

// —— 提问体与预检（S1.2：3–2000 码点；emoji 代理对按 1 码点，与后端 codePointCount 同口径）——
export function questionCodePoints(s: string): number {
  return Array.from(s).length;
}

export function validateQuestion(s: string): boolean {
  const n = questionCodePoints(s);
  return n >= 3 && n <= 2000;
}

// —— ask 流消费 ——
export interface AskHandlers {
  onMeta?: (sessionId: string, messageId: string) => void;
  onDelta?: (text: string) => void;
  onCitations?: (items: CitationItem[]) => void;
}

export type AskOutcome =
  | { kind: "done"; finishReason: string }
  | { kind: "moderated"; reasonCode: string }
  /** 流内 error 帧：已收正文由调用方保留（S1.3），code 走 errCopyKey */
  | { kind: "streamError"; code: string }
  /** 流断且未见 done（BFF 预算/网络断）：已收内容同样保留 + 手动重试 */
  | { kind: "networkError" };

export async function askOnce(
  body: { message: string; sessionId?: string; imageId?: string },
  h: AskHandlers,
  signal?: AbortSignal,
): Promise<AskOutcome> {
  let res: Response;
  try {
    res = await fetch("/api/bff/ask", {
      method: "POST",
      headers: { "content-type": "application/json", "x-bff-client": "1" },
      body: JSON.stringify(body),
      signal,
    });
  } catch (e) {
    if (e instanceof DOMException && e.name === "AbortError") throw e;
    return { kind: "networkError" };
  }
  if (!res.ok) {
    // 预检错误（400/401/404/409/429…）= 普通封套，未进流；上抛给 AskPanel 走 errCopyKey
    const data = (await res.json().catch(() => ({}))) as Partial<ApiErrorBody>;
    throw new ApiError(res.status, {
      code: data.code ?? "INTERNAL",
      message: data.message ?? "Something went wrong on our side. Please try again later.",
      fieldErrors: data.fieldErrors,
      traceId: data.traceId,
    });
  }
  if (!res.body) return { kind: "networkError" };

  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  let outcome: AskOutcome = { kind: "networkError" }; // 未见 done 即断 = 断流
  let stop = false;
  while (!stop) {
    let done = false;
    let value: Uint8Array | undefined;
    try {
      ({ done, value } = await reader.read());
    } catch (e) {
      if (e instanceof DOMException && e.name === "AbortError") throw e;
      stop = true;
      break;
    }
    if (done) break;
    const fed = feedSse(buffer, decoder.decode(value, { stream: true }));
    buffer = fed.rest;
    for (const f of fed.frames) {
      dispatch(f, h, (o) => {
        outcome = o;
        stop = true;
      });
      if (stop) break;
    }
  }
  return outcome;
}

function dispatch(
  f: AskFrame,
  h: AskHandlers,
  finish: (o: AskOutcome) => void,
): void {
  switch (f.event) {
    case "meta":
      h.onMeta?.(f.sessionId, f.messageId);
      break;
    case "delta":
      h.onDelta?.(f.text);
      break;
    case "citations":
      h.onCitations?.(f.items);
      break;
    case "moderated":
      finish({ kind: "moderated", reasonCode: f.reasonCode });
      break;
    case "error":
      finish({ kind: "streamError", code: f.code });
      break;
    case "done":
      finish({ kind: "done", finishReason: f.finishReason });
      break;
  }
}

// —— 会话历史（R8：GET sessions/messages + PATCH rename）——
export interface SessionSummary {
  id: string;
  title: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface Page<T> {
  items: T[];
  nextCursor: string | null;
}

export interface ChatMessageRow {
  id: string;
  role: string;
  content: string;
  citations: { items: CitationItem[] } | null;
  truncated: boolean;
  moderated: boolean;
  imageId: string | null;
  solvedStatus: boolean | null;
  unsolvedReason: string | null;
  createdAt: string;
}

export function listSessions(cursor?: string): Promise<Page<SessionSummary>> {
  return apiFetch<Page<SessionSummary>>(
    `/chat/sessions${cursor ? `?cursor=${encodeURIComponent(cursor)}` : ""}`,
  );
}

/** 后端新→旧返回；调用方 reverse() 成对话顺序。 */
export function listMessages(sessionId: string, cursor?: string): Promise<Page<ChatMessageRow>> {
  return apiFetch<Page<ChatMessageRow>>(
    `/chat/sessions/${encodeURIComponent(sessionId)}/messages${
      cursor ? `?cursor=${encodeURIComponent(cursor)}` : ""
    }`,
  );
}

export function renameSession(id: string, title: string): Promise<{ id: string; title: string }> {
  return apiFetch(`/chat/sessions/${encodeURIComponent(id)}`, {
    method: "PATCH",
    body: JSON.stringify({ title }),
  });
}

// —— 反馈（S6.2 一次性；409 FEEDBACK_LOCKED → 锁定态非错误态）——
export const UNSOLVED_REASONS = ["WRONG_INFO", "HARD_TO_UNDERSTAND", "NOT_RESOLVED"] as const;
export type UnsolvedReason = (typeof UNSOLVED_REASONS)[number];

export async function sendFeedback(
  messageId: string,
  feedback: { solved: true } | { solved: false; unsolvedReason: UnsolvedReason },
): Promise<"ok" | "locked"> {
  try {
    await apiFetch(`/chat/messages/${encodeURIComponent(messageId)}/feedback`, {
      method: "POST",
      body: JSON.stringify(feedback),
    });
    return "ok";
  } catch (e) {
    if (e instanceof ApiError && e.status === 409 && e.code === "FEEDBACK_LOCKED") return "locked";
    throw e;
  }
}

// —— 图片上传（tasks 3.3：压缩预检决策为纯函数；canvas 执行在组件）——
export const MAX_IMAGE_BYTES = 10 * 1024 * 1024;
const COMPRESS_FROM_BYTES = 1_500_000;
const REJECT_BYTES = 25 * 1024 * 1024; // 压缩兜不住的异常体积（>10MB 走压缩，>此值直接拒）
export const COMPRESS_MAX_EDGE = 1568;
export const COMPRESS_QUALITY = 0.85;

export type UploadPlan =
  | { action: "upload" }
  | { action: "compress"; maxEdge: number; quality: number }
  | { action: "reject"; copyKey: CopyKey };

/** png/jpeg 且体积可观 → canvas 降边+降质；类型不符/异常体积 → 预检拒（不打网络）。 */
export function planUpload(file: { type: string; size: number }): UploadPlan {
  if (file.type !== "image/jpeg" && file.type !== "image/png") {
    return { action: "reject", copyKey: "auth.err.INVALID_IMAGE" };
  }
  if (file.size > REJECT_BYTES) return { action: "reject", copyKey: "auth.err.IMAGE_TOO_LARGE" };
  if (file.size > COMPRESS_FROM_BYTES) {
    // 含超 10MB 硬限的：压缩后大概率达标，仍超限由后端 413 IMAGE_TOO_LARGE 兜底
    return { action: "compress", maxEdge: COMPRESS_MAX_EDGE, quality: COMPRESS_QUALITY };
  }
  return { action: "upload" };
}

export interface UploadResult {
  imageId: string;
  visionDescription: string;
}

export function uploadImage(file: Blob, filename?: string): Promise<UploadResult> {
  const fd = new FormData();
  fd.append("file", file, filename ?? "photo.jpg");
  return apiFetch<UploadResult>("/chat/images", { method: "POST", body: fd });
}

// —— 展示态映射（A1：只认 code/finishReason）——
export function fallbackBannerKey(finishReason: string): CopyKey | null {
  switch (finishReason) {
    case "truncated":
      return "ask.banner.truncated";
    case "moderated":
      return "ask.banner.moderated";
    case "fallback":
      return "ask.banner.fallback";
    case "off_topic":
      return "ask.banner.offTopic";
    default:
      return null;
  }
}

/** fallback/off_topic = 没答上来 → "去社区"引导（MVP 置灰，tasks 3.4）。 */
export function showCommunityCta(finishReason: string): boolean {
  return finishReason === "fallback" || finishReason === "off_topic";
}

/**
 * [n] 上标锚点（tasks 3.2）：对 mdToHtml 的**已转义**输出做后处理——
 * escapeHtml 不动方括号，故此处替换无注入面；仅 1..count 区间成锚（越界数字保留纯文本）。
 * 返回的 HTML 由调用方容器 onClick 委托埋点（data-cite）。
 */
export function anchorCitations(html: string, count: number): string {
  if (count <= 0) return html;
  return html.replace(/\[(\d{1,3})\]/g, (whole, n: string) => {
    const i = Number(n);
    if (i < 1 || i > count) return whole;
    return `<sup class="cite"><a href="#cite-${i}" data-cite="${i}">${whole}</a></sup>`;
  });
}
