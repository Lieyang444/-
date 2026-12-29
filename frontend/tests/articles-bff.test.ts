// /api/bff/articles 路由登记测试：route 文件只做 1:1 路径登记，本测试钉的是**登记参数**
// （write:true + auth:true）——漏 write 则浏览器写请求全 403，漏 auth 则游客打到后端才 401。
// forward 的通用语义（单飞刷新/Cookie 剥离等）由 tests/bff.test.ts 全局钉死，此处不重复。
import { afterEach, describe, expect, it, vi } from "vitest";
import { POST } from "../src/app/api/bff/articles/route";
import * as assistRoute from "../src/app/api/bff/ai/assist/route";

const BASE = "http://backend.test";
process.env.BACKEND_API_BASE = BASE;

function makeReq(
  init: { body?: string; headers?: Record<string, string>; cookie?: string; path?: string } = {},
): Request {
  const headers = new Headers(init.headers);
  if (init.cookie) headers.set("cookie", init.cookie);
  return new Request(`http://3002.test${init.path ?? "/api/bff/articles"}`, {
    method: "POST",
    body: init.body,
    headers,
  });
}

function jsonRes(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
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

describe("POST /api/bff/articles", () => {
  it("缺写门头：403 BFF_CLIENT_REQUIRED，不触达上游", async () => {
    const spy = stubFetch(async () => jsonRes({}, 500));
    const res = await POST(makeReq({ body: "{}" }));
    expect(res.status).toBe(403);
    expect(((await res.json()) as { code: string }).code).toBe("BFF_CLIENT_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("游客（at/rt 皆无）：401 AUTH_REQUIRED，不打后端", async () => {
    const spy = stubFetch(async () => jsonRes({}, 200));
    const res = await POST(
      makeReq({ body: "{}", headers: { "x-bff-client": "1" } }),
    );
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("AUTH_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("带 at 的写请求：Cookie 换 Bearer + 身份戳转发，201 封套原样透传", async () => {
    const DTO = {
      id: "0198e1c0-0000-7000-8000-000000000001",
      authorId: "u1",
      title: "Hello",
      content: "# hi",
      coverImage: null,
      tags: null,
      status: "draft",
      createdAt: "2026-01-01T00:00:00.000Z",
      updatedAt: "2026-01-01T00:00:00.000Z",
    };
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/articles`);
      const up = new Headers(init?.headers);
      expect(up.get("authorization")).toBe("Bearer AT1");
      expect(up.get("x-bff-client")).toBe("1");
      expect(up.get("cookie")).toBeNull();
      return jsonRes({ code: "OK", message: "success", data: DTO }, 201);
    });
    const res = await POST(
      makeReq({ body: JSON.stringify({ title: "Hello", content: "# hi" }), headers: { "x-bff-client": "1" }, cookie: "at=AT1" }),
    );
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(201);
    const body = (await res.json()) as { code: string; data: { id: string } };
    expect(body.code).toBe("OK");
    expect(body.data.id).toBe(DTO.id);
  });
});

// R9 写作辅助登记（add-ai-writing-and-attraction-tools 7.3）：同一套写门/登录闸门判例，
// 钉的是**这条路由自己的登记参数**——path 拼错就打不到后端，漏 write 则浏览器全 403。
describe("POST /api/bff/ai/assist", () => {
  it("只登记 POST：不导出 GET/PUT/DELETE ⇒ 非登记方法由 Next 直接 405，不存在透传路径", () => {
    expect(Object.keys(assistRoute).sort()).toEqual(["POST", "dynamic"]);
    expect(assistRoute.dynamic).toBe("force-dynamic");
  });

  it("缺写门头：403 BFF_CLIENT_REQUIRED，不触达上游", async () => {
    const spy = stubFetch(async () => jsonRes({}, 500));
    const res = await assistRoute.POST(makeReq({ path: "/api/bff/ai/assist", body: '{"kind":"title"}' }));
    expect(res.status).toBe(403);
    expect(((await res.json()) as { code: string }).code).toBe("BFF_CLIENT_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("游客（at/rt 皆无）：401 AUTH_REQUIRED，不打后端（该端点不在任何匿名放行清单）", async () => {
    const spy = stubFetch(async () => jsonRes({}, 200));
    const res = await assistRoute.POST(
      makeReq({ path: "/api/bff/ai/assist", body: '{"kind":"title"}', headers: { "x-bff-client": "1" } }),
    );
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("AUTH_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("带 at：换 Bearer 打到 /api/v1/ai/assist，200 封套原样透传（建议键不被 BFF 改写）", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/ai/assist`);
      const up = new Headers(init?.headers);
      expect(up.get("authorization")).toBe("Bearer AT1");
      expect(up.get("x-bff-client")).toBe("1");
      expect(up.get("cookie")).toBeNull();
      // forward 转发的是 req.arrayBuffer() 的原始字节（不是重新序列化过的 JSON），
      // 所以这里按字节解码比字面量——顺带钉住"BFF 不重新装配请求体"这件事。
      expect(typeof init?.body).toBe("object");
      expect(new TextDecoder().decode(init?.body as ArrayBuffer)).toBe('{"kind":"title","content":"# hi"}');
      return jsonRes({ code: "OK", message: "success", data: { kind: "title", titles: ["A", "B"] } });
    });
    const res = await assistRoute.POST(
      makeReq({
        path: "/api/bff/ai/assist",
        body: JSON.stringify({ kind: "title", content: "# hi" }),
        headers: { "x-bff-client": "1" },
        cookie: "at=AT1",
      }),
    );
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(200);
    const body = (await res.json()) as { code: string; data: { titles: string[] } };
    expect(body.data.titles).toEqual(["A", "B"]);
  });

  it("后端 429 的 Retry-After 穿透 BFF（专属桶 ai-assist-per-min 的语义要能到浏览器）", async () => {
    stubFetch(async () =>
      new Response(JSON.stringify({ code: "RATE_LIMITED", message: "Too many requests." }), {
        status: 429,
        headers: { "content-type": "application/json; charset=utf-8", "retry-after": "42" },
      }),
    );
    const res = await assistRoute.POST(
      makeReq({
        path: "/api/bff/ai/assist",
        body: '{"kind":"tags","content":"c"}',
        headers: { "x-bff-client": "1" },
        cookie: "at=AT1",
      }),
    );
    expect(res.status).toBe(429);
    expect(res.headers.get("retry-after")).toBe("42");
  });
});
