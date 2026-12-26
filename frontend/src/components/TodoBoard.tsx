"use client";
// /todos 的客户端岛（add-todo-list tasks 4.3，PostEngagement/CommentSection 判例同法）。
// 三条口径：
// 1) 会话先行：todo 全私有，游客岛内不发列表请求（auth:true 的 BFF 门口 401 只会白吃一枪），
//    直接给"去登录"引导；登录回跳 /todos（loginHrefForTodos）。
// 2) 无乐观更新：toggle/删除点了就等——Todo 是私有面，没有并发观众，闪一下换不来任何体验，
//    换来的是 409 回滚动画这种级别的复杂度。VERSION_CONFLICT 时重取该行并以文案告知。
// 3) 删除 404 静默（todoDeleteIsGone）：同账号多标签页删同一条，后到的 404 视同达成，不报红。
// 埋点只在服务端确认后触发（R11 同律）：todo_create/todo_toggle/todo_delete 都不预打。
import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { ApiError } from "../lib/api";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { fetchMe, type Me } from "../lib/session";
import {
  createTodo,
  deleteTodo,
  fetchTodo,
  fetchTodos,
  loginHrefForTodos,
  patchTodo,
  todoDeleteIsGone,
  todoErrKey,
  type TodoStatus,
  type TodoView,
} from "../lib/todos";
import { track } from "../lib/track";

const keyOf = (err: unknown): CopyKey =>
  err instanceof ApiError ? todoErrKey(err.code) : "todo.err.generic";

export function TodoBoard() {
  const [locale] = useState(detectLocale);
  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);
  const [me, setMe] = useState<Me | null>(null);
  const [ready, setReady] = useState(false);
  // null = 首屏不发 status 参数（缺省裁决权在后端）；点"全部"是显式 status=all，两态语义不同但结果同集
  const [status, setStatus] = useState<TodoStatus | null>(null);
  const [items, setItems] = useState<TodoView[]>([]);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [adding, setAdding] = useState(false);
  const [draft, setDraft] = useState("");
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);

  useEffect(() => {
    void (async () => {
      try {
        setMe(await fetchMe()); // 401 全家 → null（匿名语义收在 session.ts）
      } catch {
        setMe(null);
      } finally {
        setReady(true);
      }
    })();
  }, []);

  const load = useCallback(async (st: TodoStatus | null) => {
    setLoading(true);
    setErrorKey(null);
    try {
      const page = await fetchTodos({ status: st });
      setItems(page.items);
      setNextCursor(page.nextCursor);
    } catch (err) {
      setErrorKey(keyOf(err));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (me) void load(status);
  }, [me, status, load]);

  async function loadMore() {
    if (!nextCursor || loading) return;
    setLoading(true);
    setErrorKey(null);
    try {
      const page = await fetchTodos({ status, cursor: nextCursor });
      setItems((xs) => [...xs, ...page.items]); // 游标快照一致，追加不去重（与 posts feed 同口径）
      setNextCursor(page.nextCursor);
    } catch (err) {
      setErrorKey(keyOf(err));
    } finally {
      setLoading(false);
    }
  }

  async function add() {
    const title = draft.trim();
    if (!title || adding) return;
    setAdding(true);
    setErrorKey(null);
    try {
      const created = await createTodo({ title });
      setItems((xs) => [created, ...xs]); // 服务端序 createdAt DESC → 新行在最前
      setDraft("");
      track("todo_create");
    } catch (err) {
      setErrorKey(keyOf(err));
    } finally {
      setAdding(false);
    }
  }

  async function toggle(todo: TodoView) {
    setErrorKey(null);
    try {
      const updated = await patchTodo(todo.id, { done: !todo.done, version: todo.version });
      setItems((xs) => xs.map((x) => (x.id === updated.id ? updated : x)));
      track("todo_toggle", { done: updated.done });
    } catch (err) {
      if (err instanceof ApiError && err.code === "VERSION_CONFLICT") {
        try {
          const fresh = await fetchTodo(todo.id); // 以服务端为准刷新该行
          setItems((xs) => xs.map((x) => (x.id === fresh.id ? fresh : x)));
        } catch {
          /* 刷新失败不叠加第二条错误：下面已有 VERSION_CONFLICT 文案 */
        }
      }
      setErrorKey(keyOf(err));
    }
  }

  async function remove(todo: TodoView) {
    setErrorKey(null);
    try {
      await deleteTodo(todo.id);
      setItems((xs) => xs.filter((x) => x.id !== todo.id));
      track("todo_delete");
    } catch (err) {
      if (todoDeleteIsGone(err)) {
        setItems((xs) => xs.filter((x) => x.id !== todo.id)); // 并发已删 = 想要的结果已成立
        return;
      }
      setErrorKey(keyOf(err));
    }
  }

  if (!ready) return <main style={{ maxWidth: 640, margin: "0 auto", padding: 16 }} />;

  if (!me) {
    return (
      <main style={{ maxWidth: 640, margin: "0 auto", padding: 16 }}>
        <h1>{tt("todo.title")}</h1>
        <p>{tt("todo.signedOutPrompt")}</p>
        <Link href={loginHrefForTodos}>{tt("todo.signInCta")}</Link>
      </main>
    );
  }

  return (
    <main style={{ maxWidth: 640, margin: "0 auto", padding: 16 }}>
      <h1>{tt("todo.title")}</h1>
      <p style={{ display: "flex", gap: 8 }}>
        {(["all", "active", "done"] as const).map((s) => (
          <button
            key={s}
            type="button"
            onClick={() => setStatus(s)}
            style={{ fontWeight: status === s ? 700 : 400 }}
          >
            {tt(s === "all" ? "todo.filterAll" : s === "active" ? "todo.filterActive" : "todo.filterDone")}
          </button>
        ))}
      </p>
      <p style={{ display: "flex", gap: 8 }}>
        <input
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter") void add();
          }}
          placeholder={tt("todo.newPlaceholder")}
          style={{ flex: 1 }}
          maxLength={200}
        />
        <button type="button" onClick={() => void add()} disabled={adding}>
          {adding ? tt("todo.adding") : tt("todo.add")}
        </button>
      </p>
      {errorKey ? <p role="alert">{tt(errorKey)}</p> : null}
      <ul style={{ listStyle: "none", padding: 0 }}>
        {items.map((todo) => (
          <li key={todo.id} style={{ display: "flex", alignItems: "center", gap: 8, padding: "4px 0" }}>
            <input type="checkbox" checked={todo.done} onChange={() => void toggle(todo)} />
            <span style={{ textDecoration: todo.done ? "line-through" : "none", flex: 1 }}>
              {todo.title}
            </span>
            <button type="button" onClick={() => void remove(todo)}>
              {tt("todo.delete")}
            </button>
          </li>
        ))}
      </ul>
      {!loading && items.length === 0 ? <p>{tt("todo.empty")}</p> : null}
      {nextCursor ? (
        <button type="button" onClick={() => void loadMore()} disabled={loading}>
          {tt("todo.loadMore")}
        </button>
      ) : null}
    </main>
  );
}
