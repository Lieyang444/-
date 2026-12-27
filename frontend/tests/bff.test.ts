// BFF 契约测试（revise-stack-nextjs tasks 3.2/3.3/3.4；stub upstream，不依赖后端进程）。
import { afterEach, describe, expect, it, vi } from "vitest";
import { forward } from "../src/server/bff";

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

function jsonRes(body: unknown, status = 200, extra: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", ...extra },
  });
}

type Stub = (url: string, init?: RequestInit) => Promise<Response>;
function stubFetch(impl: Stub) {
  const spy = vi.fn(async (input: string | URL | Request, init?: RequestInit) =>
    impl(String(input), init),
  );
  vi.stubGlobal("fetch", spy);
  return spy;
}

const bearerOf = (init?: RequestInit) => new Headers(init?.headers).get("authorization");

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("S3.2 token 签发→Cookie 剥离", () => {
  it("login 成功：body 无 token，双 Cookie 属性逐项匹配（at 15min/rt 30d、Path、HttpOnly、Lax）", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/auth/login`);
      // BFF→后端：必带身份戳 x-bff-client:1（后端写门开关凭据），且绝不泄漏浏览器 Cookie 头
      const up = new Headers(init?.headers);
      expect(up.get("x-bff-client")).toBe("1");
      expect(up.get("cookie")).toBeNull();
      return jsonRes({ user: { id: "u1" }, accessToken: "AT1", refreshToken: "RT1" }, 200);
    });
    const res = await forward(
      makeReq("/api/bff/auth/login", { method: "POST", body: "{}", headers: { "x-bff-client": "1" }, cookie: "junk=abc" }),
      { path: "/api/v1/auth/login", write: true, tokenIssue: true },
    );
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(200);
    const body = (await res.json()) as Record<string, unknown>;
    expect(body).toEqual({ user: { id: "u1" } }); // accessToken/refreshToken 已剥离
    const cookies = res.headers.getSetCookie();
    expect(cookies).toHaveLength(2);
    expect(cookies[0]).toContain("at=AT1");
    expect(cookies[0]).toContain("Path=/api/bff");
    expect(cookies[0]).toContain("Max-Age=900");
    expect(cookies[0]).toContain("SameSite=Lax");
    expect(cookies[0]).toContain("HttpOnly");
    expect(cookies[1]).toContain("rt=RT1");
    expect(cookies[1]).toContain("Path=/api/bff/auth");
    expect(cookies[1]).toContain("Max-Age=2592000");
  });

  it("login 失败 401：封套透传、不写任何 Cookie", async () => {
    stubFetch(async () => jsonRes({ code: "INVALID_CREDENTIALS", message: "Email or password is incorrect." }, 401));
    const res = await forward(
      makeReq("/api/bff/auth/login", { method: "POST", body: "{}", headers: { "x-bff-client": "1" } }),
      { path: "/api/v1/auth/login", write: true, tokenIssue: true },
    );
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("INVALID_CREDENTIALS");
    expect(res.headers.getSetCookie()).toHaveLength(0);
  });
});

describe("S3.3 写门与透传", () => {
  it("缺 x-bff-client 的写请求 403 且不触达上游（CSRF 简单请求等价）", async () => {
    const spy = stubFetch(async () => jsonRes({}, 500));
    const res = await forward(makeReq("/api/bff/ask", { method: "POST", body: "{}" }), {
      path: "/api/v1/ask",
      write: true,
    });
    expect(res.status).toBe(403);
    expect(((await res.json()) as { code: string }).code).toBe("BFF_CLIENT_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("游客 auth 请求：at/rt 皆缺 → 401 AUTH_REQUIRED，不打后端", async () => {
    const spy = stubFetch(async () => jsonRes({}, 200));
    const res = await forward(makeReq("/api/bff/me"), { path: "/api/v1/me", auth: true });
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("AUTH_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("429 透传：状态、Retry-After、封套原样穿 BFF", async () => {
    stubFetch(async () =>
      jsonRes({ code: "ASK_RATE_LIMITED", message: "Too many requests." }, 429, { "retry-after": "42" }),
    );
    const res = await forward(
      makeReq("/api/bff/ask", {
        method: "POST",
        body: "{}",
        headers: { "x-bff-client": "1" },
        cookie: "at=GOOD",
      }),
      { path: "/api/v1/ask", auth: true, write: true },
    );
    expect(res.status).toBe(429);
    expect(res.headers.get("retry-after")).toBe("42");
    expect(((await res.json()) as { code: string }).code).toBe("ASK_RATE_LIMITED");
  });
});

describe("S3.2 单飞刷新与轮换", () => {
  const refreshStub = (calls: string[]): Stub => async (url, init) => {
    const auth = bearerOf(init);
    calls.push(`${url} ${auth}`);
    if (url === `${BASE}/api/v1/auth/refresh`) return jsonRes({ accessToken: "AT2", refreshToken: "RT2" });
    if (auth === "Bearer AT2") return jsonRes({ ok: 1 });
    return jsonRes({ code: "AUTH_REQUIRED", message: "Authentication is required." }, 401);
  };

  it("at 失效：单飞 refresh → 轮换双 Cookie → 重放成功", async () => {
    const calls: string[] = [];
    stubFetch(refreshStub(calls));
    const res = await forward(makeReq("/api/bff/me", { cookie: "at=OLD; rt=RT" }), {
      path: "/api/v1/me",
      auth: true,
    });
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual({ ok: 1 });
    const cookies = res.headers.getSetCookie();
    expect(cookies.some((c) => c.startsWith("at=AT2;"))).toBe(true);
    expect(cookies.some((c) => c.startsWith("rt=RT2;"))).toBe(true);
    expect(calls).toHaveLength(3); // 首打 401 + refresh 一次 + 重放
  });

  it("并发双请求共用一次 refresh（单飞锁）", async () => {
    const calls: string[] = [];
    stubFetch(refreshStub(calls));
    const run = () =>
      forward(makeReq("/api/bff/me", { cookie: "at=OLD; rt=RT" }), { path: "/api/v1/me", auth: true });
    const [a, b] = await Promise.all([run(), run()]);
    expect(a.status).toBe(200);
    expect(b.status).toBe(200);
    expect(calls.filter((c) => c.includes("/auth/refresh"))).toHaveLength(1);
  });

  it("refresh 被拒（重放族）：401 REFRESH_REUSED 透传 + 清双 Cookie", async () => {
    stubFetch(async (url) => {
      if (url === `${BASE}/api/v1/auth/refresh`)
        return jsonRes({ code: "REFRESH_REUSED", message: "Session revoked." }, 401);
      return jsonRes({ code: "AUTH_REQUIRED", message: "Authentication is required." }, 401);
    });
    const res = await forward(makeReq("/api/bff/me", { cookie: "at=OLD; rt=RT" }), {
      path: "/api/v1/me",
      auth: true,
    });
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("REFRESH_REUSED");
    const cookies = res.headers.getSetCookie();
    expect(cookies.some((c) => c.startsWith("at=;") && c.includes("Max-Age=0"))).toBe(true);
    expect(cookies.some((c) => c.startsWith("rt=;") && c.includes("Max-Age=0"))).toBe(true);
  });

  it("显式 refresh 路由：204 + 双 Cookie 换发；无 rt → 401", async () => {
    stubFetch(async () => jsonRes({ accessToken: "AT2", refreshToken: "RT2" }));
    const ok = await forward(makeReq("/api/bff/auth/refresh", { method: "POST", headers: { "x-bff-client": "1" }, cookie: "rt=RT" }), {
      path: "/api/v1/auth/refresh",
      write: true,
      refreshRotate: true,
    });
    expect(ok.status).toBe(204);
    expect(ok.headers.getSetCookie()).toHaveLength(2);

    const anon = await forward(
      makeReq("/api/bff/auth/refresh", { method: "POST", headers: { "x-bff-client": "1" } }),
      { path: "/api/v1/auth/refresh", write: true, refreshRotate: true },
    );
    expect(anon.status).toBe(401);
  });
});

describe("S3.4 SSE 透传与 logout", () => {
  it("SSE：流式分块直达、禁缓存头齐备、不断链不聚合", async () => {
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new TextEncoder().encode('data: {"event":"meta","sessionId":"s1"}\n\n'));
        controller.enqueue(new TextEncoder().encode('data: {"event":"done","finishReason":"answered"}\n\n'));
        controller.close();
      },
    });
    stubFetch(async () => new Response(stream, { status: 200, headers: { "content-type": "text/event-stream" } }));
    const res = await forward(
      makeReq("/api/bff/ask", {
        method: "POST",
        body: '{"message":"hello world"}',
        headers: { "x-bff-client": "1", "content-type": "application/json" },
        cookie: "at=GOOD",
      }),
      { path: "/api/v1/ask", auth: true, write: true, sse: true },
    );
    expect(res.status).toBe(200);
    expect(res.headers.get("content-type")).toContain("text/event-stream");
    expect(res.headers.get("cache-control")).toContain("no-transform");
    expect(res.headers.get("x-accel-buffering")).toBe("no");
    const text = await res.text();
    expect(text).toContain('"event":"meta"');
    expect(text).toContain('"event":"done"'); // 两帧完整直达
  });

  it("logout：无论上游结果 204 + 清双 Cookie", async () => {
    stubFetch(async () => new Response(null, { status: 204 }));
    const res = await forward(
      makeReq("/api/bff/auth/logout", { method: "POST", headers: { "x-bff-client": "1" }, cookie: "at=GOOD; rt=RT" }),
      { path: "/api/v1/auth/logout", write: true, logout: true },
    );
    expect(res.status).toBe(204);
    const cookies = res.headers.getSetCookie();
    expect(cookies.some((c) => c.startsWith("at=;") && c.includes("Max-Age=0"))).toBe(true);
    expect(cookies.some((c) => c.startsWith("rt=;") && c.includes("Max-Age=0"))).toBe(true);
  });

  it("health 公开透传（无凭据参与）", async () => {
    stubFetch(async (url) => {
      expect(url).toBe(`${BASE}/api/v1/health`);
      return jsonRes({ status: "UP" });
    });
    const res = await forward(makeReq("/api/bff/health"), { path: "/api/v1/health" });
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual({ status: "UP" });
  });
});

describe("S1.6 BFF 客户端 IP 透传（16C 登记灰带，tasks 3.1）", () => {
  it("入站带 X-Forwarded-For：原样转发（后端 register IP 桶按真实首 IP 计）", async () => {
    const spy = stubFetch(async (_url, init) => {
      const up = new Headers(init?.headers);
      expect(up.get("x-forwarded-for")).toBe("203.0.113.7, 10.0.0.1");
      return jsonRes({ id: "u1" }, 201);
    });
    const res = await forward(
      makeReq("/api/bff/auth/register", {
        method: "POST",
        body: "{}",
        headers: { "x-bff-client": "1", "x-forwarded-for": "203.0.113.7, 10.0.0.1" },
      }),
      { path: "/api/v1/auth/register", write: true },
    );
    expect(res.status).toBe(201);
    expect(spy).toHaveBeenCalledTimes(1);
  });

  it("入站无 XFF：不发明伪值（无代理层时后端按 socket 地址归桶，灰带登记在前置 nginx）", async () => {
    const spy = stubFetch(async (_url, init) => {
      const up = new Headers(init?.headers);
      expect(up.get("x-forwarded-for")).toBeNull();
      return jsonRes({ id: "u1" }, 201);
    });
    const res = await forward(
      makeReq("/api/bff/auth/register", { method: "POST", body: "{}", headers: { "x-bff-client": "1" } }),
      { path: "/api/v1/auth/register", write: true },
    );
    expect(res.status).toBe(201);
    expect(spy).toHaveBeenCalledTimes(1);
  });
});

describe("add-auth-security-and-status R9：423/403 透传、不触发静默刷新循环", () => {
  it("locked 423：原样透传 ACCOUNT_LOCKED，不调用 refresh、不清 Cookie", async () => {
    const spy = stubFetch(async () =>
      jsonRes({ code: "ACCOUNT_LOCKED", message: "This account is temporarily locked." }, 423),
    );
    const res = await forward(makeReq("/api/bff/me", { cookie: "at=OLD; rt=RT" }), {
      path: "/api/v1/auth/me",
      auth: true,
    });
    expect(res.status).toBe(423);
    expect(await res.json()).toEqual({
      code: "ACCOUNT_LOCKED",
      message: "This account is temporarily locked.",
    });
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.headers.getSetCookie()).toHaveLength(0);
  });

  it("email_unverified 403：显式 refresh 路由透传 EMAIL_UNVERIFIED 及其原消息", async () => {
    stubFetch(async () =>
      jsonRes({ code: "EMAIL_UNVERIFIED", message: "Please verify your email before continuing." }, 403),
    );
    const res = await forward(
      makeReq("/api/bff/auth/refresh", { method: "POST", headers: { "x-bff-client": "1" }, cookie: "rt=RT" }),
      { path: "/api/v1/auth/refresh", write: true, refreshRotate: true },
    );
    expect(res.status).toBe(403);
    expect(await res.json()).toEqual({
      code: "EMAIL_UNVERIFIED",
      message: "Please verify your email before continuing.",
    });
    expect(res.headers.getSetCookie()).toHaveLength(0);
  });

  it("deleted 401：刷新被拒后保持 401 并清双 Cookie（不以 403/423 泄露注销事实）", async () => {
    stubFetch(async (url) =>
      url === `${BASE}/api/v1/auth/refresh`
        ? jsonRes({ code: "TOKEN_INVALID", message: "Session is no longer valid." }, 401)
        : jsonRes({ code: "AUTH_REQUIRED", message: "Authentication is required." }, 401),
    );
    const res = await forward(makeReq("/api/bff/me", { cookie: "at=OLD; rt=RT" }), {
      path: "/api/v1/auth/me",
      auth: true,
    });
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("TOKEN_INVALID");
    const cookies = res.headers.getSetCookie();
    expect(cookies.some((c) => c.startsWith("at=;") && c.includes("Max-Age=0"))).toBe(true);
    expect(cookies.some((c) => c.startsWith("rt=;") && c.includes("Max-Age=0"))).toBe(true);
  });
});

describe("add-account-security R11：改密成功即会话终结（sessionEndOnSuccess）", () => {
  const change = (reply: () => Response, spyLog: string[]) =>
    stubFetch(async (url, init) => {
      spyLog.push(`${url} ${bearerOf(init)}`);
      return reply();
    });

  it("204：清双 Cookie、body 为空、上游只打一次", async () => {
    const calls: string[] = [];
    change(() => new Response(null, { status: 204 }), calls);
    const res = await forward(
      makeReq("/api/bff/auth/password/change", {
        method: "POST",
        body: '{"currentPassword":"old-one-12345","newPassword":"new-one-12345"}',
        headers: { "x-bff-client": "1", "content-type": "application/json" },
        cookie: "at=GOOD; rt=RT",
      }),
      { path: "/api/v1/auth/password/change", auth: true, write: true, sessionEndOnSuccess: true },
    );
    expect(res.status).toBe(204);
    expect(await res.text()).toBe("");
    expect(calls).toHaveLength(1);
    const cookies = res.headers.getSetCookie();
    expect(cookies.some((c) => c.startsWith("at=;") && c.includes("Path=/api/bff") && c.includes("Max-Age=0"))).toBe(true);
    expect(cookies.some((c) => c.startsWith("rt=;") && c.includes("Path=/api/bff/auth") && c.includes("Max-Age=0"))).toBe(true);
  });

  it("401（旧密码不符）：原样透传 INVALID_CREDENTIALS，不触发静默刷新、不清 Cookie（会话还活着）", async () => {
    const calls: string[] = [];
    change(() => jsonRes({ code: "INVALID_CREDENTIALS", message: "Email or password is incorrect." }, 401), calls);
    const res = await forward(
      makeReq("/api/bff/auth/password/change", {
        method: "POST",
        body: '{"currentPassword":"typo","newPassword":"new-one-12345"}',
        headers: { "x-bff-client": "1", "content-type": "application/json" },
        cookie: "at=GOOD; rt=RT",
      }),
      { path: "/api/v1/auth/password/change", auth: true, write: true, sessionEndOnSuccess: true },
    );
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("INVALID_CREDENTIALS");
    expect(calls).toHaveLength(1); // 没有第二次 refresh + 重放
    expect(calls.some((c) => c.includes("/auth/refresh"))).toBe(false);
    expect(res.headers.getSetCookie()).toHaveLength(0);
  });

  it("429：Retry-After 与封套原样穿 BFF（改密与 login 同桶，限流语义不被 BFF 吞掉）", async () => {
    const calls: string[] = [];
    change(
      () => jsonRes({ code: "RATE_LIMITED", message: "Too many requests. Please slow down." }, 429, { "retry-after": "300" }),
      calls,
    );
    const res = await forward(
      makeReq("/api/bff/auth/password/change", {
        method: "POST",
        body: "{}",
        headers: { "x-bff-client": "1", "content-type": "application/json" },
        cookie: "at=GOOD; rt=RT",
      }),
      { path: "/api/v1/auth/password/change", auth: true, write: true, sessionEndOnSuccess: true },
    );
    expect(res.status).toBe(429);
    expect(res.headers.get("retry-after")).toBe("300");
    expect(((await res.json()) as { code: string }).code).toBe("RATE_LIMITED");
    expect(res.headers.getSetCookie()).toHaveLength(0);
  });
});

describe("add-account-security R12：验证链路的两个薄壳（send 需会话 / verify 匿名）", () => {
  it("send 无 Cookie：BFF 直接 401 AUTH_REQUIRED，不打后端", async () => {
    const spy = stubFetch(async () => new Response(null, { status: 204 }));
    const res = await forward(
      makeReq("/api/bff/auth/email-verification/send", {
        method: "POST",
        body: "{}",
        headers: { "x-bff-client": "1", "content-type": "application/json" },
      }),
      { path: "/api/v1/auth/email-verification/send", auth: true, write: true },
    );
    expect(res.status).toBe(401);
    expect(((await res.json()) as { code: string }).code).toBe("AUTH_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("send 有会话：带 Bearer 与写门戳转发，204 原样回且不带任何 Cookie 变更", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/auth/email-verification/send`);
      expect(bearerOf(init)).toBe("Bearer GOOD");
      expect(new Headers(init?.headers).get("x-bff-client")).toBe("1");
      return new Response(null, { status: 204 });
    });
    const res = await forward(
      makeReq("/api/bff/auth/email-verification/send", {
        method: "POST",
        body: "{}",
        headers: { "x-bff-client": "1", "content-type": "application/json" },
        cookie: "at=GOOD; rt=RT",
      }),
      { path: "/api/v1/auth/email-verification/send", auth: true, write: true },
    );
    expect(res.status).toBe(204);
    expect(res.headers.getSetCookie()).toHaveLength(0); // 重发不是会话事件：Cookie 一动不动
    expect(spy).toHaveBeenCalledTimes(1);
  });

  it("verify 不带会话也转发（匿名出口），400 VERIFICATION_INVALID 与封套逐字透传", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/auth/email-verification/verify`);
      expect(bearerOf(init)).toBeNull(); // 没 Cookie 就不该编出 Authorization 头
      return jsonRes({ code: "VERIFICATION_INVALID", message: "This verification link is no longer usable. Please request a new one." }, 400);
    });
    const res = await forward(
      makeReq("/api/bff/auth/email-verification/verify", {
        method: "POST",
        body: '{"token":"deadbeef"}',
        headers: { "x-bff-client": "1", "content-type": "application/json" },
      }),
      { path: "/api/v1/auth/email-verification/verify", write: true },
    );
    expect(spy).toHaveBeenCalledTimes(1);
    expect(res.status).toBe(400);
    expect(((await res.json()) as { code: string }).code).toBe("VERIFICATION_INVALID");
  });
});

function collectKeys(node: unknown, acc: string[]): string[] {
  if (Array.isArray(node)) for (const item of node) collectKeys(item, acc);
  else if (node !== null && typeof node === "object")
    for (const [k, v] of Object.entries(node as Record<string, unknown>)) {
      acc.push(k);
      collectKeys(v, acc);
    }
  return acc;
}

describe("harden-token-relay-and-status-declaration：令牌边界 fail-closed", () => {
  it("1.1 上游把双令牌挪进下一层：双 Cookie 照常落位，透出体在任何深度都不含令牌键", async () => {
    stubFetch(async () =>
      jsonRes({ code: 0, message: "ok", data: { user: { id: "u1" }, accessToken: "AT1", refreshToken: "RT1" } }, 200),
    );
    const res = await forward(
      makeReq("/api/bff/auth/login", { method: "POST", body: "{}", headers: { "x-bff-client": "1" } }),
      { path: "/api/v1/auth/login", write: true, tokenIssue: true },
    );
    expect(res.status).toBe(200);
    const text = await res.text();
    expect(text).not.toContain("AT1");
    expect(text).not.toContain("RT1");
    expect(collectKeys(JSON.parse(text), [])).not.toContain("accessToken");
    expect(collectKeys(JSON.parse(text), [])).not.toContain("refreshToken");
    const cookies = res.headers.getSetCookie();
    expect(cookies).toHaveLength(2);
    expect(cookies[0]).toContain("at=AT1");
    expect(cookies[1]).toContain("rt=RT1");
  });

  it("1.3 上游 2xx 只摘到一枚：半个会话不是会话 → 502 UPSTREAM_SHAPE_MISMATCH、不透体、清双 Cookie", async () => {
    stubFetch(async () => jsonRes({ user: { id: "u1" }, accessToken: "AT1" }, 200));
    const res = await forward(
      makeReq("/api/bff/auth/login", { method: "POST", body: "{}", headers: { "x-bff-client": "1" } }),
      { path: "/api/v1/auth/login", write: true, tokenIssue: true },
    );
    expect(res.status).toBe(502);
    expect(((await res.json()) as { code: string }).code).toBe("UPSTREAM_SHAPE_MISMATCH");
    const cookies = res.headers.getSetCookie();
    expect(cookies).toHaveLength(2);
    for (const c of cookies) {
      expect(c).toContain("Max-Age=0");
      expect(c).not.toContain("AT1");
    }
  });

  it("1.7 注册待验证（S12.7）：201 且两枚令牌整个缺席 → 原样放行、零 Cookie，不得判 502", async () => {
    stubFetch(async () => jsonRes({ user: { id: "u1", email: "a@b.c", createdAt: "2026-12-27T00:00:00.000Z" } }, 201));
    const res = await forward(
      makeReq("/api/bff/auth/register", { method: "POST", body: "{}", headers: { "x-bff-client": "1" } }),
      { path: "/api/v1/auth/register", write: true, tokenIssue: true },
    );
    expect(res.status).toBe(201);
    expect(((await res.json()) as { user: { id: string } }).user.id).toBe("u1");
    expect(res.headers.getSetCookie()).toHaveLength(0);
  });

  it("1.4 上游 2xx 但体不是 JSON：出 502 封套，而不是让 JSON.parse 抛成 Next 500", async () => {
    stubFetch(async () => new Response("<html>bad gateway from proxy</html>", { status: 200, headers: { "content-type": "text/html" } }));
    const res = await forward(
      makeReq("/api/bff/auth/login", { method: "POST", body: "{}", headers: { "x-bff-client": "1" } }),
      { path: "/api/v1/auth/login", write: true, tokenIssue: true },
    );
    expect(res.status).toBe(502);
    expect(((await res.json()) as { code: string }).code).toBe("UPSTREAM_SHAPE_MISMATCH");
  });

  it("1.5 静默刷新拿到 2xx 却读不到双令牌：报 502 契约错位，不伪装成 401 会话过期，也不重放原请求", async () => {
    const spy = stubFetch(async (url) => {
      if (url === `${BASE}/api/v1/auth/refresh`) {
        // 只回一枚（且已挪层）：任意深度提取也补不出第二枚——这才是"读不到双令牌"
        return jsonRes({ data: { accessToken: "AT2" } }, 200);
      }
      expect(url).toBe(`${BASE}/api/v1/me`);
      return jsonRes({ code: "TOKEN_INVALID", message: "Session expired." }, 401);
    });
    const res = await forward(
      makeReq("/api/bff/me", { cookie: "at=DEAD; rt=RT1" }),
      { path: "/api/v1/me", auth: true },
    );
    expect(res.status).toBe(502);
    expect(((await res.json()) as { code: string }).code).toBe("UPSTREAM_SHAPE_MISMATCH");
    expect(spy).toHaveBeenCalledTimes(2); // 业务 1 次 + refresh 1 次：错位之下不重放
    const cookies = res.headers.getSetCookie();
    expect(cookies).toHaveLength(2);
    for (const c of cookies) expect(c).toContain("Max-Age=0");
  });

  it("1.5 刷新侧与签发侧共用同一份提取：上游把双令牌挪层也照常轮换 + 重放", async () => {
    const spy = stubFetch(async (url, init) => {
      if (url === `${BASE}/api/v1/auth/refresh`) return jsonRes({ data: { accessToken: "AT2", refreshToken: "RT2" } }, 200);
      expect(url).toBe(`${BASE}/api/v1/me`);
      if (bearerOf(init) === "Bearer DEAD") return jsonRes({ code: "TOKEN_INVALID", message: "Session expired." }, 401);
      expect(bearerOf(init)).toBe("Bearer AT2"); // 重放必须用新 at
      return jsonRes({ id: "u1", email: "a@b.c", createdAt: "2026-12-27T00:00:00.000Z" }, 200);
    });
    const res = await forward(
      makeReq("/api/bff/me", { cookie: "at=DEAD; rt=RT1" }),
      { path: "/api/v1/me", auth: true },
    );
    expect(res.status).toBe(200);
    expect(spy).toHaveBeenCalledTimes(3); // 业务 → refresh → 重放
    const cookies = res.headers.getSetCookie();
    expect(cookies).toHaveLength(2);
    expect(cookies[0]).toContain("at=AT2");
    expect(cookies[1]).toContain("rt=RT2");
  });

  it("1.3 上游按 4xx 拒绝但把令牌塞在下一层：错误语义原样透传，透传前照样剥离", async () => {
    stubFetch(async () => jsonRes({ code: "EMAIL_TAKEN", message: "Email is already registered.", data: { accessToken: "AT_SEED" } }, 409));
    const res = await forward(
      makeReq("/api/bff/auth/register", { method: "POST", body: "{}", headers: { "x-bff-client": "1" } }),
      { path: "/api/v1/auth/register", write: true, tokenIssue: true },
    );
    expect(res.status).toBe(409);
    const text = await res.text();
    expect(text).not.toContain("AT_SEED");
    expect(((JSON.parse(text) as { code: string }).code)).toBe("EMAIL_TAKEN");
    expect(res.headers.getSetCookie()).toHaveLength(0);
  });
});
