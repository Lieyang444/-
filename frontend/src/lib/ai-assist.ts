// 发帖 AI 写作辅助（specs/articles R9）：四 kinds（title/tags/polish/summary）的建议请求与解析。
// 本模块只做**请求装配 + 响应解析 + 错误码映射**三件事，全部纯函数（组件层零算术、零判定），
// 因为 vitest 跑在 node 环境没有 jsdom（engagement.ts / posts.ts 同判例）。
// 硬门在浏览器侧同样成立：建议只作为数据交回调用方（S9.9「采纳由用户决定」），
// 本模块 SHALL NOT 触碰表单 state、SHALL NOT 提交、SHALL NOT 置 status。
// A1 纪律：错误只按 code 映射文案，message 一个字都不解析。
import { apiFetch, ApiError } from "./api";
import { parseResponse } from "./posts";
import type { CopyKey } from "./copy/en";

export type AssistKind = "title" | "tags" | "polish" | "summary";

/** 路由契约唯一出口（apiFetch 负责 /api/bff 前缀）。 */
export const ASSIST_PATH = "/ai/assist";

/**
 * 输入正文上限：与后端 `app.ai.assist.max-content-codepoints`（application.yml）同值。
 * 这里是**先行拦截**（省一次白跑的往返与一次限流配额），不是把校验搬到前端——
 * 越过本模块直接打后端仍然由服务端 400 兜住，两处的裁决权在后端。
 */
export const MAX_CONTENT_CODEPOINTS = 8000;
/** 建议条数与单条长度：与后端 `app.ai.assist.titles` / `tags` 及 R1 的 title 上限同值。 */
export const MAX_TITLES = 3;
export const MAX_TAGS = 5;
export const TITLE_MAX_CODEPOINTS = 200;

/** 前端本地拒绝的码：只用于选文案，SHALL NOT 出现在任何请求/响应里（后端无此码）。 */
export const CONTENT_TOO_LONG = "CONTENT_TOO_LONG";

export type AssistSuggestion =
  | { kind: "title"; titles: string[] }
  | { kind: "tags"; tags: string[] }
  | { kind: "polish"; content: string }
  | { kind: "summary"; summary: string };

/** 码点计数（不是 UTF-16 长度）：emoji 占 2 个 code unit 但只值 1 个码点。 */
function codePoints(s: string): number {
  return Array.from(s).length;
}

export function isContentTooLong(content: string): boolean {
  return codePoints(content) > MAX_CONTENT_CODEPOINTS;
}

/**
 * 请求体装配：白名单 `{kind,title,content}` 按构造成立——只从三个具名入参取值，
 * 调用方 state 里的 `status`/`id`/封面等一概不进体（S9.3 未登记键 ⇒ 400，多发一个键就是一次自伤）。
 * `title` 为纯空白时**整个键缺席**（不是发空串）：后端的"缺省"判据是空白，发空串只是把
 * 一个没意义的值送过去让人误以为它参与生成。空白也不 trim——截断/清洗是服务端的语义。
 */
export function assistBody(kind: AssistKind, title: string, content: string): Record<string, string> {
  const body: Record<string, string> = { kind, content };
  if (title.trim().length > 0) body.title = title;
  return body;
}

/**
 * 四种响应形状（S9.2：`{kind,titles}` / `{kind,tags}` / `{kind,content}` / `{kind,summary}`）。
 * 越界项**丢弃**而非报错（S9.1 / S9.8 的口径：多给的那条不是用户的错，也不值得打断一次生成）；
 * 越界判据是码点数，与后端产出侧守卫同值，避免"采纳后被自家表单拒收"。
 * 键集里混进 `id`/`createdAt` 之类的键一律忽略——建议不落库，渲染也不认它们。
 */
export function parseAssistData(kind: AssistKind, data: unknown): AssistSuggestion {
  if (typeof data !== "object" || data === null || Array.isArray(data)) {
    throw new Error("assist: bad response shape");
  }
  const obj = data as Record<string, unknown>;
  if (obj.kind !== kind) throw new Error(`assist: kind mismatch (asked ${kind}, got ${String(obj.kind)})`);

  if (kind === "title") {
    const titles = pickStrings(obj.titles)
      .filter((t) => codePoints(t) <= TITLE_MAX_CODEPOINTS)
      .slice(0, MAX_TITLES);
    // titles 空在这里是协议违规：后端"全部超限"走 502 LLM_UNAVAILABLE（S9.4），
    // 空建议只在 tags 侧是合法成功（S9.8 明写 `tags:[]`），不能拿同一句"暂无建议"糊过去。
    if (titles.length === 0) throw new Error("assist: empty titles");
    return { kind, titles };
  }
  if (kind === "tags") {
    if (!Array.isArray(obj.tags)) throw new Error("assist: tags not an array");
    return { kind, tags: pickStrings(obj.tags).slice(0, MAX_TAGS) };
  }
  if (kind === "summary") {
    // 摘要**不在前端裁剪**：200 码点的上限是服务端的裁决（超限即 502，S9.4），这里再切一刀
    // 只会多造一处真值源；而且摘要根本不写进任何表单字段（S9.10），也就没有"被自家 400 拒收"
    // 的风险需要前端提前挡。非空白判据留着：空摘要不是合法成功，别把它演成一条空气建议。
    const summary = obj.summary;
    if (typeof summary !== "string" || summary.trim().length === 0) {
      throw new Error("assist: empty summary");
    }
    return { kind, summary };
  }
  const content = obj.content;
  if (typeof content !== "string" || content.trim().length === 0) {
    throw new Error("assist: empty polish content");
  }
  return { kind, content };
}

/** 数组里的非字符串/空白项摘掉：建议条不能渲染成一行空气。 */
function pickStrings(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  return value.filter((v): v is string => typeof v === "string" && v.trim().length > 0);
}

/**
 * 唯一出口：本地超限直接拒（零网络、零配额消耗），否则 POST 给 BFF 并按 kind 解析。
 * 业务错误以 `ApiError` 原样上抛——429 要不要等、401 要不要跳登录是调用方的处置，这里不代决定。
 */
export async function requestAssist(
  kind: AssistKind,
  title: string,
  content: string,
): Promise<AssistSuggestion> {
  if (isContentTooLong(content)) {
    // 复用 ApiError 形状，让调用方只有一条错误处理路径（按 code 选文案，不区分内外）。
    throw new ApiError(413, { code: CONTENT_TOO_LONG, message: "Draft is longer than the assist limit." });
  }
  const json = await apiFetch<unknown>(ASSIST_PATH, { method: "POST", body: JSON.stringify(assistBody(kind, title, content)) });
  return parseAssistData(kind, parseResponse<unknown>(json));
}

/** code → copy key（`errCopyKey` 判例）。未登记 code、网络层异常一律回落通用句。 */
export function assistErrorKey(e: unknown): CopyKey {
  const code = e instanceof ApiError ? e.code : undefined;
  switch (code) {
    case CONTENT_TOO_LONG:
      return "aiAssist.err.tooLong";
    case "RATE_LIMITED":
      return "aiAssist.err.rateLimited";
    case "LLM_UNAVAILABLE":
    case "LLM_TIMEOUT":
      return "aiAssist.err.modelUnavailable";
    case "MODERATION_REJECTED":
    case "MODERATION_UNAVAILABLE":
      return "aiAssist.err.moderation";
    default:
      return "auth.err.generic";
  }
}
