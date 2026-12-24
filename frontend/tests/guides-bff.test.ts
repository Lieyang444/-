// guides BFF 路由契约（tasks 3.2/3.3）：直测 route handler——admin catch-all 的鉴权/写门/路径再编码，
// 公开列表的匿名透传。沿用 bff.test.ts 的 stubFetch 纪律，不依赖后端进程。
import { afterEach, describe, expect, it, vi } from "vitest";
import { GET as adminGet, POST as adminPost } from "../src/app/api/bff/admin/[...path]/route";
import { GET as attractionsGet } from "../src/app/api/bff/attractions/route";

const BASE = "http://backend.test";
process.env.BACKEND_API_BASE = BASE;

function makeReq(
  path: string,
  init: { method?: string; body?: string; headers?: Record<string, string>; cookie?: string } = {},
): Request {
  const headers = new Headers(init.headers);
  if (init.cookie) headers.set("cookie", init.cookie);
  return new Request(`http://3002.test${path}`, {
    method: init.method ?? "GET",
    body: init.body,
    headers,
  });
}

function stubFetch(impl: (url: string, init?: RequestInit) => Promise<Response>) {
  const spy = vi.fn(async (input: string | URL | Request, init?: RequestInit) =>
    impl(String(input), init),
  );
  vi.stubGlobal("fetch", spy);
  return spy;
}

afterEach(() => vi.unstubAllGlobals());

const ctx = (...path: string[]) => ({ params: Promise.resolve({ path }) });

describe("admin catch-all（tasks 3.3）", () => {
  it("无 Cookie 的 GET 直接 401 AUTH_REQUIRED，不打后端", async () => {
    const spy = stubFetch(async () => new Response(null, { status: 500 }));
    const res = await adminGet(makeReq("/api/bff/admin/attractions"), ctx("attractions"));
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("AUTH_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("带 at 的 GET 透传路径与查询串", async () => {
    const spy = stubFetch(async (url) => {
      expect(url).toBe(`${BASE}/api/v1/admin/attractions?limit=5`);
      return new Response(JSON.stringify({ items: [] }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    });
    const res = await adminGet(makeReq("/api/bff/admin/attractions?limit=5", { cookie: "at=AT" }), ctx("attractions"));
    expect(res.status).toBe(200);
    expect(spy).toHaveBeenCalledTimes(1);
  });

  it("写请求缺 x-bff-client → 403 BFF_CLIENT_REQUIRED，不打后端", async () => {
    const spy = stubFetch(async () => new Response(null, { status: 500 }));
    const res = await adminPost(
      makeReq("/api/bff/admin/guides/g1/publish", { method: "POST", body: "{}", cookie: "at=AT" }),
      ctx("guides", "g1", "publish"),
    );
    expect(res.status).toBe(403);
    expect(((await res.json()) as { code: string }).code).toBe("BFF_CLIENT_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("路径段再编码：解码后的 ?、空格不逃逸成查询/新段", async () => {
    const spy = stubFetch(async (url) => {
      expect(url).toBe(`${BASE}/api/v1/admin/attractions/a%20b%3Fc`);
      return new Response(null, { status: 200 });
    });
    await adminGet(makeReq("/api/bff/admin/attractions/a%20b%3Fc", { cookie: "at=AT" }), ctx("attractions", "a b?c"));
    expect(spy).toHaveBeenCalledTimes(1);
  });
});

describe("公开列表（tasks 3.2 加载更多）", () => {
  it("匿名 GET 透传查询串并回上游 JSON", async () => {
    stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/attractions?city=CN-BJ&cursor=x1`);
      expect(new Headers(init?.headers).get("authorization")).toBeNull();
      return new Response(JSON.stringify({ items: [], nextCursor: null }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    });
    const res = await attractionsGet(
      makeReq("/api/bff/attractions?city=CN-BJ&cursor=x1"),
    );
    expect(res.status).toBe(200);
    expect(((await res.json()) as { items: unknown[] }).items).toEqual([]);
  });
});
