// todo 模块浏览器侧唯一逻辑层（add-todo-list tasks 4.1）。
// 形状事实源 = 后端 TodoView 七键 / 列表容器两键（ResponseShapeWhitelistTest 同表钉死）；
// 这里只声明，不校验也不"顺手 trim"——校验裁决全在后端（VALIDATION 全量收集），前端复制规则就是第二套语义。
// 封套拆解复用 posts.ts 的 parseResponse（收口一处，engagement.ts 同法）；A1：错误只认 code→key，永不解析 message。
import { apiFetch, ApiError } from "./api";
import type { CopyKey } from "./copy/en";
import { en } from "./copy/en";
import { parseResponse } from "./posts";

export interface TodoView {
  id: string;
  title: string;
  notes: string | null;
  done: boolean;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface TodoPage {
  items: TodoView[];
  /** 到底为 null（值是契约，缺键不是）；客户端据此决定还要不要"加载更多"。 */
  nextCursor: string | null;
}

export type TodoStatus = "all" | "active" | "done";

/** 路由契约唯一出口（页面/测试共用，防拼串漂移；posts.ts 同法）。 */
export const TODOS_PATH = "/todos";
export const todoPath = (id: string): string => `/todos/${encodeURIComponent(id)}`;

/** 游客写入口统一跳这里（PostEngagement needAuth 判例同法）。 */
export const loginHrefForTodos = "/login?next=%2Ftodos";

/**
 * 列表查询串（纯函数）：缺省项一律不发——status 缺省=all、limit 缺省=20 的裁决权在后端，
 * 发一个空参数等于替后端做了一半裁决。cursor 逐字符原样（HMAC 串重编码一次即作废，posts feed 同理）。
 * 拼位确定 status→limit→cursor，测试与页面共用这一份。
 */
export function todosListQuery(
  q: { status?: TodoStatus | null; limit?: number | null; cursor?: string | null } = {},
): string {
  const params = new URLSearchParams();
  if (q.status) params.set("status", q.status);
  if (q.limit != null) params.set("limit", String(q.limit));
  if (q.cursor) params.set("cursor", q.cursor);
  const search = params.toString();
  return search ? `?${search}` : "";
}

export async function fetchTodos(
  q: { status?: TodoStatus | null; limit?: number | null; cursor?: string | null } = {},
): Promise<TodoPage> {
  return parseResponse<TodoPage>(await apiFetch<unknown>(TODOS_PATH + todosListQuery(q)));
}

export async function fetchTodo(id: string): Promise<TodoView> {
  return parseResponse<TodoView>(await apiFetch<unknown>(todoPath(id)));
}

/** notes 缺省（undefined）不发键；显式 null 原样发（null=清空是契约）。 */
export async function createTodo(input: { title: string; notes?: string | null }): Promise<TodoView> {
  const body: Record<string, unknown> = { title: input.title };
  if (input.notes !== undefined) body.notes = input.notes;
  return parseResponse<TodoView>(
    await apiFetch<unknown>(TODOS_PATH, { method: "POST", body: JSON.stringify(body) }),
  );
}

/** PATCH 必带 version（乐观锁）；未交字段不发键（部分更新不串改他字段）。 */
export async function patchTodo(
  id: string,
  patch: { title?: string; notes?: string | null; done?: boolean; version: number },
): Promise<TodoView> {
  const body: Record<string, unknown> = {};
  if (patch.title !== undefined) body.title = patch.title;
  if (patch.notes !== undefined) body.notes = patch.notes;
  if (patch.done !== undefined) body.done = patch.done;
  body.version = patch.version;
  return parseResponse<TodoView>(
    await apiFetch<unknown>(todoPath(id), { method: "PATCH", body: JSON.stringify(body) }),
  );
}

/** 204 空体 → resolve undefined；其余状态（含 404）以 ApiError 上抛，处置交调用方。 */
export async function deleteTodo(id: string): Promise<void> {
  await apiFetch<unknown>(todoPath(id), { method: "DELETE" });
}

/**
 * 删除/收尾时"404 视同达成"的判据（spec：TODO_NOT_FOUND 三面逐字节同构，code 是唯一分支）。
 * 两个客户端同屏删同一条，后到的那个不该看见红色报错——它想要的结果已经成立了。
 */
export function todoDeleteIsGone(err: unknown): boolean {
  return err instanceof ApiError && err.status === 404 && err.code === "TODO_NOT_FOUND";
}

/** code→文案键 `todo.err.<code>`（session.ts errCopyKey 同法）；未登记 code 回落 generic。 */
export function todoErrKey(code: string): CopyKey {
  const key = `todo.err.${code}`;
  return key in en ? (key as CopyKey) : "todo.err.generic";
}
