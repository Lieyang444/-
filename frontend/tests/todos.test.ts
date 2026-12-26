// lib/todos.ts 的钉（add-todo-list tasks 4.1，node 环境无 jsdom：能进门禁的都是纯函数与 fetch 桩）。
// 三条不显然的口径：
//   缺省项不发 —— status/limit/cursor 缺省时查询串里不许出现空参数（缺省裁决权在后端，
//     发一个 status= 空串是替后端做了一半裁决，两边各一套语义就是这么来的）；
//   游标逐字符原样 —— 与 posts feed 同理，HMAC 串经手重编码一次就当场作废；
//   删除 404 静默 —— todoDeleteIsGone 是"并发已删"的 UI 判据（toggle/删除撞上 404 视同达成，
//     spec：404 三面同构，前端只消费 code，不解析 message，A1）。
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "../src/lib/api";
import {
  createTodo,
  deleteTodo,
  fetchTodo,
  fetchTodos,
  patchTodo,
  todoDeleteIsGone,
  todoErrKey,
  todosListQuery,
  TODOS_PATH,
  todoPath,
} from "../src/lib/todos";

const CURSOR = "dXNlcjECBXRvZG8BCjE3OTc3NjE0NzIzNDUwCTXBvc3QtMQExODkzNDU2MDAwMDAw.9f-_QWxpYWJldA";

const TODO = {
  id: "0198e1c0-0000-7000-8000-000000000001",
  title: "Buy hotpot groceries",
  notes: "soup base x2",
  done: false,
  version: 0,
  createdAt: "2026-12-26T10:00:00.000Z",
  updatedAt: "2026-12-26T10:00:00.000Z",
};

describe("todosListQuery（缺省项不发的查询串纯函数）", () => {
  it("空入参 → 空串（首屏交给后端默认 all/20）", () => {
    expect(todosListQuery()).toBe("");
    expect(todosListQuery({})).toBe("");
  });

  it("只出现给到的参数；status=all 也是显式过滤，照发", () => {
    expect(todosListQuery({ status: "active" })).toBe("?status=active");
    expect(todosListQuery({ limit: 50 })).toBe("?limit=50");
    expect(todosListQuery({ status: "all", limit: 100 })).toBe("?status=all&limit=100");
  });

  it("cursor 逐字符原样（base64url 的 - _ 与分隔符 . 都不被改写）", () => {
    expect(todosListQuery({ cursor: CURSOR, status: "done" })).toBe(`?status=done&cursor=${CURSOR}`);
  });

  it("拼位确定 status→limit→cursor", () => {
    expect(todosListQuery({ cursor: CURSOR, limit: 5, status: "active" })).toBe(
      `?status=active&limit=5&cursor=${CURSOR}`,
    );
  });
});

describe("路径出口", () => {
  it("todoPath 逐段 encodeURIComponent", () => {
    expect(TODOS_PATH).toBe("/todos");
    expect(todoPath("0198e1c0-0000-7000-8000-000000000001")).toBe(
      "/todos/0198e1c0-0000-7000-8000-000000000001",
    );
  });
});

let calls: { url: string; init: RequestInit }[];
function stubFetch(body: unknown, status = 200) {
  calls = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string | URL, init: RequestInit = {}) => {
      calls.push({ url: String(url), init });
      return new Response(status === 204 ? null : JSON.stringify(body), {
        status,
        headers: { "content-type": "application/json" },
      });
    }),
  );
}
afterEach(() => vi.unstubAllGlobals());

describe("四个操作的 I/O 面（apiFetch 前缀 + 封套拆解 + 方法语义）", () => {
  it("fetchTodos：GET /api/bff/todos?<query>，拆封套取 data 两键", async () => {
    stubFetch({ code: "OK", message: "success", data: { items: [TODO], nextCursor: CURSOR } });
    const page = await fetchTodos({ status: "active", limit: 10 });
    expect(calls[0].url).toBe(`/api/bff/todos?status=active&limit=10`);
    expect(calls[0].init.method ?? "GET").toBe("GET");
    expect(page).toEqual({ items: [TODO], nextCursor: CURSOR });
  });

  it("fetchTodos：到底 nextCursor=null 是值不是缺键", async () => {
    stubFetch({ code: "OK", message: "success", data: { items: [], nextCursor: null } });
    const page = await fetchTodos();
    expect(calls[0].url).toBe("/api/bff/todos");
    expect(page.nextCursor).toBeNull();
  });

  it("createTodo：POST body 恰 {title}（notes 缺省不发键），带写门头", async () => {
    stubFetch({ code: "OK", message: "success", data: TODO }, 201);
    const out = await createTodo({ title: TODO.title });
    expect(calls[0].url).toBe("/api/bff/todos");
    expect(calls[0].init.method).toBe("POST");
    expect(JSON.parse(String(calls[0].init.body))).toEqual({ title: TODO.title });
    expect(new Headers(calls[0].init.headers).get("x-bff-client")).toBe("1");
    expect(out).toEqual(TODO);
  });

  it("createTodo：notes:null 原样进 body（null=清空是契约）", async () => {
    stubFetch({ code: "OK", message: "success", data: TODO }, 201);
    await createTodo({ title: TODO.title, notes: null });
    expect(JSON.parse(String(calls[0].init.body))).toEqual({ title: TODO.title, notes: null });
  });

  it("fetchTodo：GET /api/bff/todos/<id>", async () => {
    stubFetch({ code: "OK", message: "success", data: TODO });
    await fetchTodo(TODO.id);
    expect(calls[0].url).toBe(`/api/bff/todos/${TODO.id}`);
  });

  it("patchTodo：PATCH body 必含 version；未交字段不发键", async () => {
    stubFetch({ code: "OK", message: "success", data: { ...TODO, done: true, version: 1 } });
    const out = await patchTodo(TODO.id, { done: true, version: 0 });
    expect(calls[0].url).toBe(`/api/bff/todos/${TODO.id}`);
    expect(calls[0].init.method).toBe("PATCH");
    expect(JSON.parse(String(calls[0].init.body))).toEqual({ done: true, version: 0 });
    expect(out.version).toBe(1);
  });

  it("deleteTodo：204 空体 → resolve；请求带写门头", async () => {
    stubFetch(null, 204);
    await expect(deleteTodo(TODO.id)).resolves.toBeUndefined();
    expect(calls[0].url).toBe(`/api/bff/todos/${TODO.id}`);
    expect(calls[0].init.method).toBe("DELETE");
    expect(new Headers(calls[0].init.headers).get("x-bff-client")).toBe("1");
  });

  it("非 OK 封套 / 非 2xx 以 ApiError 原样上抛（协议违规不吞，A1）", async () => {
    stubFetch({ code: "QUOTA_EXCEEDED", message: "quota" }, 409);
    await expect(createTodo({ title: "x" })).rejects.toMatchObject({ status: 409, code: "QUOTA_EXCEEDED" });
  });
});

describe("todoDeleteIsGone（删除面 404 静默契约的判据）", () => {
  it("404 + TODO_NOT_FOUND → true（并发已删视同达成）", () => {
    expect(todoDeleteIsGone(new ApiError(404, { code: "TODO_NOT_FOUND", message: "x" }))).toBe(true);
  });
  it("其余一律 false：401 是会话问题、409 是别的写者、裸 Error 不是协议错误", () => {
    expect(todoDeleteIsGone(new ApiError(401, { code: "AUTH_REQUIRED", message: "x" }))).toBe(false);
    expect(todoDeleteIsGone(new ApiError(404, { code: "OTHER", message: "x" }))).toBe(false);
    expect(todoDeleteIsGone(new Error("boom"))).toBe(false);
    expect(todoDeleteIsGone(null)).toBe(false);
  });
});

describe("todoErrKey（code→文案键，A1：永不解析 message）", () => {
  it("todo 七新码各有专属键（error-codes.md 登记过的前端分支）", () => {
    expect(todoErrKey("INVALID_TODO_ID")).toBe("todo.err.INVALID_TODO_ID");
    expect(todoErrKey("TODO_NOT_FOUND")).toBe("todo.err.TODO_NOT_FOUND");
    expect(todoErrKey("VERSION_CONFLICT")).toBe("todo.err.VERSION_CONFLICT");
    expect(todoErrKey("NO_UPDATES")).toBe("todo.err.NO_UPDATES");
    expect(todoErrKey("IMMUTABLE_FIELD")).toBe("todo.err.IMMUTABLE_FIELD");
    expect(todoErrKey("INVALID_CURSOR")).toBe("todo.err.INVALID_CURSOR");
    expect(todoErrKey("QUOTA_EXCEEDED")).toBe("todo.err.QUOTA_EXCEEDED");
  });
  it("未登记 code 回落 generic（键必须真实存在于词典，copy.test 的双语对齐门管着）", () => {
    expect(todoErrKey("SOMETHING_NEW")).toBe("todo.err.generic");
  });
});
