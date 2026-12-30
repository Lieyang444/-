// 写作过程提示层（specs/articles R10，add-summary-and-inline-writing-hints tasks 2.1）。
// 本仓库 vitest 跑在 node 环境、无 jsdom（assist-form.test.ts 同判例），所以提示层的全部
// 判定都抽进 src/lib/writing-hints.ts 纯函数在这里钉死，组件只剩渲染。
// 本文件自己也不发网络：S10.1 的"零请求"靠两件事钉——(a) 对被测模块的源码断言，
// (b) 把全局 fetch 换成"一被调用就抛"的假件，然后跑完全部输入。两者都留着才有意义：
// 源码断言挡"以后有人 import 了 apiFetch"，假件挡"以后有人绕开 import 直接调 fetch"。
import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { MAX_TAGS } from "../src/lib/ai-assist";
import { en } from "../src/lib/copy/en";
import { zh } from "../src/lib/copy/zh";
import {
  HINT_CODES,
  MAX_BLOCK_CODEPOINTS,
  MAX_HINTS,
  MAX_HINT_TAGS,
  MIN_BODY_CODEPOINTS,
  hintCopyKey,
  writingHints,
} from "../src/lib/writing-hints";

/** 码点计数（不是 UTF-16 长度）：与后端 `codePointCount` 同一口径。 */
const cps = (s: string) => Array.from(s).length;

const TITLE = "Three quiet days in Beijing";

/** 造一段 n 码点的正文（单块，无空行）。 */
const body = (n: number) => "x".repeat(n);

// ---- S10.2 提示项值域：五种输入各自命中什么 ----

describe("writingHints：S10.2 的五种输入逐项命中", () => {
  it("① 无标题 + 正文 80 码点 ⇒ noTitle 与 shortBody 两条都命中", () => {
    expect(writingHints({ title: "", content: body(80), tags: [] })).toEqual([
      { code: "noTitle", level: "warn" },
      { code: "shortBody", level: "info" },
    ]);
  });

  it("② 正文含一个 900 码点的单一块 ⇒ 只命中 longBlock", () => {
    expect(writingHints({ title: TITLE, content: body(900), tags: [] })).toEqual([
      { code: "longBlock", level: "info" },
    ]);
  });

  it("③ tags 填 6 项 ⇒ 只命中 tooManyTags（阈值与 assist 的 MAX_TAGS 同源，不是另拍一个数）", () => {
    expect(MAX_TAGS).toBe(5);
    expect(MAX_HINT_TAGS).toBe(MAX_TAGS); // 同源钉：两处的数字不许各自漂移
    expect(writingHints({ title: TITLE, content: body(200), tags: ["a", "b", "c", "d", "e", "f"] })).toEqual([
      { code: "tooManyTags", level: "info" },
    ]);
  });

  it("④ 正文含 TODO ⇒ 只命中 placeholder（占位符留着发出去就是事故，所以是 warn）", () => {
    const content = `TODO: 补上地铁线路\n\n${body(200)}`;
    expect(writingHints({ title: TITLE, content, tags: [] })).toEqual([
      { code: "placeholder", level: "warn" },
    ]);
  });

  it("⑤ 标题齐、正文 600 码点、标签 3 项、无占位符 ⇒ 空数组（没病不硬凑一条提示）", () => {
    const content = `A quiet morning at Jingshan.\n\n${body(570)}`;
    expect(writingHints({ title: TITLE, content, tags: ["Food", "Views", "Family"] })).toEqual([]);
  });

  it("正文纯空白 ⇒ 只有 empty 一条 info（还没开写的人不该先收到「正文太短」）", () => {
    for (const blank of ["", "   ", "\n\n"]) {
      expect(writingHints({ title: "", content: blank, tags: [] })).toEqual([
        { code: "empty", level: "info" },
      ]);
    }
  });

  it("值域封闭：HINT_CODES 恰六值，任何输入产生的 code 都在其中", () => {
    expect([...HINT_CODES].sort()).toEqual([
      "empty",
      "longBlock",
      "noTitle",
      "placeholder",
      "shortBody",
      "tooManyTags",
    ]);
    const codes = new Set<string>();
    for (const input of sweepInputs()) writingHints(input).forEach((h) => codes.add(h.code));
    for (const code of codes) expect(HINT_CODES).toContain(code);
  });
});

// ---- 阈值边界成对钉（越界与不越界必须各测一侧，单侧断言等于没测）----

describe("阈值边界", () => {
  it("常量即 design 的阈值（改常量必须连文档一起改）", () => {
    expect(MIN_BODY_CODEPOINTS).toBe(120);
    expect(MAX_BLOCK_CODEPOINTS).toBe(800);
    expect(MAX_HINTS).toBe(4);
  });

  it("正文 119 码点报 shortBody；120 与 121 码点不报（判据是 <120，不是 ≤120）", () => {
    const codes = (n: number) => writingHints({ title: TITLE, content: body(n), tags: [] }).map((h) => h.code);
    expect(cps(body(119))).toBe(119);
    expect(codes(119)).toContain("shortBody");
    expect(codes(120)).not.toContain("shortBody");
    expect(codes(121)).not.toContain("shortBody");
  });

  it("单个块 800 码点不报；801 码点报 longBlock（emoji 按码点计，不按 code unit）", () => {
    const codes = (s: string) => writingHints({ title: TITLE, content: s, tags: [] }).map((h) => h.code);
    expect(cps("😀".repeat(800))).toBe(800);
    expect(codes("😀".repeat(800))).not.toContain("longBlock");
    expect(codes("😀".repeat(801))).toContain("longBlock");
  });

  it("整篇 900 码点但拆成两块各 ≤800 ⇒ 不报 longBlock（钉的是单块，不是总长）", () => {
    const content = `${body(450)}\n\n${body(450)}`;
    expect(cps(content)).toBe(902);
    expect(writingHints({ title: TITLE, content, tags: [] })).toEqual([]);
  });

  it("标签 5 个不报、6 个报（与后端 assist 的 tags 上限同值）", () => {
    const tags = (n: number) => Array.from({ length: n }, (_, i) => `t${i}`);
    expect(writingHints({ title: TITLE, content: body(200), tags: tags(5) })).toEqual([]);
    expect(writingHints({ title: TITLE, content: body(200), tags: tags(6) })).toHaveLength(1);
  });

  it("占位符四形态都命中，且正常正文里的 todo 单词不误伤", () => {
    const codes = (text: string) => writingHints({ title: TITLE, content: text, tags: [] }).map((h) => h.code);
    for (const marker of ["TODO", "TBD", "XXX", "[待补]"]) {
      expect(cps(`${body(60)}\n\n${marker}\n\n${body(60)}`)).toBeGreaterThanOrEqual(MIN_BODY_CODEPOINTS);
      expect(codes(`${body(60)}\n\n${marker}\n\n${body(60)}`)).toContain("placeholder");
    }
    expect(codes(`${body(60)}\n\n今天走了 todolist 里没写的胡同\n\n${body(60)}`)).not.toContain("placeholder");
  });
});

// ---- 条数上限与排序（提示的作用不是把编辑器变成红灯堆）----

describe("排序与条数上限", () => {
  it("四条同时命中 ⇒ 恰 4 条，warn 全部排在 info 之前", () => {
    const hints = writingHints({
      title: "",
      content: `TODO 补路线\n\n${body(900)}`,
      tags: ["a", "b", "c", "d", "e", "f"],
    });
    expect(hints).toEqual([
      { code: "noTitle", level: "warn" },
      { code: "placeholder", level: "warn" },
      { code: "longBlock", level: "info" },
      { code: "tooManyTags", level: "info" },
    ]);
  });

  it("任何输入都 ≤MAX_HINTS 条；同输入两次调用逐项相等（纯函数：无随机、无时间）", () => {
    for (const input of sweepInputs()) {
      const once = writingHints(input);
      expect(once.length).toBeLessThanOrEqual(MAX_HINTS);
      expect(writingHints(input)).toEqual(once);
    }
  });

  it("warn 恒在前（对每次扫描结果按 level 序列做单调性检查）", () => {
    for (const input of sweepInputs()) {
      const levels = writingHints(input).map((h) => (h.level === "warn" ? 0 : 1));
      expect(levels).toEqual([...levels].sort((a, b) => a - b));
    }
  });
});

// ---- S10.4 提示只提示：不携带正文片段、不改动入参 ----

describe("S10.4：提示是文案键，不是改写建议", () => {
  it("每条提示只有 code 与 level 两键，SHALL NOT 内嵌作者正文片段", () => {
    const sentinel = "SENTINEL-正文片段";
    const hints = writingHints({ title: "", content: `${sentinel}\n\nTODO`, tags: ["a", "b", "c", "d", "e", "f"] });
    expect(hints.length).toBeGreaterThan(0);
    for (const h of hints) {
      expect(Object.keys(h).sort()).toEqual(["code", "level"]);
      expect(JSON.stringify(h)).not.toContain(sentinel);
      expect(JSON.stringify(h)).not.toContain("TODO");
    }
  });

  it("入参不被改动（提示计算无副作用；写表单的唯一入口在 assist-form.applySuggestion）", () => {
    const input = { title: "", content: `TODO ${body(30)}`, tags: ["a", "b"] };
    // 冻结成语句用：input 的静态类型保持可变（否则传不进签名），运行时一改就抛
    Object.freeze(input.tags);
    Object.freeze(input);
    const snapshot = JSON.stringify(input);
    writingHints(input);
    expect(JSON.stringify(input)).toBe(snapshot);
  });

  it("每条提示都能查到中英两套文案（缺一条即红：提示层不许硬编码在组件里）", () => {
    for (const code of HINT_CODES) {
      const key = hintCopyKey(code);
      expect(Object.prototype.hasOwnProperty.call(en, key)).toBe(true);
      expect(Object.prototype.hasOwnProperty.call(zh, key)).toBe(true);
      expect(en[key].trim().length).toBeGreaterThan(0);
      expect(zh[key].trim().length).toBeGreaterThan(0);
    }
  });
});

// ---- S10.1 零网络（可证伪）----

describe("S10.1：提示层零网络、零配额", () => {
  const src = readFileSync(new URL("../src/lib/writing-hints.ts", import.meta.url), "utf8");

  it("源码里没有任何请求门面", () => {
    expect(src).not.toContain("apiFetch");
    expect(src).not.toContain("fetch(");
    expect(src).not.toContain("XMLHttpRequest");
    expect(src).not.toContain("localStorage"); // 持久化属开关面（assist-form），提示层不写存储
  });

  it("把 fetch 换成「一调用就抛」的假件后跑完全部输入，一次都没被打到", () => {
    const realFetch = globalThis.fetch;
    globalThis.fetch = (() => {
      throw new Error("writing-hints 发起了网络请求（S10.1 违约）");
    }) as unknown as typeof fetch;
    try {
      for (const input of sweepInputs()) expect(writingHints(input).length).toBeLessThanOrEqual(MAX_HINTS);
    } finally {
      globalThis.fetch = realFetch;
    }
  });
});

/** 一批覆盖各阈值两侧的输入，供"任何输入"型的不变量反复扫。 */
function sweepInputs() {
  const tags = (n: number) => Array.from({ length: n }, (_, i) => `t${i}`);
  return [
    { title: "", content: "", tags: [] },
    { title: "", content: body(119), tags: [] },
    { title: "", content: body(120), tags: tags(6) },
    { title: "t", content: `${body(801)}\n\nTODO`, tags: tags(6) },
    { title: "t", content: `TBD ${body(200)}`, tags: tags(5) },
    { title: "t", content: `${body(400)}\n\n[待补]`, tags: [] },
    { title: TITLE, content: `${body(300)}\n\nXXX`, tags: ["Food"] },
    { title: TITLE, content: `${body(300)}\n\n${body(300)}`, tags: ["Food", "Views"] },
  ];
}
