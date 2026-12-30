// 写作过程提示层（specs/articles R10）：由 {title, content, tags} 算出的本地启发式提示。
//
// 本模块的第一硬门是 **零模型调用、零配额**（S10.1）。它不是"尽量不调"，而是按构造不可能调：
// 这里只 import 一个类型（`CopyKey`，编译期即被抹掉），运行时一个依赖都没有。
// 为什么值得为此把阈值复制一份、而不是 `import { MAX_TAGS } from "./ai-assist"`——
// 那个模块本身就带着请求门面，一旦 import 进来，"提示层零网络"就退化成
// "运行时没走到那条分支"这种不可静态检查的断言。同源改由测试钉（writing-hints.test.ts
// 断言 `MAX_HINT_TAGS === MAX_TAGS`），依赖面与断言面各得其位。
// （S10.1 的源码断言就按字面查本文件，所以连注释里都不出现那些门面的名字。）
//
// 第二硬门是 R10 的"提示只提示"：返回体只有 `{code, level}`，文案走 copy 字典键（A1 同律），
// 于是提示既改不了表单（本模块不认识表单类型），也不会把作者正文片段带进文案。
import type { CopyKey } from "./copy/en";

export type HintLevel = "warn" | "info";

export type HintCode =
  | "noTitle"
  | "shortBody"
  | "longBlock"
  | "tooManyTags"
  | "placeholder"
  | "empty";

/** 一条提示：只有键名与级别，没有正文（S10.4 SHALL NOT 内嵌作者正文片段）。 */
export interface Hint {
  code: HintCode;
  level: HintLevel;
}

export interface WritingHintInput {
  title: string;
  content: string;
  tags: string[];
}

/** 正文短于这个码点数就提示（S10.2）。120 码点≈两三句话，够短到值得说一句。 */
export const MIN_BODY_CODEPOINTS = 120;
/** 单个 Markdown 块超过这个码点数就提示换段（S10.2）：一整屏不透气是移动端最常见的劝退形状。 */
export const MAX_BLOCK_CODEPOINTS = 800;
/** 标签数上限提示：与 assist 的 `MAX_TAGS`（= 后端 tags 写体上限）同值，测试钉同源。 */
export const MAX_HINT_TAGS = 5;
/** 一次最多给几条：提示的作用是提醒，不是把编辑器变成红灯堆。 */
export const MAX_HINTS = 4;

/**
 * 值域与发射顺序同源：数组顺序就是提示的产生顺序，`warn` 稳定排序后同类保持它。
 * `empty` 排在末位是因为它与其余几条互斥（正文一空就直接返回它），并不参与同场排序。
 */
export const HINT_CODES: readonly HintCode[] = [
  "noTitle",
  "shortBody",
  "longBlock",
  "tooManyTags",
  "placeholder",
  "empty",
];

const LEVEL: Record<HintCode, HintLevel> = {
  // warn＝会被发帖门拦下，或发出去就是事故；info＝可读性建议，不改也能发。
  noTitle: "warn", // R1 提交门：空标题不可提交
  placeholder: "warn", // TODO 留在正文里发出去，就是一条要撤回的帖子
  shortBody: "info",
  longBlock: "info",
  tooManyTags: "info",
  empty: "info",
};

/**
 * 占位符形态（S10.2）。`\b` 是必要的：没有它，"todolist"、"xxxing" 这类正常词会被误伤，
 * 而误报一次的代价是作者从此不信这条提示。中文形态只能按字面匹配（没有词边界可言）。
 */
const PLACEHOLDER = /\b(?:TODO|TBD|XXX)\b|\[待补\]/i;

/** 段落分隔：一个只含空白的空行算分块（Markdown 的段落语义，不是按 \n 硬切）。 */
const BLOCK_SEPARATOR = /\n\s*\n/;

function codePoints(s: string): number {
  return Array.from(s).length;
}

/**
 * 由当前草稿算出提示项。纯函数：无随机、无时间、不改动入参 ⇒ 同一输入两次调用逐项相等。
 * 空正文单列一支：还没开写的作者先收到"正文太短"是噪音，收到"开始写吧"才是提示。
 */
export function writingHints(input: WritingHintInput): Hint[] {
  const content = typeof input.content === "string" ? input.content : "";
  if (content.trim().length === 0) return [{ code: "empty", level: LEVEL.empty }];

  // 渲染路径上的函数，宁可多一行防御：调用方传进非数组也不能把编辑器整块炸掉
  const tags = Array.isArray(input.tags) ? input.tags : [];
  const title = typeof input.title === "string" ? input.title : "";
  const codes: HintCode[] = [];
  if (title.trim().length === 0) codes.push("noTitle");
  if (codePoints(content) < MIN_BODY_CODEPOINTS) codes.push("shortBody");
  if (content.split(BLOCK_SEPARATOR).some((b) => codePoints(b) > MAX_BLOCK_CODEPOINTS)) {
    codes.push("longBlock");
  }
  if (tags.length > MAX_HINT_TAGS) codes.push("tooManyTags");
  if (PLACEHOLDER.test(content)) codes.push("placeholder");

  // 稳定排序（V8 的 sort 稳定）：warn 恒在前，同级保持发射顺序，于是输出完全可预测
  return codes
    .map((code) => ({ code, level: LEVEL[code] }))
    .sort((a, b) => (a.level === b.level ? 0 : a.level === "warn" ? -1 : 1))
    .slice(0, MAX_HINTS);
}

/**
 * 提示 → copy 键（A1：本模块不认识文案，只认识键）。
 * 返回类型是模板字面量并集，字典里少任一键就编译不过——这条比运行时断言更早。
 */
export function hintCopyKey(code: HintCode): CopyKey {
  return `writingHints.${code}`;
}
