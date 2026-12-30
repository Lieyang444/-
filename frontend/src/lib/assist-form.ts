// 建议 → 表单值的映射 + 提交禁用谓词（specs/articles S9.9，tasks 7.4）+ 作者侧开关（R10，tasks 2.4）。
// 组件层零算术、零判定（ai-assist.ts 同律）：本模块是「AI 建议能不能改成用户的字」的唯一裁决面，
// 所以 S9.9 的四条硬门在这里按构造成立——
//   1. 只有一个写入口（`applySuggestion`），"请求发出/建议到达" 这类动作在本模块里根本没有对应函数，
//      也就没有任何路径能在用户点「采纳」之前把建议写进表单；
//   2. 一次采纳只写它负责的那一个键，其余两键逐字节原样返回（polish 不会顺手改标题，反之亦然）；
//   3. `submitDisabled` 是 articles R1 原式的唯一真值源，签名里就没有建议这个参数，
//      建议到达 SHALL NOT 影响提交按钮；
//   4. 采纳不落 `status`：本模块不认识 `status` 这个概念，发布永远只走 ArticleForm 的 submit 一条路。
// R10 的开关面（本文件下半部）不改写这条纪律：那几只函数的签名里都没有 AssistForm，
// 表单既进不去也就改不动（tests/assist-toggle.test.ts 把这一点钉成签名断言）。
// 纯函数另有一个好处：vitest 跑在 node 环境、零新 npm 包（design.md:73），这些门都能被单测钉死。
import type { AssistKind, AssistSuggestion } from "./ai-assist";
import type { Hint } from "./writing-hints";

/** 表单里被建议可能触碰的三个键（`cover` 与 `status` 一律不在其列）。 */
export interface AssistForm {
  readonly title: string;
  readonly content: string;
  readonly tags: string;
}

/** 四个按钮各自的 in-flight 位：一格忙不代表另三格忙。 */
export type AssistBusy = Record<AssistKind, boolean>;

export const IDLE_BUSY: AssistBusy = { title: false, tags: false, polish: false, summary: false };

/** 返回新对象（React 要引用变化才重渲染）；只改 `kind` 那一格。 */
export function withBusy(busy: AssistBusy, kind: AssistKind, value: boolean): AssistBusy {
  return { ...busy, [kind]: value };
}

/** 合法空形只有 `tags:[]`（`titles` 空是协议违规、`polish`/`summary` 空在解析层就抛）。 */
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
  if (s.kind === "summary") {
    // S9.10：摘要**没有表单落点**。`articles` 没有摘要列、R1 写体白名单不含 `summary`，
    // 写进 title/content/tags 任一栏都是把一个字段当成另一个字段用。返回同一引用而不是新对象，
    // 于是"采纳摘要"这条路径连一次多余的重渲染都不产生——摘要的全部职责就是被复制走。
    return form;
  }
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

// ---- R10 作者侧开关与面板迁移（specs/articles S10.3）----
//
// 三条设计约束决定了这一节的形状：
//   1. 存储**注入**而不是模块顶层直读 `localStorage`：顶层直读在 SSR 下直接炸，而且让
//      "隐私模式禁存储 / 配额写满"这类失败模式无法被测试触达（tests/assist-toggle.test.ts 就靠注入打它）。
//   2. 持久化失败一律**回落默认态**、不抛：作者关不关 AI 辅助，代价都不该落到发帖这条主流程上。
//      写失败只意味着下次进编辑页回到默认态，不值得为它弹一个错误。
//   3. 只认自己写过的两种值：认不出的值（手改、别的站点复用同一键）一律按默认态——
//      "把功能静默关掉"是最难被发现的失效，宁可给回默认态。
// 而开关本身仍然改不到表单：下面每一只函数的签名里都没有 `AssistForm`（测试钉成签名断言）。

/** 存储门面：只用到这两个方法，测试假件与 `globalThis.localStorage` 都塞得进来。 */
export interface StorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
}

/** 唯一的持久化键。键名只出现在这一处，组件不裸写字符串（两处各写一次必漂）。 */
export const ASSIST_ENABLED_KEY = "ai-assist-enabled";

/** 默认态＝开：R10 之前的现状就是"有 AI 辅助可用"，不该新增一道"先开开关才能用"。 */
export const DEFAULT_ASSIST_ENABLED = true;

/** 序列化：两种值、可往返。用 "1"/"0" 而不是 "true"/"false"，少一处大小写口径可漂。 */
export function serializeAssistEnabled(value: boolean): string {
  return value ? "1" : "0";
}

/** 反序列化：只认写过的两种值，其余（含 `null`/垃圾值）一律回落默认态。 */
export function parseAssistEnabled(raw: string | null): boolean {
  if (raw === "1") return true;
  if (raw === "0") return false;
  return DEFAULT_ASSIST_ENABLED;
}

/** 读当前选择。存储缺失或一碰就抛 ⇒ 默认态（读失败不是用户的错，也不该阻断表单）。 */
export function readAssistEnabled(store: StorageLike | null | undefined): boolean {
  try {
    return parseAssistEnabled(store ? store.getItem(ASSIST_ENABLED_KEY) : null);
  } catch {
    return DEFAULT_ASSIST_ENABLED;
  }
}

/** 写当前选择。返回是否真的落盘——调用方不用它做什么，只是别让"没写进去"这件事不可观测。 */
export function writeAssistEnabled(store: StorageLike | null | undefined, value: boolean): boolean {
  if (!store) return false;
  try {
    store.setItem(ASSIST_ENABLED_KEY, serializeAssistEnabled(value));
    return true;
  } catch {
    return false;
  }
}

/**
 * 浏览器存储适配器。取属性本身也可能抛（部分浏览器在禁用站点存储时连 `localStorage` 的 getter
 * 都禁），所以整个取用过程包在 try 里——失败就返回 `null`，让上面两只函数走默认态。
 * 组件只经由此函数碰存储，于是"键名与存储真值源只有一处"这条能被源码断言钉住。
 */
export function browserStorage(): StorageLike | null {
  try {
    const store = globalThis.localStorage;
    if (!store) return null;
    return {
      getItem: (key: string) => store.getItem(key),
      setItem: (key: string, value: string) => store.setItem(key, value),
    };
  } catch {
    return null;
  }
}

/** 切换本身是纯函数：状态迁移的规则也要能被单测钉，不能只活在 onClick 里。 */
export function toggleAssistEnabled(value: boolean): boolean {
  return !value;
}

/**
 * 建议面这一块状态放在一起：`enabled` 决定渲不渲染，`busy` 是四个按钮的 in-flight，
 * `suggestion` 是唯一那条已到达的建议。放在一起是为了让"切换时旧建议必须一起撤下"
 * 成为一次状态迁移（S10.3），而不是组件里两个 setState 的巧合顺序。
 */
export interface AssistPanel {
  readonly enabled: boolean;
  readonly busy: AssistBusy;
  readonly suggestion: AssistSuggestion | null;
}

/** 初始面板：没有建议、四格全闲（不带着上一稿的建议开新页面）。 */
export function initialPanel(enabled: boolean): AssistPanel {
  return { enabled, busy: IDLE_BUSY, suggestion: null };
}

/**
 * 切换开关：只动 `enabled`，并把已展示的旧建议一并撤下。
 * 为什么顺手清空建议——S10.3 收的是"不留看不见但仍生效的残留"：按钮面收起而建议还挂在 state 里，
 * 下次打开就会弹出一条基于**切换前**那份草稿的旧建议，那才是真的吓人。
 * `busy` 一格都不动：切换不是一个进行中的请求，把别的按钮点成忙是凭空造状态。
 */
export function toggleAssistPanel(panel: AssistPanel): AssistPanel {
  return { enabled: !panel.enabled, busy: panel.busy, suggestion: null };
}

/** 关闭态连提示层一起撤下（S10.3：不渲染建议区与提示层）。渲染面只管拿到什么渲什么。 */
export function visibleHints(enabled: boolean, hints: Hint[]): Hint[] {
  return enabled ? hints : [];
}
