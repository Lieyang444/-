// /api/bff/community/waitlist 登记测试：这条与 articles 那条的**唯一差别是 auth:false**——
// waitlist 的意义就是让还没账号的人留邮箱，误挂 auth:true 会把游客全挡在 BFF（401 AUTH_REQUIRED），
// 后端那条 PERMIT_ALL 放行也就永远等不到请求。write:true 照旧（CSRF 双保险，与登录态无关）。
import { afterEach, describe, expect, it, vi } from "vitest";
import { POST } from "../src/app/api/bff/community/waitlist/route";

const BASE = "http://backend.test";
process.env.BACKEND_API_BASE = BASE;

function makeReq(init: { body?: string; headers?: Record<string, string>; cookie?: string } = {}): Request {
  const headers = new Headers(init.headers);
  if (init.cookie) headers.set("cookie", init.cookie);
  return new Request("http://3002.test/api/bff/community/waitlist", { method: "POST", body: init.body, headers });
}

function jsonRes(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}

function stubFetch(impl: (url: string, init?: RequestInit) => Promise<Response>) {
  const spy = vi.fn(async (input: string | URL | Request, init?: RequestInit) => impl(String(input), init));
  vi.stubGlobal("fetch", spy);
  return spy;
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("POST /api/bff/community/waitlist", () => {
  it("缺写门头：403 BFF_CLIENT_REQUIRED，不触达上游", async () => {
    const spy = stubFetch(async () => jsonRes({}, 500));
    const res = await POST(makeReq({ body: "{\"email\":\"a@x.com\"}" }));
    expect(res.status).toBe(403);
    expect(((await res.json()) as { code: string }).code).toBe("BFF_CLIENT_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("游客（at/rt 皆无）照样转发：不预置 authorization，201 封套原样透传", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/community/waitlist`);
      const up = new Headers(init?.headers);
      expect(up.get("authorization")).toBeNull();
      expect(up.get("x-bff-client")).toBe("1"); // BFF 自己打的身份戳，与浏览器头无关
      return jsonRes({ code: "OK", message: "success", data: { alreadyOnList: false } }, 201);
    });
    const res = await POST(
      makeReq({ body: JSON.stringify({ email: "guest@x.com" }), headers: { "x-bff-client": "1" } }),
    );
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(201);
    expect(((await res.json()) as { data: { alreadyOnList: boolean } }).data.alreadyOnList).toBe(false);
  });

  it("已登录用户也允许提交（有 at 就照常带上 Bearer），幂等 200 不被改写", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(new Headers(init?.headers).get("authorization")).toBe("Bearer AT1");
      return jsonRes({ code: "OK", message: "success", data: { alreadyOnList: true } }, 200);
    });
    const res = await POST(
      makeReq({ body: JSON.stringify({ email: "dup@x.com" }), headers: { "x-bff-client": "1" }, cookie: "at=AT1" }),
    );
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(200);
    expect(((await res.json()) as { data: { alreadyOnList: boolean } }).data.alreadyOnList).toBe(true);
  });

  it("429 的 Retry-After 穿透 BFF（限流语义不能在内核层被吞）", async () => {
    stubFetch(async () =>
      new Response(JSON.stringify({ code: "RATE_LIMITED", message: "Too many requests." }), {
        status: 429,
        headers: { "content-type": "application/json; charset=utf-8", "retry-after": "37" },
      }),
    );
    const res = await POST(
      makeReq({ body: JSON.stringify({ email: "rl@x.com" }), headers: { "x-bff-client": "1" } }),
    );
    expect(res.status).toBe(429);
    expect(res.headers.get("retry-after")).toBe("37");
  });
});
