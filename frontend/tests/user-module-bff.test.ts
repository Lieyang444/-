// add-user-module R4：12 条 BFF 路由与后端 1:1 登记、写门与鉴权边界（stub upstream，不依赖后端进程）。
import { afterEach, describe, expect, it, vi } from "vitest";
import * as profile from "../src/app/api/bff/users/me/profile/route";
import * as userSearch from "../src/app/api/bff/users/search/route";
import * as notifications from "../src/app/api/bff/notifications/route";
import * as unreadCount from "../src/app/api/bff/notifications/unread-count/route";
import * as notifRead from "../src/app/api/bff/notifications/[id]/read/route";
import * as readAll from "../src/app/api/bff/notifications/read-all/route";
import * as conversations from "../src/app/api/bff/dm/conversations/route";
import * as messages from "../src/app/api/bff/dm/conversations/[id]/messages/route";
import * as convRead from "../src/app/api/bff/dm/conversations/[id]/read/route";

process.env.BACKEND_API_BASE = "http://backend.test";

function req(path: string, method = "GET", body?: string, headers: Record<string, string> = {}): Request {
  return new Request(`http://3002.test${path}`, {
    method,
    body,
    headers: { cookie: "at=stub-access", ...headers },
  });
}

const ctx = (id: string) => ({ params: Promise.resolve({ id }) });

function stub() {
  const spy = vi.fn(async (_input: string | URL | Request, _init?: RequestInit) =>
    new Response(JSON.stringify({ ok: true }), {
      status: 200, headers: { "content-type": "application/json" },
    }));
  vi.stubGlobal("fetch", spy);
  return spy;
}

afterEach(() => vi.unstubAllGlobals());

describe("add-user-module BFF 1:1 registration (S4.1)", () => {
  it("forwards all 12 endpoints with the exact backend path", async () => {
    const spy = stub();
    const cases: Array<[() => Promise<Response>, string, string]> = [
      [() => profile.GET(req("/api/bff/users/me/profile")), "/api/v1/users/me/profile", "GET"],
      [() => profile.PATCH(req("/api/bff/users/me/profile", "PATCH", "{}", { "x-bff-client": "1" })),
        "/api/v1/users/me/profile", "PATCH"],
      [() => userSearch.GET(req("/api/bff/users/search?q=a")), "/api/v1/users/search", "GET"],
      [() => notifications.GET(req("/api/bff/notifications")), "/api/v1/notifications", "GET"],
      [() => unreadCount.GET(req("/api/bff/notifications/unread-count")), "/api/v1/notifications/unread-count", "GET"],
      [() => notifRead.POST(req("/api/bff/notifications/n1/read", "POST", undefined, { "x-bff-client": "1" }), ctx("n1")),
        "/api/v1/notifications/n1/read", "POST"],
      [() => readAll.POST(req("/api/bff/notifications/read-all", "POST", undefined, { "x-bff-client": "1" })),
        "/api/v1/notifications/read-all", "POST"],
      [() => conversations.GET(req("/api/bff/dm/conversations")), "/api/v1/dm/conversations", "GET"],
      [() => conversations.POST(req("/api/bff/dm/conversations", "POST", "{}", { "x-bff-client": "1" })),
        "/api/v1/dm/conversations", "POST"],
      [() => messages.GET(req("/api/bff/dm/conversations/c1/messages"), ctx("c1")),
        "/api/v1/dm/conversations/c1/messages", "GET"],
      [() => messages.POST(req("/api/bff/dm/conversations/c1/messages", "POST", "{}", { "x-bff-client": "1" }), ctx("c1")),
        "/api/v1/dm/conversations/c1/messages", "POST"],
      [() => convRead.POST(req("/api/bff/dm/conversations/c1/read", "POST", undefined, { "x-bff-client": "1" }), ctx("c1")),
        "/api/v1/dm/conversations/c1/read", "POST"],
    ];
    for (const [call, expectedPath, method] of cases) {
      const res = await call();
      expect(res.status).toBe(200);
      const last = spy.mock.calls[spy.mock.calls.length - 1];
      expect(new URL(String(last[0])).pathname).toBe(expectedPath);
      expect((last[1] as RequestInit).method).toBe(method);
    }
    expect(spy).toHaveBeenCalledTimes(12);
  });

  it("rejects anonymous reads and writes missing x-bff-client", async () => {
    const spy = stub();
    const anon = await profile.GET(new Request("http://3002.test/api/bff/users/me/profile"));
    expect(anon.status).toBe(401);
    const noWriteHeader = await readAll.POST(req("/api/bff/notifications/read-all", "POST"));
    expect(noWriteHeader.status).toBe(403);
    expect(spy).not.toHaveBeenCalled();
  });
});
