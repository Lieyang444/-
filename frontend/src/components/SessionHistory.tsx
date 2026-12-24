"use client";
// 会话历史侧栏（qa tasks 3.3）：cursor 分页"加载更多" + 行内改名（PATCH）。
// refreshToken 变化 = 重拉第一页（新会话产生/回答收尾后标题序可能变化）。
import { useEffect, useState } from "react";
import { ApiError } from "../lib/api";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { listSessions, renameSession, type SessionSummary } from "../lib/chat";
import { errCopyKey } from "../lib/session";

interface Props {
  activeId: string | null;
  onSelect: (id: string | null) => void;
  refreshToken: number;
}

export function SessionHistory({ activeId, onSelect, refreshToken }: Props) {
  const [locale] = useState(detectLocale);
  const [items, setItems] = useState<SessionSummary[] | null>(null);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [renamingId, setRenamingId] = useState<string | null>(null);
  const [renameVal, setRenameVal] = useState("");

  const tt = (key: CopyKey) => t(key, undefined, locale);

  useEffect(() => {
    let alive = true;
    setErrorKey(null);
    listSessions()
      .then((p) => {
        if (!alive) return;
        setItems(p.items);
        setNextCursor(p.nextCursor ?? null);
      })
      .catch((e) => alive && setErrorKey(e instanceof ApiError ? errCopyKey(e.code) : "auth.err.generic"));
    return () => {
      alive = false;
    };
  }, [refreshToken]);

  async function loadMore() {
    if (!nextCursor || busy) return;
    setBusy(true);
    setErrorKey(null);
    try {
      const p = await listSessions(nextCursor);
      setItems((prev) => [...(prev ?? []), ...p.items]);
      setNextCursor(p.nextCursor ?? null);
    } catch (e) {
      setErrorKey(e instanceof ApiError ? errCopyKey(e.code) : "auth.err.generic");
    } finally {
      setBusy(false);
    }
  }

  async function saveRename(id: string) {
    const title = renameVal.trim();
    if (!title) return;
    setBusy(true);
    setErrorKey(null);
    try {
      const r = await renameSession(id, title);
      setItems((prev) => (prev ?? []).map((s) => (s.id === id ? { ...s, title: r.title } : s)));
      setRenamingId(null);
    } catch (e) {
      setErrorKey(e instanceof ApiError ? errCopyKey(e.code) : "auth.err.generic");
    } finally {
      setBusy(false);
    }
  }

  return (
    <nav aria-label={tt("ask.history.title")} style={{ display: "grid", gap: 6, fontSize: 14 }}>
      <h2 style={{ fontSize: 14, margin: 0 }}>{tt("ask.history.title")}</h2>
      <button type="button" onClick={() => onSelect(null)} style={{ justifySelf: "start" }}>
        {tt("ask.history.new")}
      </button>
      {items === null ? <p style={{ margin: 0 }}>…</p> : null}
      {items?.length === 0 ? <p style={{ margin: 0 }}>{tt("ask.history.empty")}</p> : null}
      {(items ?? []).map((s) => (
        <div key={s.id} style={{ display: "flex", gap: 6, alignItems: "center" }}>
          {renamingId === s.id ? (
            <>
              <input
                value={renameVal}
                maxLength={80}
                onChange={(ev) => setRenameVal(ev.target.value)}
                style={{ flex: 1, minWidth: 0 }}
              />
              <button type="button" disabled={busy} onClick={() => saveRename(s.id)}>
                {tt("ask.history.renameSave")}
              </button>
            </>
          ) : (
            <>
              <button
                type="button"
                onClick={() => onSelect(s.id)}
                aria-current={activeId === s.id ? "true" : undefined}
                style={{
                  flex: 1,
                  minWidth: 0,
                  textAlign: "left",
                  overflow: "hidden",
                  textOverflow: "ellipsis",
                  whiteSpace: "nowrap",
                  fontWeight: activeId === s.id ? 700 : 400,
                }}
              >
                {s.title?.trim() || tt("ask.history.untitled")}
              </button>
              <button
                type="button"
                onClick={() => {
                  setRenamingId(s.id);
                  setRenameVal(s.title ?? "");
                }}
                style={{ fontSize: 12 }}
              >
                {tt("ask.history.rename")}
              </button>
            </>
          )}
        </div>
      ))}
      {nextCursor ? (
        <button type="button" disabled={busy} onClick={loadMore} style={{ justifySelf: "start" }}>
          {tt("ask.history.loadMore")}
        </button>
      ) : null}
      {errorKey ? (
        <p role="alert" style={{ color: "#b3261e", margin: 0 }}>
          {tt(errorKey)}
        </p>
      ) : null}
    </nav>
  );
}
