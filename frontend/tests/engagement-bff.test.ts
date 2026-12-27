// 参与面六条 BFF 路由的登记测试（add-post-engagement-ui tasks 2.1）。
// route 文件按仓库纪律只做 1:1 路径登记，所以这里钉的全是**登记参数**：
//   write 漏了 → 浏览器写请求 403 BFF_CLIENT_REQUIRED 全灭；
//   auth 漏了 → 游客打到后端才 401（多一次 RTT，且 engage/vote 面语义应由 BFF 先挡）；
//   auth 多挂了 → 后端 PERMIT_ALL 的评论可读面永远收不到游客请求（waitlist 同机理的反面）；
//   [id] 段不转义 → 上游 URL 被查询符/点段注入。
// forward 的通用语义（单飞刷新、Cookie 剥离、封套透传）由 tests/bff.test.ts 全局钉死，此处不重复。
import { afterEach, describe, expect, it, vi } from "vitest";
import { GET as GET_replies } from "../src/app/api/bff/comments/[id]/replies/route";
import { DELETE as DELETE_commentRoot } from "../src/app/api/bff/comments/[id]/route";
import { GET as GET_engagement } from "../src/app/api/bff/posts/[id]/engagement/route";
import { DELETE as DELETE_favorite, POST as POST_favorite } from "../src/app/api/bff/posts/[id]/favorite/route";
import { POST as POST_comments, GET as GET_comments } from "../src/app/api/bff/posts/[id]/comments/route";
import { DELETE as DELETE_vote, PUT as PUT_vote } from "../src/app/api/bff/posts/[id]/vote/route";
import { GET as GET_spotEngagement } from "../src/app/api/bff/attractions/[slug]/engagement/route";
import { DELETE as DELETE_spotFavorite, POST as POST_spotFavorite } from "../src/app/api/bff/attractions/[slug]/favorite/route";
import { GET as GET_spotComments, POST as POST_spotComments } from "../src/app/api/bff/attractions/[slug]/comments/route";
import { GET as GET_spotReplies } from "../src/app/api/bff/attractions/[slug]/comments/[commentId]/replies/route";
import { DELETE as DELETE_spotComment } from "../src/app/api/bff/attraction-comments/[commentId]/route";

const BASE = "http://backend.test";
process.env.BACKEND_API_BASE = BASE;

type Ctx = { params: Promise<{ id: string }> };
const ctx = (id: string): Ctx => ({ params: Promise.resolve({ id }) });

function makeReq(
  path: string,
  init: { method?: string; body?: string; headers?: Record<string, string>; cookie?: string } = {},
): Request {
  const headers = new Headers(init.headers);
  if (init.cookie) headers.set("cookie", init.cookie);
  return new Request(`http://3002.test/api/bff${path}`, {
    method: init.method ?? "GET",
    body: init.body,
    headers,
  });
}

const CLIENT = { headers: { "x-bff-client": "1" } };
const AUTH = { cookie: "at=AT1" };

function jsonRes(body: unknown, status = 200, extra: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", ...extra },
  });
}

const NO_CONTENT = () => new Response(null, { status: 204 });

function stubFetch(impl: (url: string, init?: RequestInit) => Promise<Response>) {
  const spy = vi.fn(async (input: string | URL | Request, init?: RequestInit) =>
    impl(String(input), init),
  );
  vi.stubGlobal("fetch", spy);
  return spy;
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("写门：六个写面都挂了 write:true", () => {
  const writes: Array<[string, () => Promise<Response>]> = [
    ["PUT /posts/p1/vote", () => PUT_vote(makeReq("/posts/p1/vote", { method: "PUT", body: '{"value":"up"}' }), ctx("p1"))],
    ["DELETE /posts/p1/vote", () => DELETE_vote(makeReq("/posts/p1/vote", { method: "DELETE" }), ctx("p1"))],
    ["POST /posts/p1/favorite", () => POST_favorite(makeReq("/posts/p1/favorite", { method: "POST" }), ctx("p1"))],
    ["DELETE /posts/p1/favorite", () => DELETE_favorite(makeReq("/posts/p1/favorite", { method: "DELETE" }), ctx("p1"))],
    ["POST /posts/p1/comments", () => POST_comments(makeReq("/posts/p1/comments", { method: "POST", body: '{"content":"hi"}' }), ctx("p1"))],
    ["DELETE /comments/c1", () => DELETE_commentRoot(makeReq("/comments/c1", { method: "DELETE" }), ctx("c1"))],
  ];

  it.each(writes)("%s 缺 x-bff-client：403 且不触达上游", async (_label, call) => {
    const spy = stubFetch(async () => jsonRes({}, 500));
    const res = await call();
    expect(res.status).toBe(403);
    expect(((await res.json()) as { code: string }).code).toBe("BFF_CLIENT_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });
});

describe("游客在 BFF 就被挡：四个需登录的写/读面", () => {
  it("GET engagement 无 Cookie：401 AUTH_REQUIRED，不打后端", async () => {
    const spy = stubFetch(async () => jsonRes({}, 200));
    const res = await GET_engagement(makeReq("/posts/p1/engagement"), ctx("p1"));
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("AUTH_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it.each<[string, () => Promise<Response>]>([
    ["PUT vote", () => PUT_vote(makeReq("/posts/p1/vote", { method: "PUT", body: '{"value":"up"}', ...CLIENT }), ctx("p1"))],
    ["DELETE vote", () => DELETE_vote(makeReq("/posts/p1/vote", { method: "DELETE", ...CLIENT }), ctx("p1"))],
    ["POST favorite", () => POST_favorite(makeReq("/posts/p1/favorite", { method: "POST", ...CLIENT }), ctx("p1"))],
    ["DELETE favorite", () => DELETE_favorite(makeReq("/posts/p1/favorite", { method: "DELETE", ...CLIENT }), ctx("p1"))],
    ["POST comments", () => POST_comments(makeReq("/posts/p1/comments", { method: "POST", body: '{"content":"hi"}', ...CLIENT }), ctx("p1"))],
    ["DELETE comments", () => DELETE_commentRoot(makeReq("/comments/c1", { method: "DELETE", ...CLIENT }), ctx("c1"))],
  ])("%s 无 Cookie：401 不打后端", async (_label, call) => {
    const spy = stubFetch(async () => jsonRes({}, 200));
    const res = await call();
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("AUTH_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });
});

describe("评论可读面游客可达（后端 PERMIT_ALL，auth:false 是登记的全部意义）", () => {
  const FEED = { list: [], total: 0, page: 1, size: 20 };

  it("GET /posts/p1/comments?page=2&size=20：游客可达且查询串原样透传", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/posts/p1/comments?page=2&size=20`);
      const up = new Headers(init?.headers);
      expect(up.get("authorization")).toBeNull(); // 游客：BFF 不编造 Bearer
      expect(up.get("x-bff-client")).toBe("1"); // 恒由 BFF 自打（bff.ts:150），与浏览器写门头无关
      expect(up.get("cookie")).toBeNull();
      // 后端分页封套会回显 page/size，这里按上游 URL 实际收到的查询串回显（BFF 不解释它们）。
      const q = new URL(url).searchParams;
      return jsonRes({
        code: "OK",
        message: "success",
        data: { list: [], total: 0, page: Number(q.get("page")), size: Number(q.get("size")) },
      });
    });
    const res = await GET_comments(makeReq("/posts/p1/comments?page=2&size=20"), ctx("p1"));
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(200);
    expect(((await res.json()) as { data: { page: number } }).data.page).toBe(2);
  });

  it("GET /comments/c1/replies?page=1&size=20：游客可达（回复列表公开读）", async () => {
    const spy = stubFetch(async (url) => {
      expect(url).toBe(`${BASE}/api/v1/comments/c1/replies?page=1&size=20`);
      return jsonRes({ code: "OK", message: "success", data: FEED });
    });
    const res = await GET_replies(makeReq("/comments/c1/replies?page=1&size=20"), ctx("c1"));
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(200);
  });
});

describe("路径与方法的登记形状", () => {
  it("GET engagement：Cookie 换 Bearer，上游 URL 逐字符对齐 /api/v1/posts/p1/engagement", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/posts/p1/engagement`);
      const up = new Headers(init?.headers);
      expect(up.get("authorization")).toBe("Bearer AT1");
      expect(up.get("cookie")).toBeNull();
      return jsonRes({ code: "OK", message: "success", data: { myVote: "up", favorited: true } });
    });
    const res = await GET_engagement(makeReq("/posts/p1/engagement", AUTH), ctx("p1"));
    expect(spy).toHaveBeenCalledTimes(1);
    const body = (await res.json()) as { data: { myVote: string; favorited: boolean } };
    expect(body.data).toEqual({ myVote: "up", favorited: true });
  });

  it("PUT vote 以 PUT 转发并投出 200 {value}", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/posts/p1/vote`);
      expect(init?.method).toBe("PUT");
      expect(new TextDecoder().decode(init?.body as ArrayBuffer)).toBe('{"value":"down"}');
      return jsonRes({ code: "OK", message: "success", data: { value: "down" } });
    });
    const res = await PUT_vote(
      makeReq("/posts/p1/vote", { method: "PUT", body: '{"value":"down"}', ...CLIENT, ...AUTH }),
      ctx("p1"),
    );
    expect(res.status).toBe(200);
    expect(((await res.json()) as { data: { value: string } }).data.value).toBe("down");
  });

  it("[id] 段逐段 encodeURIComponent：查询符/点段不注入上游 URL（admin/[...path] 同纪律）", async () => {
    const spy = stubFetch(async (url) => {
      expect(url).toBe(`${BASE}/api/v1/posts/..%2Fx%3Fy%3D1/vote`);
      return jsonRes({ code: "OK", message: "success", data: { value: null } });
    });
    await PUT_vote(
      makeReq("/posts/x/vote", { method: "PUT", body: '{"value":"up"}', ...CLIENT, ...AUTH }),
      ctx("../x?y=1"),
    );
    expect(spy).toHaveBeenCalledTimes(1);
  });

  it("DELETE vote 204 空体原样透传（前端据此走 rejectVote 之外的收敛路径）", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/posts/p1/vote`);
      expect(init?.method).toBe("DELETE");
      return NO_CONTENT();
    });
    const res = await DELETE_vote(makeReq("/posts/p1/vote", { method: "DELETE", ...CLIENT, ...AUTH }), ctx("p1"));
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(204);
    expect(await res.text()).toBe("");
  });

  it("POST favorite 201 封套原样透传（alreadyFavorited 由前端解析，message 丢弃）", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/posts/p1/favorite`);
      expect(init?.method).toBe("POST");
      return jsonRes({ code: "OK", message: "success", data: { alreadyFavorited: false } }, 201);
    });
    const res = await POST_favorite(makeReq("/posts/p1/favorite", { method: "POST", ...CLIENT, ...AUTH }), ctx("p1"));
    expect(res.status).toBe(201);
    expect(((await res.json()) as { data: { alreadyFavorited: boolean } }).data.alreadyFavorited).toBe(false);
  });

  it("POST comments 201 回单条评论（服务端 id/createdAt 是权威，前端不做乐观插入）", async () => {
    const COMMENT = {
      id: "0198e1c0-0000-7000-8000-000000000009",
      postId: "p1",
      parentCommentId: null,
      content: "hi",
      authorId: "u1",
      createdAt: "2026-12-25T00:00:00.000Z",
      updatedAt: "2026-12-25T00:00:00.000Z",
    };
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/posts/p1/comments`);
      expect(init?.method).toBe("POST");
      return jsonRes({ code: "OK", message: "success", data: COMMENT }, 201);
    });
    const res = await POST_comments(
      makeReq("/posts/p1/comments", { method: "POST", body: '{"content":"hi"}', ...CLIENT, ...AUTH }),
      ctx("p1"),
    );
    expect(res.status).toBe(201);
    expect(((await res.json()) as { data: { id: string } }).data.id).toBe(COMMENT.id);
  });

  it("DELETE comments 204 透传", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/comments/c1`);
      expect(init?.method).toBe("DELETE");
      return NO_CONTENT();
    });
    const res = await DELETE_commentRoot(makeReq("/comments/c1", { method: "DELETE", ...CLIENT, ...AUTH }), ctx("c1"));
    expect(res.status).toBe(204);
  });
});

describe("限流语义穿透（后端 comment 10/min、engagement 60/min）", () => {
  it("POST comments 撞上 429 RATE_LIMITED：状态与 Retry-After 一起穿透 BFF", async () => {
    stubFetch(async () =>
      jsonRes({ code: "RATE_LIMITED", message: "too many", data: null }, 429, { "retry-after": "37" }),
    );
    const res = await POST_comments(
      makeReq("/posts/p1/comments", { method: "POST", body: '{"content":"hi"}', ...CLIENT, ...AUTH }),
      ctx("p1"),
    );
    expect(res.status).toBe(429);
    expect(res.headers.get("retry-after")).toBe("37");
    expect(((await res.json()) as { code: string }).code).toBe("RATE_LIMITED");
  });
});

// connect-spots-to-backend tasks 4.4：五组景点参与面 BFF 1:1 登记。
describe("景点参与面 BFF 路由（auth / write / 路径逐段编码）", () => {
  const sCtx = (slug: string) => ({ params: Promise.resolve({ slug }) });
  const cCtx = (slug: string, commentId: string) => ({ params: Promise.resolve({ slug, commentId }) });
  const scCtx = (commentId: string) => ({ params: Promise.resolve({ commentId }) });

  it("三条公开读 auth:false，游客可达且查询串原样透传", async () => {
    const spy = stubFetch(async (url) => {
      expect(url).toContain(`${BASE}/api/v1/attractions/the-forbidden-city/`);
      return jsonRes({ favorited: false, commentCount: 0, favoriteCount: 0 });
    });
    const a = await GET_spotEngagement(makeReq("/attractions/the-forbidden-city/engagement"), sCtx("the-forbidden-city"));
    const b = await GET_spotComments(makeReq("/attractions/the-forbidden-city/comments?page=2&size=20"), sCtx("the-forbidden-city"));
    const c = await GET_spotReplies(makeReq("/attractions/the-forbidden-city/comments/c1/replies?page=1&size=20"), cCtx("the-forbidden-city", "c1"));
    expect([a.status, b.status, c.status]).toEqual([200, 200, 200]);
    expect(spy.mock.calls[1]?.[0]).toContain("?page=2&size=20");
    expect(spy.mock.calls[2]?.[0]).toContain("/comments/c1/replies?page=1&size=20");
  });

  it("四个写面缺写门头即 403，且带门头缺 Cookie 即 401，均不触达上游", async () => {
    const spy = stubFetch(async () => jsonRes({}, 200));
    const writes: Array<[string, () => Promise<Response>]> = [
      ["POST favorite", () => POST_spotFavorite(makeReq("/attractions/s/favorite", { method: "POST" }), sCtx("s"))],
      ["DELETE favorite", () => DELETE_spotFavorite(makeReq("/attractions/s/favorite", { method: "DELETE" }), sCtx("s"))],
      ["POST comments", () => POST_spotComments(makeReq("/attractions/s/comments", { method: "POST", body: '{"content":"hi"}' }), sCtx("s"))],
      ["DELETE attraction-comments", () => DELETE_spotComment(makeReq("/attraction-comments/c1", { method: "DELETE" }), scCtx("c1"))],
    ];
    for (const [, call] of writes) {
      const r = await call();
      expect(r.status).toBe(403);
      expect(((await r.json()) as { code: string }).code).toBe("BFF_CLIENT_REQUIRED");
    }
    const authed: Array<[string, () => Promise<Response>]> = [
      ["POST favorite", () => POST_spotFavorite(makeReq("/attractions/s/favorite", { method: "POST", ...CLIENT }), sCtx("s"))],
      ["DELETE favorite", () => DELETE_spotFavorite(makeReq("/attractions/s/favorite", { method: "DELETE", ...CLIENT }), sCtx("s"))],
      ["POST comments", () => POST_spotComments(makeReq("/attractions/s/comments", { method: "POST", body: '{"content":"hi"}', ...CLIENT }), sCtx("s"))],
      ["DELETE attraction-comments", () => DELETE_spotComment(makeReq("/attraction-comments/c1", { method: "DELETE", ...CLIENT }), scCtx("c1"))],
    ];
    for (const [, call] of authed) {
      const r = await call();
      expect(r.status).toBe(401);
      expect(((await r.json()) as { code: string }).code).toBe("AUTH_REQUIRED");
    }
    expect(spy).not.toHaveBeenCalled();
  });

  it("Cookie 换 Bearer 并逐段编码 slug；201/204 原样透传", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/attractions/a%2Fb/favorite`);
      expect(new Headers(init?.headers).get("authorization")).toBe("Bearer AT1");
      return jsonRes({ alreadyFavorited: false }, 201);
    });
    const r = await POST_spotFavorite(makeReq("/attractions/a%2Fb/favorite", { method: "POST", ...CLIENT, ...AUTH }), sCtx("a/b"));
    expect(r.status).toBe(201);
    expect(spy).toHaveBeenCalledTimes(1);
  });
});
