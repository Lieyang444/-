// 作者侧开关与写作提示层的可判定口径（specs/articles R10：S10.3 双向钉、S10.4 只提示不改字）。
//
// 为什么另开一个文件、而不是把 R10 的断言塞进 assist-form.test.ts：那边的红是"规格从三 kind
// 扩到四 kind"的既有钉同步（改完当下就该绿），这边的红是"能力还不存在"（命名导入直接链接失败、
// 逐条红）。两种红混在一次运行里就分不清"红得对"和"红得可疑"。
//
// 本仓库 vitest 跑在 node 环境、零新 npm 包（design.md:73）⇒ 开关面全部做成**注入 storage 的
// 纯函数**：真 localStorage 在 node 里根本不存在，而注入之后"存储一碰就抛"这条失败模式才可测
// ——它不是臆想的边界（隐私模式禁存储、配额写满都会抛），且它的后果必须落在"不影响发帖"上。
// 组件接线面沿用 S10.1 的源码断言判例（readFileSync 按字面查组件），无 jsdom 就不假装能渲染。
import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import {
  ASSIST_ENABLED_KEY,
  DEFAULT_ASSIST_ENABLED,
  IDLE_BUSY,
  initialPanel,
  parseAssistEnabled,
  readAssistEnabled,
  serializeAssistEnabled,
  submitDisabled,
  toggleAssistEnabled,
  toggleAssistPanel,
  visibleHints,
  withBusy,
  writeAssistEnabled,
  type AssistForm,
  type AssistPanel,
  type StorageLike,
} from "../src/lib/assist-form";
import { writingHints, type Hint } from "../src/lib/writing-hints";
import { splitTags } from "../src/lib/posts";
import type { AssistSuggestion } from "../src/lib/ai-assist";

/** 摘要建议：本文件只用它当"建议区里有东西"的证据，S9.10 的写表单面在 assist-form.test.ts。 */
const SUMMARY: AssistSuggestion = { kind: "summary", summary: "Four checks fix most failures." };
/** 一份无标题、正文只有 40 码点的草稿：必然出提示，用来验"提示 ≠ 拦截"。 */
const MESSY = "x".repeat(40);

/** 注入用存储假件：记下写入序列，"只写这一条键"才是可判定断言而不是感觉。 */
function fakeStore(initial: Record<string, string> = {}) {
  const map = new Map(Object.entries(initial));
  const writes: string[] = [];
  return {
    writes,
    peek: (k: string): string | null => map.get(k) ?? null,
    getItem: (k: string): string | null => map.get(k) ?? null,
    setItem: (k: string, v: string): void => {
      writes.push(`${k}=${v}`);
      map.set(k, v);
    },
  };
}

/** 隐私模式禁存储 / 配额写满：一碰就抛。 */
const HOSTILE: StorageLike = {
  getItem() {
    throw new Error("SecurityError: storage is disabled");
  },
  setItem() {
    throw new Error("QuotaExceededError");
  },
};

const DRAFTS: AssistForm[] = [
  { title: "", content: "", tags: "" },
  { title: "   ", content: "a body", tags: "Food" },
  { title: "A title", content: "   \n ", tags: "" },
  { title: "A title", content: "a body", tags: "A, B, C, D, E, F" },
];

// ---- S10.3 之一：开关有默认态、且能被持久化记住 ----

describe("开关的默认态与持久化（注入 storage）", () => {
  it("什么都没记过 ⇒ 开启（默认态等于 R10 之前的现状，不新造一道「先开开关才能用」）", () => {
    expect(DEFAULT_ASSIST_ENABLED).toBe(true);
    expect(readAssistEnabled(fakeStore())).toBe(true);
  });

  it("序列化只认两种值，且往返恒等（写进去的必须能读回来，包括 false）", () => {
    for (const value of [true, false]) {
      expect(parseAssistEnabled(serializeAssistEnabled(value))).toBe(value);
    }
    expect(parseAssistEnabled(null)).toBe(true);
    expect(parseAssistEnabled(serializeAssistEnabled(false))).toBe(false);
  });

  it("认不出的值一律按默认态（手改出来的垃圾值不该把一个功能静默关掉）", () => {
    for (const junk of ["", "0 ", "false", "maybe", "ON", "2"]) {
      expect(parseAssistEnabled(junk)).toBe(DEFAULT_ASSIST_ENABLED);
    }
  });

  it("写一次只动一条键，键名来自常量（组件里不出现裸字符串键，否则两处会漂）", () => {
    const store = fakeStore();
    expect(writeAssistEnabled(store, false)).toBe(true);
    expect(store.writes).toEqual([`${ASSIST_ENABLED_KEY}=0`]);
    expect(readAssistEnabled(store)).toBe(false);
    expect(ASSIST_ENABLED_KEY.trim().length).toBeGreaterThan(0);
  });

  it("「重新进入编辑页后仍成立」＝新读一次同一个存储就是那个值（持久化的可判定形式）", () => {
    const store = fakeStore();
    writeAssistEnabled(store, false);
    expect(readAssistEnabled(fakeStore({ [ASSIST_ENABLED_KEY]: store.peek(ASSIST_ENABLED_KEY) ?? "" }))).toBe(false);
  });

  it("存储不可用（隐私模式/配额满/SSR 无 window）⇒ 回落默认态且不抛（持久化失败不许影响发帖）", () => {
    expect(readAssistEnabled(HOSTILE)).toBe(DEFAULT_ASSIST_ENABLED);
    expect(() => writeAssistEnabled(HOSTILE, false)).not.toThrow();
    expect(writeAssistEnabled(HOSTILE, false)).toBe(false);
    for (const absent of [undefined, null]) {
      expect(readAssistEnabled(absent)).toBe(DEFAULT_ASSIST_ENABLED);
      expect(writeAssistEnabled(absent, false)).toBe(false);
    }
  });

  it("切换函数双向可达且两次回原（纯函数，不藏状态）", () => {
    expect(toggleAssistEnabled(true)).toBe(false);
    expect(toggleAssistEnabled(false)).toBe(true);
    expect(toggleAssistEnabled(toggleAssistEnabled(true))).toBe(true);
  });
});

// ---- S10.3 之二：关闭态把已展示的旧建议一并撤下 ----

describe("面板状态迁移：切换只动 enabled 与 suggestion", () => {
  const onWithSuggestion: AssistPanel = {
    enabled: true,
    busy: withBusy(IDLE_BUSY, "summary", true),
    suggestion: SUMMARY,
  };

  it("初始面板：busy 全灭、没有建议（不带着上一稿的建议开新页面）", () => {
    expect(initialPanel(true)).toEqual({ enabled: true, busy: IDLE_BUSY, suggestion: null });
    expect(initialPanel(false).enabled).toBe(false);
  });

  it("关掉 ⇒ 旧建议撤下、busy 一格都不动、传入对象不被改（不留「看不见但仍生效」的残留）", () => {
    const off = toggleAssistPanel(onWithSuggestion);
    expect(off.enabled).toBe(false);
    expect(off.suggestion).toBeNull();
    expect(off.busy).toEqual(onWithSuggestion.busy);
    expect(onWithSuggestion.suggestion).toBe(SUMMARY); // 原对象仍是原对象
    expect(onWithSuggestion.enabled).toBe(true);
  });

  it("关→开：建议仍是空的（重新打开不该把上一版建议复活）", () => {
    const back = toggleAssistPanel(toggleAssistPanel(onWithSuggestion));
    expect(back.enabled).toBe(true);
    expect(back.suggestion).toBeNull();
    expect(back.busy).toEqual(onWithSuggestion.busy);
  });

  it("提示层同理：关闭态拿到的是空数组（渲染面无需自己判断开关）", () => {
    const hints: Hint[] = writingHints({ title: "", content: MESSY, tags: [] });
    expect(hints.length).toBeGreaterThan(0);
    expect(visibleHints(false, hints)).toEqual([]);
    expect(visibleHints(true, hints)).toEqual(hints);
    expect(visibleHints(false, [])).toEqual([]);
  });
});

// ---- S10.3 之三：提交门双向钉 ----

/** R1 原式的独立复算（oracle）：拿函数自比自是空转，必须跟规格里的式子对表。 */
const r1Gate = (busy: boolean, f: AssistForm) =>
  busy || f.title.trim().length === 0 || f.content.trim().length === 0;

describe("提交门不因开关而放宽或收紧", () => {
  it("开/关两态下各判一次：两个入参都与开关无关，判定必然等于 R1 原式", () => {
    for (const draft of DRAFTS) {
      for (const submitBusy of [true, false]) {
        // 开态带着一格在跑的 busy 与一条已到达的摘要建议；关态由切换得到
        const on: AssistPanel = { enabled: true, busy: withBusy(IDLE_BUSY, "title", true), suggestion: SUMMARY };
        const off = toggleAssistPanel(on);
        // 切换没动 busy ⇒ 两态能喂给提交门的 busy 与 form 完全同源，于是两态判定必然相等：
        // 这里逐次与 R1 原式对表，相等就同时钉住了"不放"与"不紧"两个方向。
        expect(off.busy).toEqual(on.busy);
        expect(submitDisabled(submitBusy, draft)).toBe(r1Gate(submitBusy, draft));
      }
    }
  });

  it("提交门的入参面就只有 {busy, form}（开关根本没有入口，这是上一条不空转的前提）", () => {
    expect(submitDisabled.length).toBe(2);
    const src = readFileSync(new URL("../src/lib/assist-form.ts", import.meta.url), "utf8");
    const body = src.slice(src.indexOf("export function submitDisabled"));
    const fnBody = body.slice(0, body.indexOf("\n}") + 2);
    expect(fnBody.length).toBeGreaterThan(0);
    for (const leak of ["enabled", "panel", "Panel", "localStorage", "hint", "Hint", "writingHints"]) {
      expect(fnBody).not.toContain(leak);
    }
  });

  it("R10 新增的每个导出都接不到表单（签名面钉：开关物理上改不到 title/content/tags）", () => {
    // 元数是"有没有把表单递进去"的机械代理：toggleAssistPanel 只拿得到 panel，
    // 持久化那几只只拿得到 storage/布尔——没有 form 进得去，也就没有字段改得动。
    expect(toggleAssistPanel.length).toBe(1);
    expect(initialPanel.length).toBe(1);
    expect(toggleAssistEnabled.length).toBe(1);
    expect(parseAssistEnabled.length).toBe(1);
    expect(serializeAssistEnabled.length).toBe(1);
    expect(readAssistEnabled.length).toBe(1);
    expect(writeAssistEnabled.length).toBe(2);
    expect(visibleHints.length).toBe(2);
  });
});

// ---- S10.4：提示只提示，不改一个字段 ----

describe("提示存在与否不改变表单与提交门", () => {
  it("对每份草稿算完提示后，表单逐字段相等、提交门仍等于 R1 原式（提示计算无副作用）", () => {
    for (const draft of DRAFTS) {
      const before = JSON.stringify(draft);
      const hints = visibleHints(
        true,
        writingHints({ ...draft, tags: splitTags(draft.tags) }),
      );
      expect(JSON.stringify(draft)).toBe(before);
      expect(hints.length).toBeLessThanOrEqual(4);
      expect(submitDisabled(false, draft)).toBe(r1Gate(false, draft));
    }
  });

  it("提示不产生任何建议、也不产生任何请求（本文件全程没有 fetch 假件可被打）", () => {
    const store = fakeStore();
    writeAssistEnabled(store, false);
    const hints = visibleHints(readAssistEnabled(store), writingHints({ title: "T", content: MESSY, tags: [] }));
    expect(hints).toEqual([]);
    expect(store.writes).toHaveLength(1); // 提示重算一次都不写存储
  });
});

// ---- 组件接线面（无 jsdom ⇒ 钉真值源，不钉渲染）----

describe("ArticleForm.tsx 接线（R10 的四值 / 开关 / 提示层）", () => {
  const src = readFileSync(new URL("../src/components/ArticleForm.tsx", import.meta.url), "utf8");

  it("四个 kind 都在按钮面上（漏一个就是第四 kind 只有后端没有入口）", () => {
    expect(src).toMatch(/\[\s*"title",\s*"tags",\s*"polish",\s*"summary"\s*\]/);
    expect(src).toContain("aiAssist.summary");
  });

  it("开关读写都走 lib 的函数，键名不在组件里裸写（持久化真值源只有一处）", () => {
    expect(src).toContain("readAssistEnabled(");
    expect(src).toContain("writeAssistEnabled(");
    expect(src).not.toMatch(/localStorage\s*\.\s*(getItem|setItem)/);
    expect(src).not.toContain(ASSIST_ENABLED_KEY);
  });

  it("提示层与提交错误面分开：status 一处、alert 一处（提示不该抢错误的播报位）", () => {
    // 锚在元素标签上而不是"这两个词在文件里各出现一次"：按字面数属性写法会被注释误伤
    // （本文件第一版就是这么红的），而"哪个元素带哪种 live region 语义"才是要钉的东西。
    expect(src.match(/<div role="status"/g)).toHaveLength(1);
    expect(src.match(/<p role="alert"/g)).toHaveLength(1);
    expect(src).toMatch(/<p role="alert"[^>]*>\s*\{tt\(errorKey\)\}/); // 错误面只渲染错误文案
    expect(src).toContain("hintCopyKey(");
  });

  it("关闭态不渲染建议面与提示层（开关为假时两条面都不出现）", () => {
    expect(src).toMatch(/\.enabled\s*&&|\.enabled\s*\?/);
    expect(src).toContain("visibleHints(");
  });
});
