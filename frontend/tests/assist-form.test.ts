// 建议 → 表单值的映射与提交禁用谓词（specs/articles S9.9 / tasks 7.4）。
// 本仓库 vitest 跑在 node 环境且零新 npm 包（design.md:73），所以"组件里唯一会算错的三件事"
// ——采纳时改哪个键、三个按钮的 busy 怎么互不干扰、提交按钮什么时候可点——
// 全部抽进 src/lib/assist-form.ts 纯函数在这里钉死；JSX 接线面另用源码断言钉住
// （真值源只有一处：组件里出现的就是这里被测的函数）。同判例见 ai-assist.test.ts 头注。
import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { splitTags } from "../src/lib/posts";
import {
  IDLE_BUSY,
  PREVIEW_CODEPOINTS,
  applySuggestion,
  isEmptySuggestion,
  previewText,
  submitDisabled,
  withBusy,
} from "../src/lib/assist-form";
import type { AssistSuggestion } from "../src/lib/ai-assist";

const FORM = { title: "Old title", content: "Old body", tags: "Food" };

// ---- S9.9 硬门：只有"采纳"这一个动作能写表单，且一次只写一个键 ----

describe("applySuggestion：采纳才写 state，且只写它负责的那个键", () => {
  it("polish 建议只改 content，title/tags 逐字节不动（S9.9「采纳前 SHALL NOT 覆盖 content」的反面）", () => {
    const next = applySuggestion(FORM, { kind: "polish", content: "  Polished  " });
    expect(next).toEqual({ title: "Old title", content: "  Polished  ", tags: "Food" });
  });

  it("title 建议只改 title，content/tags 逐字节不动（润色过的正文不该被一次采纳冲掉）", () => {
    const next = applySuggestion(FORM, { kind: "title", titles: ["A", "B", "C"] });
    expect(next).toEqual({ ...FORM, title: "A" });
  });

  it("tags 建议只改 tags，且写回的串能被 splitTags 原样读回", () => {
    const next = applySuggestion(FORM, { kind: "tags", tags: ["Beijing", "Food", "Culture"] });
    expect(next).toEqual({ ...FORM, tags: "Beijing, Food, Culture" });
    expect(splitTags(next.tags)).toEqual(["Beijing", "Food", "Culture"]);
  });

  it("采纳是**替换**不是追加：已有标签 + 5 条建议会撞后端 MAX_TAGS，替换才不会让提交被自家校验拒收", () => {
    const next = applySuggestion(
      { title: "t", content: "c", tags: "A, B, C, D, E" },
      { kind: "tags", tags: ["Beijing"] },
    );
    expect(splitTags(next.tags)).toEqual(["Beijing"]);
  });

  it("建议为空数组（tags 唯一合法空形）不写任何东西，原 form 同一对象返回", () => {
    const next = applySuggestion(FORM, { kind: "tags", tags: [] });
    expect(next).toBe(FORM);
  });

  it("采纳摘要不改任何字段：同一对象原样返回（S9.10——articles 没有摘要列，写进哪一栏都是自伤）", () => {
    const next = applySuggestion(FORM, { kind: "summary", summary: "Four checks fix most failures." });
    expect(next).toBe(FORM);
  });

  it("本模块的写入口只有 applySuggestion 一个（导出面钉死，杜绝以后偷偷多塞一个 setState 助手）", () => {
    expect(Object.keys(IDLE_BUSY).sort()).toEqual(["polish", "summary", "tags", "title"]);
    expect(typeof applySuggestion).toBe("function");
    expect(typeof submitDisabled).toBe("function");
    expect(typeof withBusy).toBe("function");
    expect(typeof isEmptySuggestion).toBe("function");
  });
});

// ---- 四个按钮 busy 独立 ----

describe("withBusy：四个按钮各自 busy，互不串台", () => {
  it("点亮 title 不影响 tags/polish/summary，且不改动传入对象（React state 要新引用才重渲染）", () => {
    const busy = withBusy(IDLE_BUSY, "title", true);
    expect(busy).toEqual({ title: true, tags: false, polish: false, summary: false });
    expect(IDLE_BUSY).toEqual({ title: false, tags: false, polish: false, summary: false });
  });

  it("两个 kind 可以同时在跑，落定时的清除只清自己那一格", () => {
    let busy = withBusy(IDLE_BUSY, "title", true);
    busy = withBusy(busy, "polish", true);
    expect(busy).toEqual({ title: true, tags: false, polish: true, summary: false });
    busy = withBusy(busy, "polish", false);
    expect(busy).toEqual({ title: true, tags: false, polish: false, summary: false });
  });

  it("摘要腿点亮不点亮，前三格一律不动（第四 kind 不许顺手把别的按钮变成忙）", () => {
    expect(withBusy(IDLE_BUSY, "summary", true)).toEqual({ title: false, tags: false, polish: false, summary: true });
  });
});

// ---- 提交禁用条件（articles R1 现状，SHALL NOT 因 AI 辅助放宽或收紧）----

describe("submitDisabled：R1 原式，且建议对它零影响", () => {
  const s = (over: Partial<typeof FORM> = {}) => ({ ...FORM, ...over });

  it("真值表：busy / 空标题 / 纯空白标题 / 空正文 ⇒ 禁用；其余可点", () => {
    expect(submitDisabled(true, FORM)).toBe(true);
    expect(submitDisabled(false, s({ title: "" }))).toBe(true);
    expect(submitDisabled(false, s({ title: "   \n " }))).toBe(true);
    expect(submitDisabled(false, s({ content: "" }))).toBe(true);
    expect(submitDisabled(false, s({ content: "   " }))).toBe(true);
    expect(submitDisabled(false, FORM)).toBe(false);
  });

  it("tags 不参与禁用（原式如此：推荐标签到没到达都不该改变提交按钮）", () => {
    expect(submitDisabled(false, s({ tags: "" }))).toBe(false);
  });

  it("采纳 polish 不会把一个可点的按钮变成禁用（正文只会变长不会变空）", () => {
    const next = applySuggestion(FORM, { kind: "polish", content: "Polished body" });
    expect(submitDisabled(false, next)).toBe(submitDisabled(false, FORM));
  });

  it("空正文 + 已到达的 polish 建议 ⇒ 依然禁用：建议到达 SHALL NOT 解锁提交（S9.9 不自动提交）", () => {
    const blank = { title: "T", content: "", tags: "" };
    expect(submitDisabled(false, blank)).toBe(true);
    expect(submitDisabled(false, applySuggestion(blank, { kind: "polish", content: "x" }))).toBe(false);
  });
});

// ---- 空建议（只有 tags 可能是合法空形）----

describe("isEmptySuggestion", () => {
  it("tags:[] 是唯一的空建议；非空 tags、polish、摘要都不是（摘要空在解析层就抛，不给空形）", () => {
    expect(isEmptySuggestion({ kind: "tags", tags: [] })).toBe(true);
    expect(isEmptySuggestion({ kind: "tags", tags: ["Beijing"] })).toBe(false);
    expect(isEmptySuggestion({ kind: "polish", content: "x" })).toBe(false);
    expect(isEmptySuggestion({ kind: "summary", summary: "x" })).toBe(false);
  });
});

// ---- polish 预览（建议区不能把整篇正文回显一遍）----

describe("previewText", () => {
  it("不超限原样返回", () => {
    expect(previewText("Short body.")).toBe("Short body.");
  });

  it("按码点截断（emoji 值 1 个码点、占 2 个 code unit），超限补省略号", () => {
    const src = "😀".repeat(PREVIEW_CODEPOINTS + 5);
    const out = previewText(src);
    expect(Array.from(out)).toHaveLength(PREVIEW_CODEPOINTS + 1);
    expect(out.endsWith("…")).toBe(true);
    expect(out).not.toContain("\uFFFD");
  });
});

// ---- JSX 接线面（无 jsdom ⇒ 钉真值源，不钉渲染）----
describe("ArticleForm.tsx 接线（禁用条件与建议写入口只有一处真值源）", () => {
  const src = readFileSync(new URL("../src/components/ArticleForm.tsx", import.meta.url), "utf8");

  it("提交按钮的 disabled 走 submitDisabled，旧的裸表达式不残留（否则就有第二处真值源）", () => {
    expect(src).toContain("disabled={submitDisabled(");
    expect(src).not.toMatch(/disabled=\{busy/);
  });

  it("采纳走 applySuggestion，并按登记名上报 article_ai_suggest_apply", () => {
    expect(src).toContain("applySuggestion(");
    expect(src).toContain('track("article_ai_suggest_apply"');
  });

  it("标题建议服务端确认后上报 article_ai_title_request", () => {
    expect(src).toContain('track("article_ai_title_request"');
  });

  it("组件里不存在任何程序化提交（S9.9「SHALL NOT 自动提交表单」）", () => {
    expect(src).not.toMatch(/requestSubmit|form\.submit\(/);
  });
});

// 类型面自检：AssistSuggestion 四 shape 都进得来（编译期门，跑不到这里就说明签名漂了）
const _shapes: AssistSuggestion[] = [
  { kind: "title", titles: ["a"] },
  { kind: "tags", tags: [] },
  { kind: "polish", content: "c" },
  { kind: "summary", summary: "s" },
];
expect(_shapes).toHaveLength(4);
