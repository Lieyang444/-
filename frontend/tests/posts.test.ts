// posts 模块的契约封装测试：articles 走 add-backend-crud 的 /api/v1/articles（PostDTO 九键），
// R12 帖子列表走 /api/v1/posts（七键项 + 五键容器 + 游标）。两者同为 BaseResponse 封套，
// 与 auth/home 裸对象族不同——封套拆解必须收口在 parseResponse 一处，页面/表单零散装 unwrap。
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "../src/lib/api";
import {
  createArticle,
  fetchPostsFeed,
  parseResponse,
  postsFeedQuery,
  safeCoverUrl,
  splitTags,
} from "../src/lib/posts";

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

// ---- community R12：帖子列表读面（游标/offset 双分页 + 三个实时计数）----
// 裁决权在后端（S12.7 cursor 优先、S12.8 size 钳制），前端这里只做两件事：
// 拼出的查询串不出现空参数、游标逐字符不改写；封套拆解仍收口在 parseResponse 一处。
const FEED_CURSOR =
  "cG9zdHMBCjE3OTc3NjE0NzIzNDUwB3Bvc3QtMQExODkzNDU2MDAwMDAw.9f-_QWxpYWJldC0xMjM0NTY";

const FEED_PAGE = {
  list: [
    {
      postId: "0198e1c0-0000-7000-8000-000000000001",
      title: "Three days in Chengdu",
      excerpt: "Tear-free hotpot, allegedly.",
      publishedAt: "2026-12-25T00:00:00.000Z",
      commentCount: 2,
      upCount: 7,
      favoriteCount: 3,
    },
  ],
  total: 1,
  page: 1,
  size: 20,
  nextCursor: null,
};

describe("postsFeedQuery（分页查询串纯函数）", () => {
  it("空入参不产生查询串（首屏交给后端默认 page=1&size=20）", () => {
    expect(postsFeedQuery()).toBe("");
    expect(postsFeedQuery({})).toBe("");
  });

  it("offset 模式：只出现给到的参数，无空值、无 undefined", () => {
    expect(postsFeedQuery({ page: 2, size: 50 })).toBe("?page=2&size=50");
    expect(postsFeedQuery({ size: 100 })).toBe("?size=100");
    expect(postsFeedQuery({ page: null, size: undefined })).toBe("");
  });

  it("游标模式：cursor 存在即不再发 page（与后端 S12.7 同向），base64url 与 . 不被编码", () => {
    expect(postsFeedQuery({ cursor: FEED_CURSOR, size: 5 })).toBe(`?size=5&cursor=${FEED_CURSOR}`);
    expect(postsFeedQuery({ page: 3, cursor: FEED_CURSOR, size: 5 })).toBe(`?size=5&cursor=${FEED_CURSOR}`);
  });

  it("sort（R13）：缺省不发 sort= 空参数；显式必发；拼位确定 page→size→cursor→sort", () => {
    expect(postsFeedQuery({ page: 2, size: 20 })).toBe("?page=2&size=20");
    expect(postsFeedQuery({ sort: "upCount" })).toBe("?sort=upCount");
    expect(postsFeedQuery({ page: 1, size: 5, sort: "commentCount" })).toBe("?page=1&size=5&sort=commentCount");
    expect(postsFeedQuery({ cursor: FEED_CURSOR, size: 5, sort: "publishedAt" })).toBe(
      `?size=5&cursor=${FEED_CURSOR}&sort=publishedAt`,
    );
  });
});

describe("fetchPostsFeed（列表读面唯一出口：GET /api/bff/posts + 封套拆解）", () => {
  let feedCalls: string[] = [];

  const stubFeed = (body: unknown, status = 200) => {
    feedCalls = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string | URL, init: RequestInit = {}) => {
        feedCalls.push(String(url));
        void init;
        return new Response(JSON.stringify(body), {
          status,
          headers: { "content-type": "application/json" },
        });
      }),
    );
  };

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("offset 模式：GET /api/bff/posts?page=2&size=20，读请求不带写门头", async () => {
    stubFeed({ code: "OK", message: "success", data: FEED_PAGE });
    const out = await fetchPostsFeed(2, 20);
    expect(feedCalls).toEqual(["/api/bff/posts?page=2&size=20"]);
    expect(out).toEqual(FEED_PAGE);
    expect(out.list[0].commentCount).toBe(2); // 三计数是数字，不是字符串/null
  });

  it("游标模式：page 传 null 且带 cursor → 查询串里没有 page", async () => {
    stubFeed({ code: "OK", message: "success", data: { ...FEED_PAGE, page: null, size: 5 } });
    const out = await fetchPostsFeed(null, 5, FEED_CURSOR);
    expect(feedCalls).toEqual([`/api/bff/posts?size=5&cursor=${FEED_CURSOR}`]);
    expect(out.page).toBeNull(); // 响应自己声明"本次不是 offset 模式"
  });

  it("sort 透传：fetchPostsFeed(1, 5, null, \"upCount\") 的查询串带上 sort=upCount（R13）", async () => {
    stubFeed({ code: "OK", message: "success", data: FEED_PAGE });
    await fetchPostsFeed(1, 5, null, "upCount");
    expect(feedCalls).toEqual(["/api/bff/posts?page=1&size=5&sort=upCount"]);
  });

  it("坏游标：400 INVALID_CURSOR 以 ApiError 上抛，不静默回第一页", async () => {
    stubFeed({ code: "INVALID_CURSOR", message: "Cursor is invalid or expired.", data: null }, 400);
    await expect(fetchPostsFeed(null, 5, FEED_CURSOR)).rejects.toMatchObject({
      status: 400,
      code: "INVALID_CURSOR",
    });
  });
});
