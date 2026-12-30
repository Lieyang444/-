// 发帖 AI 写作辅助（add-ai-writing-and-attraction-tools R9）逻辑层测试。
// 本仓库 vitest 跑在 node 环境（无 jsdom），所以"唯一会算错的东西"——请求体白名单、
// 四种 kind 的响应形状、越界建议丢弃、8000 码点先行拦截——全部抽进 src/lib/ai-assist.ts
// 纯函数在这里钉死；按钮/建议条的 JSX 由 typecheck + 活体取证覆盖（engagement.test.ts 同判例）。
// A1 纪律照旧：错误面只按 code 映射文案，message 一个字都不参与判定。
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "../src/lib/api";
import {
  ASSIST_PATH,
  CONTENT_TOO_LONG,
  MAX_CONTENT_CODEPOINTS,
  assistBody,
  assistErrorKey,
  isContentTooLong,
  parseAssistData,
  requestAssist,
} from "../src/lib/ai-assist";

// ---- 请求体装配：白名单 {kind,title,content}，未登记键 SHALL NOT 出现在体里 ----

describe("assistBody：请求体白名单（specs/articles S9.3 未登记键 ⇒ 400）", () => {
  it("title 为空 ⇒ 恰发 {kind,content} 两键（可空键不发空串占位）", () => {
    const body = assistBody("title", "", "# my draft");
    expect(Object.keys(body).sort()).toEqual(["content", "kind"]);
    expect(body).toEqual({ kind: "title", content: "# my draft" });
  });

  it("title 为纯空白同样视为缺省（服务端 content 纯空白也按缺省判，不给它半个键）", () => {
    expect(assistBody("polish", "   \n ", "body")).toEqual({ kind: "polish", content: "body" });
  });

  it("title 非空 ⇒ 恰三键，顺序无关但键集固定", () => {
    const body = assistBody("polish", "  Hello  ", "body");
    expect(Object.keys(body).sort()).toEqual(["content", "kind", "title"]);
    expect(body.title).toBe("  Hello  "); // 原样交后端裁决，前端不做 trim 语义
  });

  it("调用方多塞的字段（status/model/id）一个都不进体——白名单按构造成立", () => {
    const sneaky = { kind: "tags", title: "", content: "c", status: "published", model: "gpt-9" };
    const body = assistBody(
      sneaky.kind as "tags",
      sneaky.title,
      sneaky.content,
    );
    expect(Object.keys(body).sort()).toEqual(["content", "kind"]);
    expect(body).not.toHaveProperty("status");
    expect(body).not.toHaveProperty("model");
  });
});

// ---- 8000 码点先行拦截：与服务端同阈值，避免白跑一次网络 ----

describe("isContentTooLong：码点计数（不是 UTF-16 长度）", () => {
  it("常量与后端 app.ai.assist.max-content-codepoints 同值", () => {
    expect(MAX_CONTENT_CODEPOINTS).toBe(8000);
  });

  it("恰好 8000 码点放行（边界不提前拦）", () => {
    expect(isContentTooLong("x".repeat(8000))).toBe(false);
  });

  it("8001 码点拦下", () => {
    expect(isContentTooLong("x".repeat(8001))).toBe(true);
  });

  it("8000 个非 BMP 字符（emoji）放行：按码点计数，UTF-16 长度 16000 不算超限", () => {
    const s = "😀".repeat(8000);
    expect(s.length).toBe(16000);
    expect(isContentTooLong(s)).toBe(false);
    expect(isContentTooLong("😀".repeat(8001))).toBe(true);
  });
});

// ---- 三种 kind 的响应形状（S9.2）+ 越界项丢弃（S9.1 / S9.8）----

describe("parseAssistData：三种响应形状各自固定", () => {
  it("kind=title：≤3 条、每条 ≤200 码点，超限那条丢弃而非原样回传（S9.1）", () => {
    const out = parseAssistData("title", {
      kind: "title",
      titles: ["Good", "x".repeat(201), "Better", "Best", "Extra"],
    });
    expect(out).toEqual({ kind: "title", titles: ["Good", "Better", "Best"] });
  });

  it("kind=title：非字符串项与空白项丢弃（不渲染成空建议条）", () => {
    const out = parseAssistData("title", { kind: "title", titles: ["Ok", 42, null, "   ", {}, "Ok2"] });
    expect(out).toEqual({ kind: "title", titles: ["Ok", "Ok2"] });
  });

  it("kind=title：全部越界 ⇒ 抛（协议违规不演成成功；空建议只在 tags 侧是合法成功）", () => {
    expect(() => parseAssistData("title", { kind: "title", titles: ["x".repeat(201)] })).toThrow();
    expect(() => parseAssistData("title", { kind: "title", titles: [] })).toThrow();
    expect(() => parseAssistData("title", { kind: "title" })).toThrow();
    expect(() => parseAssistData("title", { kind: "title", titles: "Good" })).toThrow();
  });

  it("kind=tags：≤5 项，越界项丢弃不报错（S9.8 取值域裁决在服务端字典侧）", () => {
    const out = parseAssistData("tags", {
      kind: "tags",
      tags: ["food", "culture", "history", "nature", "city", "photography"],
    });
    expect(out).toEqual({ kind: "tags", tags: ["food", "culture", "history", "nature", "city"] });
  });

  it("kind=tags：空数组是合法成功（服务端不发 null、不自造标签补位），非字符串项丢弃", () => {
    expect(parseAssistData("tags", { kind: "tags", tags: [] })).toEqual({ kind: "tags", tags: [] });
    expect(parseAssistData("tags", { kind: "tags", tags: ["food", "", 7, null] })).toEqual({
      kind: "tags",
      tags: ["food"],
    });
    expect(() => parseAssistData("tags", { kind: "tags", tags: null })).toThrow();
  });

  it("kind=polish：恰 {kind,content} 两键形状，content 原样出（采纳与否由用户决定，S9.9）", () => {
    expect(parseAssistData("polish", { kind: "polish", content: "# Polished\n\nText" })).toEqual({
      kind: "polish",
      content: "# Polished\n\nText",
    });
  });

  it("kind=polish：非字符串 / 纯空白 content 抛（不给表单塞一个假成功）", () => {
    expect(() => parseAssistData("polish", { kind: "polish", content: "" })).toThrow();
    expect(() => parseAssistData("polish", { kind: "polish", content: "  \n " })).toThrow();
    expect(() => parseAssistData("polish", { kind: "polish", content: 42 })).toThrow();
  });

  it("响应 kind 与请求 kind 不符 ⇒ 抛（形状漂移是契约错位，不是「另一种建议」）", () => {
    expect(() => parseAssistData("title", { kind: "tags", tags: ["food"] })).toThrow();
    expect(() => parseAssistData("polish", { kind: "title", titles: ["Good"] })).toThrow();
  });

  it("多余键（id/createdAt 等暗示落库的键）忽略，不进建议（A1：只认声明字段）", () => {
    const out = parseAssistData("title", { kind: "title", titles: ["Good"], id: "a1", createdAt: "x" });
    expect(out).toEqual({ kind: "title", titles: ["Good"] });
    expect(out).not.toHaveProperty("id");
  });

  it("data 不是对象 ⇒ 抛", () => {
    for (const bad of [null, undefined, "title", 5, ["title"]]) {
      expect(() => parseAssistData("title", bad)).toThrow();
    }
  });
});

// ---- 第四 kind summary（add-summary-and-inline-writing-hints R9 / S9.2 / S9.10）----

describe("summary：第四 kind 复用同一条请求面，但形状只认 {kind,summary}", () => {
  it("四种 kind 的请求体白名单同形：{kind,title,content}，摘要腿不多不少一个键（S9.3）", () => {
    for (const kind of ["title", "tags", "polish", "summary"] as const) {
      expect(Object.keys(assistBody(kind, "T", "c")).sort()).toEqual(["content", "kind", "title"]);
      expect(assistBody(kind, "   ", "c")).toEqual({ kind, content: "c" });
    }
  });

  it("摘要响应形状恰 {kind,summary}；同体里混进的 content/titles 一律忽略（S9.2 不得混合键集）", () => {
    const out = parseAssistData("summary", {
      kind: "summary",
      summary: "Four checks fix most card-binding failures.",
      content: "SHOULD-BE-IGNORED",
      titles: ["SHOULD-BE-IGNORED"],
    });
    expect(out).toEqual({ kind: "summary", summary: "Four checks fix most card-binding failures." });
    expect(Object.keys(out).sort()).toEqual(["kind", "summary"]);
  });

  it("摘要文本原样出、前端不裁剪：截断是服务端的语义（半句摘要比没有摘要更糟，S9.4 同律）", () => {
    const long = "y".repeat(500);
    expect(parseAssistData("summary", { kind: "summary", summary: long })).toEqual({
      kind: "summary",
      summary: long,
    });
  });

  it("空白 / 非字符串摘要 ⇒ 抛（不给建议区一个假成功；摘要没有合法空形）", () => {
    for (const bad of ["", "  \n ", 42, null, undefined, {}, []]) {
      expect(() => parseAssistData("summary", { kind: "summary", summary: bad })).toThrow();
    }
  });

  it("响应 kind 与请求 kind 不符 ⇒ 抛，两个方向都验（摘要腿不认别人的形状，别人也不认它的）", () => {
    expect(() => parseAssistData("summary", { kind: "polish", content: "x" })).toThrow();
    expect(() => parseAssistData("polish", { kind: "summary", summary: "x" })).toThrow();
  });
});

// ---- 请求收口：走 apiFetch（同源 /api/bff 前缀 + 写门头），超限零网络 ----

describe("requestAssist：经 BFF 打后端，越界输入零网络", () => {
  interface Call {
    url: string;
    init: RequestInit;
  }
  let calls: Call[] = [];

  function stub(res: () => Response) {
    calls = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string | URL | Request, init: RequestInit = {}) => {
        calls.push({ url: String(input), init });
        return res();
      }),
    );
  }

  const json = (body: unknown, status = 200) =>
    new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

  beforeEach(() => {
    calls = [];
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("路径与写门头：POST /api/bff/ai/assist + x-bff-client: 1（BFF 写门）", async () => {
    stub(() => json({ code: "OK", message: "success", data: { kind: "title", titles: ["Good"] } }));
    expect(await requestAssist("title", "", "body")).toEqual({ kind: "title", titles: ["Good"] });
    expect(ASSIST_PATH).toBe("/ai/assist");
    expect(calls[0].url).toBe(`/api/bff${ASSIST_PATH}`);
    expect(calls[0].init.method).toBe("POST");
    expect(new Headers(calls[0].init.headers).get("x-bff-client")).toBe("1");
  });

  it("体恰为白名单三键，且不因表单 state 里有什么就多塞（status 等永不外发）", async () => {
    stub(() => json({ code: "OK", message: "success", data: { kind: "polish", content: "ok" } }));
    await requestAssist("polish", "Title", "body");
    expect(JSON.parse(String(calls[0].init.body))).toEqual({ kind: "polish", title: "Title", content: "body" });
  });

  it("摘要腿：体恰 {kind:summary,title,content}，data 解析成 {kind,summary}（同一路径、同一写门头）", async () => {
    stub(() => json({ code: "OK", message: "success", data: { kind: "summary", summary: "S" } }));
    expect(await requestAssist("summary", "T", "body")).toEqual({ kind: "summary", summary: "S" });
    expect(calls[0].url).toBe(`/api/bff${ASSIST_PATH}`);
    expect(JSON.parse(String(calls[0].init.body))).toEqual({ kind: "summary", title: "T", content: "body" });
  });

  it("摘要腿的 502 原样上抛（全超限不演成空摘要，与前三 kind 共用一条错误面）", async () => {
    stub(() => json({ code: "LLM_UNAVAILABLE", message: "All summaries exceeded the limit." }, 502));
    await expect(requestAssist("summary", "", "body")).rejects.toMatchObject({
      status: 502,
      code: "LLM_UNAVAILABLE",
    });
  });

  it("正文超 8000 码点 ⇒ 本地拦下（413 CONTENT_TOO_LONG），fetch 一次都不打", async () => {
    const spy = vi.fn(async () => json({}, 500));
    calls = [];
    vi.stubGlobal("fetch", spy);
    await expect(requestAssist("title", "", "x".repeat(8001))).rejects.toMatchObject({
      status: 413,
      code: CONTENT_TOO_LONG,
    });
    expect(spy).not.toHaveBeenCalled();
  });

  it("后端错误码原样上抛（ApiError 的 status/code 留给调用方判定，不吞不翻译）", async () => {
    stub(() => json({ code: "RATE_LIMITED", message: "Too many requests." }, 429));
    await expect(requestAssist("tags", "", "body")).rejects.toMatchObject({ status: 429, code: "RATE_LIMITED" });
  });

  it("封套形状不符（非 OK / 缺 data）⇒ 抛，不把协议违规渲染成空建议", async () => {
    stub(() => json({ code: "INTERNAL", message: "boom" }, 200));
    await expect(requestAssist("tags", "", "body")).rejects.toThrow();
    stub(() => json({ code: "OK", message: "success" }, 200));
    await expect(requestAssist("tags", "", "body")).rejects.toThrow();
  });
});

// ---- 错误文案：只认 code（ArticleForm 的 errCopyKey 口径，永不解析 message）----

describe("assistErrorKey：code → copy key，四种错误文案 + 通用回落", () => {
  const err = (status: number, code: string) =>
    new ApiError(status, { code, message: "raw upstream text never rendered" });

  it("四种错误各有其句：本地超限 / 限流 / 模型不可用 / 审核", () => {
    expect(assistErrorKey(err(413, CONTENT_TOO_LONG))).toBe("aiAssist.err.tooLong");
    expect(assistErrorKey(err(429, "RATE_LIMITED"))).toBe("aiAssist.err.rateLimited");
    expect(assistErrorKey(err(502, "LLM_UNAVAILABLE"))).toBe("aiAssist.err.modelUnavailable");
    expect(assistErrorKey(err(504, "LLM_TIMEOUT"))).toBe("aiAssist.err.modelUnavailable");
    expect(assistErrorKey(err(400, "MODERATION_REJECTED"))).toBe("aiAssist.err.moderation");
    expect(assistErrorKey(err(503, "MODERATION_UNAVAILABLE"))).toBe("aiAssist.err.moderation");
  });

  it("未登记 code 与网络层异常回落通用文案（auth.err.generic 判例）", () => {
    expect(assistErrorKey(err(500, "INTERNAL"))).toBe("auth.err.generic");
    expect(assistErrorKey(new Error("network down"))).toBe("auth.err.generic");
    expect(assistErrorKey(undefined)).toBe("auth.err.generic");
  });

  it("message 不参与判定：同 code 换文案，key 不变", () => {
    const a = new ApiError(502, { code: "LLM_UNAVAILABLE", message: "Model timeout" });
    const b = new ApiError(502, { code: "LLM_UNAVAILABLE", message: "Connection reset" });
    expect(assistErrorKey(a)).toBe(assistErrorKey(b));
  });
});
