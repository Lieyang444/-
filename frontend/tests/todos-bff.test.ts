// todo 五面的 BFF 登记测试（add-todo-list tasks 4.2）。登记内容就三件事：
//   auth:true —— Todo 全私有（spec §1），后端 SecurityConfig 没给 todo 任何 PERMIT_ALL；
//        BFF 侧游客在门口 401 AUTH_REQUIRED、不打后端（与 posts feed 的 auth:false 恰好相反，
//        那条是后端放行的公开读，这条不是）；
//   write:true —— POST/PATCH/DELETE 三写面缺 x-bff-client 头 → BFF 403 BFF_CLIENT_REQUIRED，
//        上游零调用；GET 两面不设写门；
//   路径拼接 —— 零尾段 /api/v1/todos；[id] 面 encodeURIComponent 后原样进上游路径，
//        查询串（status/limit/cursor）逐字符透传，游标不许经手重编码。
// forward 的通用语义（单飞刷新、Cookie 剥离、Retry-After 透传）由 tests/bff.test.ts 全局钉死，此处不重复。
import { afterEach, describe, expect, it, vi } from "vitest";
import { GET as listGET, POST as createPOST } from "../src/app/api/bff/todos/route";
import {
  DELETE as todoDELETE,
  GET as todoGET,
  PATCH as todoPATCH,
} from "../src/app/api/bff/todos/[id]/route";

const BASE = "http://backend.test";
process.env.BACKEND_API_BASE = BASE;

const ID = "0198e1c0-0000-7000-8000-000000000001";
const CURSOR = "dXNlcjECBXRvZG8BCjE3OTc3NjE0NzIzNDUwB3RvZG8tMQExODkzNDU2MDAwMDAw.9f-_QWxpYWJldA";

function req(
  path: string,
  init: { method?: string; cookie?: string; write?: boolean; body?: string } = {},
): Request {
  const headers = new Headers();
  if (init.cookie) headers.set("cookie", init.cookie);
  if (init.write) headers.set("x-bff-client", "1");
  if (init.body != null) headers.set("content-type", "application/json");
  return new Request(`http://3002.test/api/bff${path}`, {
    method: init.method ?? "GET",
    headers,
    body: init.body,
  });
}

const ctx = (id: string) => ({ params: Promise.resolve({ id }) });

function stubFetch(impl: (url: string, init?: RequestInit) => Promise<Response>) {
  const spy = vi.fn(async (input: string | URL | Request, init?: RequestInit) =>
    impl(String(input), init),
  );
  vi.stubGlobal("fetch", spy);
  return spy;
}
afterEach(() => vi.unstubAllGlobals());

const PAGE = { code: "OK", message: "success", data: { items: [], nextCursor: null } };

describe("GET /api/bff/todos（列表读面）", () => {
  it("游客：BFF 门口 401 AUTH_REQUIRED，上游零调用（auth:true，后端无放行）", async () => {
    const spy = stubFetch(async () => new Response(null, { status: 500 }));
    const res = await listGET(req("/todos"));
    expect(res.status).toBe(401);
    expect((await res.json()).code).toBe("AUTH_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("有 at：零尾段上游 + Bearer + 查询串逐字符透传（含游标）", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/todos?status=active&limit=5&cursor=${CURSOR}`);
      expect(new Headers(init?.headers).get("authorization")).toBe("Bearer at-token");
      return new Response(JSON.stringify(PAGE), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    });
    const res = await listGET(req(`/todos?status=active&limit=5&cursor=${CURSOR}`, { cookie: "at=at-token" }));
    expect(res.status).toBe(200);
    expect(spy).toHaveBeenCalledTimes(1);
  });
});

describe("POST /api/bff/todos（写门 + 透传）", () => {
  it("缺 x-bff-client → 403 BFF_CLIENT_REQUIRED，上游零调用", async () => {
    const spy = stubFetch(async () => new Response(null, { status: 500 }));
    const res = await createPOST(req("/todos", { method: "POST", cookie: "at=at-token", body: `{"title":"x"}` }));
    expect(res.status).toBe(403);
    expect((await res.json()).code).toBe("BFF_CLIENT_REQUIRED");
    expect(spy).not.toHaveBeenCalled();
  });

  it("带头：201 与封套原样透传，上游带 x-bff-client:1 与 Bearer，body 原样", async () => {
    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/todos`);
      const h = new Headers(init?.headers);
      expect(h.get("x-bff-client")).toBe("1");
      expect(h.get("authorization")).toBe("Bearer at-token");
      // engagement-bff.test.ts:157 同法：forward 把请求体读成 ArrayBuffer 再上游，断言先解码
      expect(new TextDecoder().decode(init?.body as ArrayBuffer)).toBe(`{"title":"x"}`);
      return new Response(JSON.stringify({ code: "OK", message: "success", data: { id: ID } }), {
        status: 201,
        headers: { "content-type": "application/json" },
      });
    });
    const res = await createPOST(
      req("/todos", { method: "POST", cookie: "at=at-token", write: true, body: `{"title":"x"}` }),
    );
    expect(res.status).toBe(201);
    expect(spy).toHaveBeenCalledTimes(1);
  });
});

describe("/api/bff/todos/[id] 三面", () => {
  it("GET：id 原样进上游路径，封套透传", async () => {
    const spy = stubFetch(async (url) => {
      expect(url).toBe(`${BASE}/api/v1/todos/${ID}`);
      return new Response(JSON.stringify({ code: "OK", message: "success", data: {} }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    });
    const res = await todoGET(req(`/todos/${ID}`, { cookie: "at=at-token" }), ctx(ID));
    expect(res.status).toBe(200);
    expect(spy).toHaveBeenCalledTimes(1);
  });

  it("PATCH：写门在前（缺头 403 零上游）；带头则方法与 body 原样", async () => {
    const denied = await todoPATCH(
      req(`/todos/${ID}`, { method: "PATCH", cookie: "at=at-token", body: `{"done":true,"version":0}` }),
      ctx(ID),
    );
    expect(denied.status).toBe(403);

    const spy = stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/todos/${ID}`);
      expect(init?.method).toBe("PATCH");
      expect(new TextDecoder().decode(init?.body as ArrayBuffer)).toBe(`{"done":true,"version":0}`);
      return new Response(JSON.stringify({ code: "OK", message: "success", data: {} }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    });
    const ok = await todoPATCH(
      req(`/todos/${ID}`, { method: "PATCH", cookie: "at=at-token", write: true, body: `{"done":true,"version":0}` }),
      ctx(ID),
    );
    expect(ok.status).toBe(200);
    expect(spy).toHaveBeenCalledTimes(1);
  });

  it("DELETE：204 空体原样回（不合成 body、不降状态）", async () => {
    stubFetch(async (url, init) => {
      expect(url).toBe(`${BASE}/api/v1/todos/${ID}`);
      expect(init?.method).toBe("DELETE");
      return new Response(null, { status: 204 });
    });
    const res = await todoDELETE(req(`/todos/${ID}`, { method: "DELETE", cookie: "at=at-token", write: true }), ctx(ID));
    expect(res.status).toBe(204);
    expect(await res.text()).toBe("");
  });

  it("404 语义透传：后端 TODO_NOT_FOUND 的 status+code 原样出 BFF", async () => {
    stubFetch(async () =>
      new Response(JSON.stringify({ code: "TODO_NOT_FOUND", message: "Todo not found." }), {
        status: 404,
        headers: { "content-type": "application/json" },
      }),
    );
    const res = await todoGET(req(`/todos/${ID}`, { cookie: "at=at-token" }), ctx(ID));
    expect(res.status).toBe(404);
    expect((await res.json()).code).toBe("TODO_NOT_FOUND");
  });
});
