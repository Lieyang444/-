// 建议 → 表单值的映射 + 提交禁用谓词（specs/articles S9.9，tasks 7.4）。
// 组件层零算术、零判定（ai-assist.ts 同律）：本模块是「AI 建议能不能改成用户的字」的唯一裁决面，
// 所以 S9.9 的四条硬门在这里按构造成立——
//   1. 只有一个写入口（`applySuggestion`），"请求发出/建议到达" 这类动作在本模块里根本没有对应函数，
//      也就没有任何路径能在用户点「采纳」之前把建议写进表单；
//   2. 一次采纳只写它负责的那一个键，其余两键逐字节原样返回（polish 不会顺手改标题，反之亦然）；
//   3. `submitDisabled` 是 articles R1 原式的唯一真值源，签名里就没有建议这个参数，
//      建议到达 SHALL NOT 影响提交按钮；
//   4. 采纳不落 `status`：本模块不认识 `status` 这个概念，发布永远只走 ArticleForm 的 submit 一条路。
// 纯函数另有一个好处：vitest 跑在 node 环境、零新 npm 包（design.md:73），这些门都能被单测钉死。
import type { AssistKind, AssistSuggestion } from "./ai-assist";

/** 表单里被建议可能触碰的三个键（`cover` 与 `status` 一律不在其列）。 */
export interface AssistForm {
  readonly title: string;
  readonly content: string;
  readonly tags: string;
}

/** 三个按钮各自的 in-flight 位：一格忙不代表另两格忙。 */
export type AssistBusy = Record<AssistKind, boolean>;

export const IDLE_BUSY: AssistBusy = { title: false, tags: false, polish: false };

/** 返回新对象（React 要引用变化才重渲染）；只改 `kind` 那一格。 */
export function withBusy(busy: AssistBusy, kind: AssistKind, value: boolean): AssistBusy {
  return { ...busy, [kind]: value };
}

/** 合法空形只有 `tags:[]`（`titles` 空是协议违规、`polish` 空在解析层就抛）。 */
export function isEmptySuggestion(s: AssistSuggestion): boolean {
  return s.kind === "tags" && s.tags.length === 0;
}

/**
 * 采纳。`s` 由调用方给——多标题时 UI 是"每条一个采纳按钮"，把用户选中的那条包成
 * `{kind:"title",titles:[选中项]}` 传进来，于是"取第一条"这条规则在本模块只有一处。
 * 不 trim、不清洗：截断与清洗是服务端的语义（`ai-assist.ts:48` 同律），建议也不该被前端改写。
 * `tags` 是**替换**而非追加：后端写体对 `tags` 有 `MAX_TAGS` 上限（`PostService.java:265`），
 * 追加会撞上限——用户想要旧标签，自己在建议里改，或由他手动编辑那一格。
 */
export function applySuggestion(form: AssistForm, s: AssistSuggestion): AssistForm {
  if (isEmptySuggestion(s)) return form;
  if (s.kind === "title") return { ...form, title: s.titles[0] };
  if (s.kind === "tags") return { ...form, tags: s.tags.join(", ") };
  return { ...form, content: s.content };
}

/** articles R1 原式（`busy || 空标题 || 空正文`）：既不放也不紧，建议不参与判定。 */
export function submitDisabled(busy: boolean, form: AssistForm): boolean {
  return busy || form.title.trim().length === 0 || form.content.trim().length === 0;
}

/** 建议区里 polish 的预览长度（码点）。 */
export const PREVIEW_CODEPOINTS = 240;

/**
 * 建议区预览：整篇正文回显会把表单撑成第二篇稿子（采纳前用户看的应是"改了哪一段"），
 * 但截断必须按码点——按 UTF-16 长度切会把 emoji 劈成半个，那才是真的把建议改坏了。
 */
export function previewText(text: string): string {
  const chars = Array.from(text);
  return chars.length <= PREVIEW_CODEPOINTS ? text : `${chars.slice(0, PREVIEW_CODEPOINTS).join("")}…`;
}
