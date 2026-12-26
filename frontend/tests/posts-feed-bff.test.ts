// 帖子列表读面（community R12）的 BFF 登记测试（add-post-list-stats-pagination tasks 4.1）。
// 本 change 没有前端消费方（列表页仍是 home 热帖流），所以这条路由登记的全部内容就是三件事：
//   auth:false —— 后端把 GET /api/v1/posts 放进 PERMIT_ALL_GET，BFF 再挂 auth 就成了第二道锁：
//        游客在 BFF 就吃 401，后端那条放行永远等不到请求（posts/[id]/comments GET 同机理）；
//   零尾段 —— 上游是 /api/v1/posts 本身，一个尾段都不带，登记时多写一个斜杠或多拼一段即 404；
//   查询串 —— page/size/cursor 一律原样透传。游标是不透明串（base64url(payload).base64url(HMAC)），
//        BFF 只要"重新解释"一次（URL 规范化、percent-encode、按字母重排）就可能把 . - _ 改掉，
//        客户端拿着自己刚拿到的游标却收到 400 INVALID_CURSOR——这种 bug 只能在这里钉死。
// forward 的通用语义（单飞刷新、Cookie 剥离、封套透传）由 tests/bff.test.ts 全局钉死，此处不重复。
import { afterEach, describe, expect, it, vi } from "vitest";
import { GET } from "../src/app/api/bff/posts/route";

const BASE = "http://backend.test";
process.env.BACKEND_API_BASE = BASE;

/** 真实形状：common/CursorService 的产出——base64url 五段 payload + "." + base64url HMAC。 */
const CURSOR =
  "cG9zdHMBCjE3OTc3NjE0NzIzNDUwB3Bvc3QtMQExODkzNDU2MDAwMDAw.9f-_QWxpYWJldC0xMjM0NTY";

function makeReq(path: string, init: { cookie?: string } = {}): Request {
  const headers = new Headers();
  if (init.cookie) headers.set("cookie", init.cookie);
  return new Request(`http://3002.test/api/bff${path}`, { method: "GET", headers });
}

function jsonRes(body: unknown, status = 200, extra: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", ...extra },
  });
}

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

const PAGE = {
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

const OK_PAGE = { code: "OK", message: "success", data: PAGE };

describe("游客可达：auth:false 是这条登记的全部意义", () => {
  it("GET /api/bff/posts 无 Cookie：打到上游，且不编造 Authorization", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/posts`); // 零尾段：上游就是这个路径本身
      const up = new Headers(init?.headers);
      expect(up.get("authorization")).toBeNull();
      expect(up.get("cookie")).toBeNull();
      expect(up.get("x-bff-client")).toBe("1"); // 恒由 BFF 自打（bff.ts:150），与浏览器写门头无关
      return jsonRes(OK_PAGE);
    });
    const res = await GET(makeReq("/posts"));
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual(OK_PAGE);
  });

  it("带 at Cookie：换成 Bearer 转发，Cookie 不出 BFF（登录态只影响限流键）", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/posts`);
      const up = new Headers(init?.headers);
      expect(up.get("authorization")).toBe("Bearer AT1");
      expect(up.get("cookie")).toBeNull();
      return jsonRes(OK_PAGE);
    });
    const res = await GET(makeReq("/posts", { cookie: "at=AT1" }));
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(200);
  });
});

describe("分页查询串逐字符透传（BFF 不解释分页）", () => {
  it("offset 模式 ?page=2&size=50：查询串与顺序原样落到上游", async () => {
    const spy = stubFetch(async (url) => {
      expect(url).toBe(`${BASE}/api/v1/posts?page=2&size=50`);
      const q = new URL(url).searchParams;
      return jsonRes({
        code: "OK",
        message: "success",
        data: { ...PAGE, page: Number(q.get("page")), size: Number(q.get("size")) },
      });
    });
    const res = await GET(makeReq("/posts?page=2&size=50"));
    expect(spy).toHaveBeenCalledTimes(1);
    const body = (await res.json()) as { data: { page: number; size: number } };
    expect(body.data.page).toBe(2);
    expect(body.data.size).toBe(50);
  });

  it("游标模式 ?cursor=…&size=5：. 与 base64url 的 - _ 不被改写、不被重排", async () => {
    const spy = stubFetch(async (url) => {
      expect(url).toBe(`${BASE}/api/v1/posts?cursor=${CURSOR}&size=5`);
      expect(new URL(url).searchParams.get("cursor")).toBe(CURSOR);
      return jsonRes({ code: "OK", message: "success", data: { ...PAGE, page: null, size: 5, nextCursor: null } });
    });
    const res = await GET(makeReq(`/posts?cursor=${CURSOR}&size=5`));
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(200);
    expect(((await res.json()) as { data: { page: number | null } }).data.page).toBeNull();
  });

  it("sort 透传：?sort=upCount&size=5 原样打到上游（R13 design D6：给「零改动」发一张可回看的门票）", async () => {
    const spy = stubFetch(async (url) => {
      expect(url).toBe(`${BASE}/api/v1/posts?sort=upCount&size=5`);
      return jsonRes({ code: "OK", message: "success", data: { ...PAGE, size: 5, nextCursor: null } });
    });
    const res = await GET(makeReq("/posts?sort=upCount&size=5"));
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(200);
  });

  it("cursor 与 page 同时给：BFF 不裁决谁优先（裁决权在后端 S12.7），两个参数都原样递上去", async () => {
    const spy = stubFetch(async (url) => {
      expect(url).toBe(`${BASE}/api/v1/posts?cursor=${CURSOR}&page=3&size=5`);
      return jsonRes({ code: "OK", message: "success", data: { ...PAGE, page: null } });
    });
    const res = await GET(makeReq(`/posts?cursor=${CURSOR}&page=3&size=5`));
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(200);
  });
});

describe("后端错误封套穿透（坏游标与限流都不许被 BFF 抹平）", () => {
  it("400 INVALID_CURSOR：状态与 code 原样穿透，不退化成 200 空页", async () => {
    stubFetch(async () =>
      jsonRes({ code: "INVALID_CURSOR", message: "Cursor is invalid or expired.", data: null }, 400),
    );
    const res = await GET(makeReq(`/posts?cursor=${CURSOR}`));
    expect(res.status).toBe(400);
    expect(((await res.json()) as { code: string }).code).toBe("INVALID_CURSOR");
  });

  it("400 VALIDATION_FAILED：fieldErrors 一并穿透（前端按 field 定位输入）", async () => {
    stubFetch(async () =>
      jsonRes(
        {
          code: "VALIDATION_FAILED",
          message: "Request validation failed.",
          data: null,
          fieldErrors: [{ field: "size", message: "must be between 1 and 100" }],
        },
        400,
      ),
    );
    const res = await GET(makeReq("/posts?size=abc"));
    expect(res.status).toBe(400);
    const body = (await res.json()) as { code: string; fieldErrors?: { field: string }[] };
    expect(body.code).toBe("VALIDATION_FAILED");
    expect(body.fieldErrors?.[0]?.field).toBe("size");
  });

  it("429 RATE_LIMITED：状态与 Retry-After 一起穿透（contentReadLimiter 120/min）", async () => {
    stubFetch(async () =>
      jsonRes({ code: "RATE_LIMITED", message: "too many", data: null }, 429, { "retry-after": "23" }),
    );
    const res = await GET(makeReq("/posts"));
    expect(res.status).toBe(429);
    expect(res.headers.get("retry-after")).toBe("23");
    expect(((await res.json()) as { code: string }).code).toBe("RATE_LIMITED");
  });
});
