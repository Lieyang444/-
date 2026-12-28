// /api/bff/chat/** 的 DELETE 登记测试（upgrade-ai-chat-window 3.3，qa S2.7）。
// 这条与同文件 PATCH 的唯一差别是动词：删会话是写操作 → 写门 + 登录门都在；
// 204 无体必须原样透出（apiFetch 靠"空体 → null"判成功），404 封套不得被 BFF 改写。
import { afterEach, describe, expect, it, vi } from "vitest";
import { DELETE } from "../src/app/api/bff/chat/[...path]/route";

const BASE = "http://backend.test";
process.env.BACKEND_API_BASE = BASE;

type Ctx = { params: Promise<{ path: string[] }> };

function makeReq(opts: { headers?: Record<string, string>; cookie?: string } = {}): Request {
  const headers = new Headers(opts.headers);
  if (opts.cookie) headers.set("cookie", opts.cookie);
  return new Request("http://3002.test/api/bff/chat/sessions/s1", { method: "DELETE", headers });
}

const ctx = (...segments: string[]): Ctx => ({ params: Promise.resolve({ path: segments }) });

function stubFetch(impl: (url: string, init?: RequestInit) => Promise<Response>) {
  const spy = vi.fn(async (input: string | URL | Request, init?: RequestInit) => impl(String(input), init));
  vi.stubGlobal("fetch", spy);
  return spy;
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("DELETE /api/bff/chat/sessions/{id}", () => {
  it("缺写门头：403 BFF_CLIENT_REQUIRED，不触达上游", async () => {
    const spy = stubFetch(async () => new Response(null, { status: 500 }));
    const res = await DELETE(makeReq(), ctx("sessions", "s1"));
    expect(res.status).toBe(403);
    expect(((await res.json()) as { code: string }).code).toBe("BFF_CLIENT_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("匿名（at/rt 皆无）：401 AUTH_REQUIRED，不触达上游", async () => {
    const spy = stubFetch(async () => new Response(null, { status: 500 }));
    const res = await DELETE(makeReq({ headers: { "x-bff-client": "1" } }), ctx("sessions", "s1"));
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("AUTH_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("登录后逐段编码转发，204 空体原样透出", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/chat/sessions/s%2F1`);
      expect(init?.method).toBe("DELETE");
      const up = new Headers(init?.headers);
      expect(up.get("authorization")).toBe("Bearer AT1");
      expect(up.get("x-bff-client")).toBe("1");
      return new Response(null, { status: 204 });
    });
    const res = await DELETE(
      makeReq({ headers: { "x-bff-client": "1" }, cookie: "at=AT1" }),
      ctx("sessions", "s/1"),
    );
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(204);
    expect(await res.text()).toBe("");
  });

  it("非本人/不存在的 404 SESSION_NOT_FOUND 封套原样透传（防探测同形语义不因 BFF 变色）", async () => {
    stubFetch(async () =>
      new Response(JSON.stringify({ code: "SESSION_NOT_FOUND", message: "Session not found." }), {
        status: 404,
        headers: { "content-type": "application/json; charset=utf-8" },
      }),
    );
    const res = await DELETE(
      makeReq({ headers: { "x-bff-client": "1" }, cookie: "at=AT1" }),
      ctx("sessions", "ghost"),
    );
    expect(res.status).toBe(404);
    expect(((await res.json()) as { code: string }).code).toBe("SESSION_NOT_FOUND");
  });
});
