"use client";
// 会话历史侧栏（qa tasks 3.3 + upgrade-ai-chat-window 2.1/2.5/3.4）：
// cursor 分页"加载更多" + 行内改名（PATCH）+ 行内删除（DELETE，二次确认）。
// refreshToken 变化 = 重拉第一页（新会话产生/回答收尾后标题序可能变化）。
// 样式全部走 AskChat.module.css（2.5：与聊天窗同模块，零内联 style）。
import { useEffect, useState } from "react";
import { ApiError } from "../lib/api";
import { deleteSession, listSessions, renameSession, type SessionSummary } from "../lib/chat";
import { detectLocale, FALLBACK, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey } from "../lib/session";
import styles from "./AskChat.module.css";

interface Props {
  activeId: string | null;
  onSelect: (id: string | null) => void;
  /** 删除成功后回报：父组件据此判断"删的是当前会话"→ 清 ?session 回新会话。 */
  onDeleted: (id: string) => void;
  refreshToken: number;
}

export function SessionHistory({ activeId, onSelect, onDeleted, refreshToken }: Props) {
  // A1 水合纪律：首帧恒 FALLBACK（与 SSR 文本一致），挂载后才升级浏览器语言
  const [locale, setLocale] = useState(FALLBACK);
  const [items, setItems] = useState<SessionSummary[] | null>(null);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [renamingId, setRenamingId] = useState<string | null>(null);
  const [renameVal, setRenameVal] = useState("");
  const [confirmId, setConfirmId] = useState<string | null>(null);

  const tt = (key: CopyKey) => t(key, undefined, locale);

  useEffect(() => {
    setLocale(detectLocale());
  }, []);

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

  /** S2.7：204 即成功；404（他人已删/已不存在）按"本地也不该有"处理，同一路径收尾。 */
  async function remove(id: string) {
    setBusy(true);
    setErrorKey(null);
    try {
      await deleteSession(id);
      setItems((prev) => (prev ?? []).filter((s) => s.id !== id));
    } catch (e) {
      const gone = e instanceof ApiError && e.code === "SESSION_NOT_FOUND";
      if (gone) setItems((prev) => (prev ?? []).filter((s) => s.id !== id));
      else setErrorKey("ask.history.deleteFailed");
    } finally {
      setBusy(false);
      setConfirmId(null);
    }
    onDeleted(id);
  }

  return (
    <nav aria-label={tt("ask.history.title")} className={styles.sidebar}>
      <h2 className={styles.sideTitle}>{tt("ask.history.title")}</h2>
      <ul className={styles.sideList}>
        <li>
          <button type="button" className={styles.ghost} onClick={() => onSelect(null)}>
            {tt("ask.history.new")}
          </button>
        </li>
        {(items ?? []).map((s) => (
          <li key={s.id}>
            {renamingId === s.id ? (
              <div className={styles.sideRow}>
                <input
                  className={styles.renameInput}
                  value={renameVal}
                  maxLength={80}
                  onChange={(ev) => setRenameVal(ev.target.value)}
                />
                <button type="button" className={styles.ghost} disabled={busy} onClick={() => saveRename(s.id)}>
                  {tt("ask.history.renameSave")}
                </button>
              </div>
            ) : confirmId === s.id ? (
              <div className={styles.confirmBox}>
                <span>{tt("ask.history.deleteConfirm")}</span>
                <span className={styles.confirmRow}>
                  <button type="button" className={`${styles.ghost} ${styles.danger}`} disabled={busy} onClick={() => remove(s.id)}>
                    {tt("ask.history.delete")}
                  </button>
                  <button type="button" className={styles.ghost} disabled={busy} onClick={() => setConfirmId(null)}>
                    {tt("engagement.cancel")}
                  </button>
                </span>
              </div>
            ) : (
              <div className={styles.sideRow}>
                <button
                  type="button"
                  className={`${styles.sideItem} ${activeId === s.id ? styles.sideItemActive : ""}`}
                  onClick={() => onSelect(s.id)}
                  aria-current={activeId === s.id ? "true" : undefined}
                >
                  {s.title?.trim() || tt("ask.history.untitled")}
                </button>
                <button
                  type="button"
                  className={styles.ghost}
                  onClick={() => {
                    setRenamingId(s.id);
                    setRenameVal(s.title ?? "");
                  }}
                >
                  {tt("ask.history.rename")}
                </button>
                <button type="button" className={`${styles.ghost} ${styles.danger}`} onClick={() => setConfirmId(s.id)}>
                  {tt("ask.history.delete")}
                </button>
              </div>
            )}
          </li>
        ))}
      </ul>
      {items === null ? <p className={styles.muted}>…</p> : null}
      {items?.length === 0 ? <p className={styles.muted}>{tt("ask.history.empty")}</p> : null}
      {nextCursor ? (
        <button type="button" className={styles.ghost} disabled={busy} onClick={loadMore}>
          {tt("ask.history.loadMore")}
        </button>
      ) : null}
      {errorKey ? (
        <p role="alert" className={styles.alert}>
          {tt(errorKey)}
        </p>
      ) : null}
    </nav>
  );
}
