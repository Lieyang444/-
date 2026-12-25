// 浏览器侧写门口径测试（specs/bff-credentials「BFF 写门」的客户端对偶）。
// 门的判定是**方法**，不是"有没有 body"。曾经的实现按 body 挂头，于是无 body 的 POST
// （logout 正是这个形状）不带 x-bff-client → BFF 直接 403、不清 Cookie，而调用方把
// 这次失败当成功清掉了本地状态 = 假登出（add-auth-pages WT-AUTH-08 活体实测：
// 点"退出登录"后 /api/bff/auth/me 仍 200）。这条口径必须由单测钉住，不能只靠 E2E 兜。
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { apiFetch } from "../src/lib/api";

interface Call {
  url: string;
  init: RequestInit;
}

let calls: Call[] = [];

beforeEach(() => {
  calls = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string | URL, init: RequestInit = {}) => {
      calls.push({ url: String(url), init });
      return new Response(JSON.stringify({ ok: true }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    }),
  );
});

afterEach(() => {
  vi.unstubAllGlobals();
});

const headersOf = (i: number) => new Headers(calls[i].init.headers);

describe("apiFetch 的 x-bff-client 写门头", () => {
  it("无 body 的 POST 也带写门头（logout 的形状）", async () => {
    await apiFetch("/auth/logout", { method: "POST" });
    expect(calls[0].url).toBe("/api/bff/auth/logout");
    expect(headersOf(0).get("x-bff-client")).toBe("1");
    expect(headersOf(0).has("content-type")).toBe(false); // 没 body 就别声明 content-type
  });

  it("带 body 的 POST 带头且默认 JSON content-type", async () => {
    await apiFetch("/auth/login", { method: "POST", body: JSON.stringify({ email: "a@b.c" }) });
    const h = headersOf(0);
    expect(h.get("x-bff-client")).toBe("1");
    expect(h.get("content-type")).toBe("application/json");
  });

  it("FormData body 不声明 content-type（留给 fetch 设 boundary）但照样带头", async () => {
    await apiFetch("/ask/images", { method: "POST", body: new FormData() });
    const h = headersOf(0);
    expect(h.get("x-bff-client")).toBe("1");
    expect(h.has("content-type")).toBe(false);
  });

  it("安全方法不带写门头", async () => {
    await apiFetch("/auth/me");
    await apiFetch("/users/me/trip-profile", { method: "GET" });
    await apiFetch("/health", { method: "HEAD" });
    for (const i of [0, 1, 2]) expect(headersOf(i).has("x-bff-client")).toBe(false);
  });

  it("方法大小写不敏感：post 也算写", async () => {
    await apiFetch("/auth/logout", { method: "post" });
    expect(headersOf(0).get("x-bff-client")).toBe("1");
  });

  it("PATCH/DELETE 同样过门", async () => {
    await apiFetch("/users/me/trip-profile", { method: "PATCH", body: "{}" });
    await apiFetch("/chat/sessions/1", { method: "DELETE" });
    expect(headersOf(0).get("x-bff-client")).toBe("1");
    expect(headersOf(1).get("x-bff-client")).toBe("1");
  });
});
