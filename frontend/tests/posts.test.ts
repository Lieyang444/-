// articles 契约封装测试（后端 add-backend-crud：/api/v1/articles 走 BaseResponse 封套，
// 与 auth/home 裸对象族不同——封套拆解必须收口在 parseResponse 一处，页面/表单零散装 unwrap）。
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "../src/lib/api";
import { createArticle, parseResponse, safeCoverUrl, splitTags } from "../src/lib/posts";

interface Call {
  url: string;
  init: RequestInit;
}

let calls: Call[] = [];

const DTO = {
  id: "0198e1c0-0000-7000-8000-000000000001",
  authorId: "u1",
  title: "Hello",
  content: "# hi",
  coverImage: null,
  tags: ["a"],
  status: "draft",
  createdAt: "2026-01-01T00:00:00.000Z",
  updatedAt: "2026-01-01T00:00:00.000Z",
};

describe("parseResponse（BaseResponse 封套拆解，A1：只认 code/data，永不解析 message）", () => {
  it("code=OK 取 data", () => {
    expect(parseResponse<{ a: number }>({ code: "OK", message: "success", data: { a: 1 } })).toEqual({ a: 1 });
  });

  it("非 OK 封套抛错（协议违规 2xx 不吞）", () => {
    expect(() => parseResponse({ code: "VALIDATION_FAILED", message: "x", data: null })).toThrow();
  });

  it("形状不符（null/非对象/无 code）抛错", () => {
    expect(() => parseResponse(null)).toThrow();
    expect(() => parseResponse("text")).toThrow();
    expect(() => parseResponse({ data: {} })).toThrow();
  });

  it("code=OK 但 data 缺失抛错", () => {
    expect(() => parseResponse({ code: "OK", message: "success" })).toThrow();
  });
});

describe("createArticle（浏览器唯一出口 = apiFetch → /api/bff/articles）", () => {
  beforeEach(() => {
    calls = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string | URL, init: RequestInit = {}) => {
        calls.push({ url: String(url), init });
        return new Response(JSON.stringify({ code: "OK", message: "success", data: DTO }), {
          status: 201,
          headers: { "content-type": "application/json" },
        });
      }),
    );
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("POST /api/bff/articles：写门头 + JSON body 逐字段 + 返回封套内 data", async () => {
    const out = await createArticle({ title: "Hello", content: "# hi", tags: ["a"], status: "published" });
    expect(calls[0].url).toBe("/api/bff/articles");
    const h = new Headers(calls[0].init.headers);
    expect(calls[0].init.method).toBe("POST");
    expect(h.get("x-bff-client")).toBe("1");
    expect(h.get("content-type")).toBe("application/json");
    expect(JSON.parse(String(calls[0].init.body))).toEqual({
      title: "Hello",
      content: "# hi",
      tags: ["a"],
      status: "published",
    });
    expect(out).toEqual(DTO);
  });

  it("上游 401：ApiError 原样上抛（status/code 透传，调用方按 code 映射文案）", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () =>
        new Response(JSON.stringify({ code: "AUTH_REQUIRED", message: "Sign in required." }), {
          status: 401,
          headers: { "content-type": "application/json" },
        }),
      ),
    );
    await expect(createArticle({ title: "x", content: "y" })).rejects.toMatchObject({
      status: 401,
      code: "AUTH_REQUIRED",
    });
  });
});

describe("表单辅助纯函数", () => {
  it("splitTags：逗号分隔、trim、去空", () => {
    expect(splitTags(" china , travel ,, hiking ")).toEqual(["china", "travel", "hiking"]);
    expect(splitTags("")).toEqual([]);
    expect(splitTags("   ")).toEqual([]);
  });

  it("safeCoverUrl：仅放行 https，其余一律 null（与 markdown.ts 链接红线同口径）", () => {
    expect(safeCoverUrl("https://cdn.test/a.png")).toBe("https://cdn.test/a.png");
    expect(safeCoverUrl("http://cdn.test/a.png")).toBeNull();
    expect(safeCoverUrl("javascript:alert(1)")).toBeNull();
    expect(safeCoverUrl("")).toBeNull();
    expect(safeCoverUrl(null)).toBeNull();
  });

  it("ApiError 引用可用（posts 页错误处理复用 lib/api 类型）", () => {
    const e = new ApiError(404, { code: "ARTICLE_NOT_FOUND", message: "Not found." });
    expect(e).toBeInstanceOf(Error);
    expect(e.code).toBe("ARTICLE_NOT_FOUND");
  });
});
