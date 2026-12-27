// 景点参与面真实 BFF adapter（connect-spots-to-backend tasks 4.3）。
// 钉住 BFF 路径、写门头与扁平响应形状；组件状态机由 tests/engagement.test.ts 守。
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "../src/lib/api";
import {
  fetchSpotEngagement,
  spotCommentAdapter,
  spotFavoriteAdapter,
} from "../src/lib/spotApi";

function stubFetch(body: unknown, status = 200) {
  const spy = vi.fn(async (_url: string | URL | Request, _init?: RequestInit) =>
    new Response(status === 204 ? null : JSON.stringify(body), {
      status,
      headers: { "content-type": "application/json; charset=utf-8" },
    }),
  );
  vi.stubGlobal("fetch", spy);
  return spy;
}

afterEach(() => vi.unstubAllGlobals());

describe("fetchSpotEngagement / favorite（S7.1 / S9.1）", () => {
  it("engagement 走匿名 GET 并原样解扁平三键", async () => {
    const spy = stubFetch({ favorited: true, commentCount: 2, favoriteCount: 1 });
    const got = await fetchSpotEngagement("the-forbidden-city");
    expect(got).toEqual({ favorited: true, commentCount: 2, favoriteCount: 1 });
    expect(String(spy.mock.calls[0]?.[0])).toBe("/api/bff/attractions/the-forbidden-city/engagement");
    expect((spy.mock.calls[0]?.[1]?.headers as Headers).get("x-bff-client")).toBeNull();
  });

  it("收藏两面走 POST/DELETE 并带写门头；201/200 同映射为最终态", async () => {
    const adapter = spotFavoriteAdapter("the-forbidden-city");
    const post = stubFetch({ alreadyFavorited: false }, 201);
    expect(await adapter.setFavorite(true)).toBe(true);
    expect(String(post.mock.calls[0]?.[0])).toBe("/api/bff/attractions/the-forbidden-city/favorite");
    expect(post.mock.calls[0]?.[1]?.method).toBe("POST");
    expect((post.mock.calls[0]?.[1]?.headers as Headers).get("x-bff-client")).toBe("1");

    const del = stubFetch(null, 204);
    expect(await adapter.setFavorite(false)).toBe(false);
    expect(del.mock.calls[0]?.[1]?.method).toBe("DELETE");
  });
});

describe("spotCommentAdapter（S7.1 / S9.1）", () => {
  it("顶层分页、回复分页、发评论与删除均打对应 BFF 路径", async () => {
    const adapter = spotCommentAdapter("the-forbidden-city");
    const page = { list: [{ id: "c1", postId: "a1", parentCommentId: null, content: "hi", authorId: "u1", createdAt: "t", updatedAt: "t" }], total: 1, page: 1, size: 20 };
    const spy = stubFetch(page);
    expect(await adapter.fetchComments(2)).toEqual(page);
    expect(String(spy.mock.calls[0]?.[0])).toBe("/api/bff/attractions/the-forbidden-city/comments?page=2&size=20");
    expect(await adapter.fetchReplies("c1", 1)).toEqual(page);
    expect(String(spy.mock.calls[1]?.[0])).toBe("/api/bff/attractions/the-forbidden-city/comments/c1/replies?page=1&size=20");

    const created = { ...page.list[0], id: "c2", parentCommentId: "c1" };
    stubFetch(created, 201);
    expect(await adapter.postComment("Agree!", "c1")).toEqual(created);
    const last = stubFetch(null, 204);
    await adapter.deleteComment("c2");
    expect(String(last.mock.calls[0]?.[0])).toBe("/api/bff/attraction-comments/c2");
    expect(last.mock.calls[0]?.[1]?.method).toBe("DELETE");
  });

  it("上游错误码原样抛出 ApiError（供 engagementErrorKey 分流）", async () => {
    stubFetch({ code: "RATE_LIMITED", message: "Slow down." }, 429);
    await expect(spotFavoriteAdapter("s").setFavorite(true)).rejects.toMatchObject({
      status: 429,
      code: "RATE_LIMITED",
    } satisfies Partial<ApiError>);
  });

  it("slug 逐段编码，防止路径注入", async () => {
    const spy = stubFetch({ favorited: false, commentCount: 0, favoriteCount: 0 });
    await fetchSpotEngagement("a/b?c");
    expect(String(spy.mock.calls[0]?.[0])).toBe("/api/bff/attractions/a%2Fb%3Fc/engagement");
  });
});
