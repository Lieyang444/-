"use client";
// add-user-module 7.3：站内信（搜索选人、会话列表、历史记录、发送文字、已读），A1 locale 首帧 FALLBACK。
import { useCallback, useEffect, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { apiFetch, ApiError } from "../lib/api";
import { detectLocale, FALLBACK, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { errCopyKey, fetchMe } from "../lib/session";
import {
  BFF_PATHS, isValidDmBody, type ConversationItem, type DirectMessageItem,
  type Paged, type UserSearchItem,
} from "../lib/userModule";
import styles from "./UserModule.module.css";

export function MessagesPanel() {
  const router = useRouter();
  const [locale, setLocale] = useState(FALLBACK);
  const [signedIn, setSignedIn] = useState<boolean | null>(null);
  const [meId, setMeId] = useState("");
  const [query, setQuery] = useState("");
  const [matches, setMatches] = useState<UserSearchItem[]>([]);
  const [conversations, setConversations] = useState<ConversationItem[]>([]);
  const [activeId, setActiveId] = useState<string | null>(null);
  const [messages, setMessages] = useState<DirectMessageItem[]>([]);
  const [draft, setDraft] = useState("");
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);
  const [unavailable, setUnavailable] = useState(false);
  const [busy, setBusy] = useState(false);

  const loadConversations = useCallback(async () => {
    try {
      const page = await apiFetch<Paged<ConversationItem>>(BFF_PATHS.conversations);
      setConversations(page.list);
      setUnavailable(false);
    } catch {
      setUnavailable(true);
    }
  }, []);

  const loadHistory = useCallback(async (id: string) => {
    try {
      const page = await apiFetch<Paged<DirectMessageItem>>(BFF_PATHS.conversationMessages(id));
      setMessages(page.list);
      setActiveId(id);
      setUnavailable(false);
    } catch {
      setUnavailable(true);
    }
  }, []);

  useEffect(() => {
    setLocale(detectLocale());
    let alive = true;
    (async () => {
      try {
        const me = await fetchMe();
        if (!alive) return;
        if (!me) {
          setSignedIn(false);
          router.replace("/login?next=/messages");
          return;
        }
        setMeId(me.id);
        setSignedIn(true);
        await loadConversations();
      } catch {
        if (alive) setUnavailable(true);
      }
    })();
    return () => { alive = false; };
  }, [router, loadConversations]);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  async function search(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setErrorKey(null);
    try {
      const res = await apiFetch<{ items: UserSearchItem[] }>(
        `${BFF_PATHS.userSearch}?q=${encodeURIComponent(query.trim())}`);
      setMatches(res.items);
    } catch (err) {
      setErrorKey(err instanceof ApiError ? errCopyKey(err.code) : "auth.err.generic");
    } finally {
      setBusy(false);
    }
  }

  async function startConversation(recipientId: string) {
    if (busy) return;
    setBusy(true);
    setErrorKey(null);
    try {
      const conv = await apiFetch<ConversationItem>(BFF_PATHS.conversations, {
        method: "POST",
        body: JSON.stringify({ recipientId }),
      });
      setMatches([]);
      await loadConversations();
      await loadHistory(conv.id);
    } catch (err) {
      setErrorKey(err instanceof ApiError ? errCopyKey(err.code) : "auth.err.generic");
    } finally {
      setBusy(false);
    }
  }

  async function send(e: FormEvent) {
    e.preventDefault();
    if (busy || !activeId || !isValidDmBody(draft)) return;
    setBusy(true);
    setErrorKey(null);
    try {
      await apiFetch(BFF_PATHS.conversationMessages(activeId), {
        method: "POST",
        body: JSON.stringify({ body: draft.trim() }),
      });
      setDraft("");
      await loadHistory(activeId);
      await loadConversations();
    } catch (err) {
      setErrorKey(err instanceof ApiError ? errCopyKey(err.code) : "auth.err.generic");
    } finally {
      setBusy(false);
    }
  }

  async function markRead() {
    if (busy || !activeId) return;
    setBusy(true);
    try {
      await apiFetch(BFF_PATHS.conversationRead(activeId), { method: "POST" });
      await loadHistory(activeId);
      await loadConversations();
    } catch {
      setUnavailable(true);
    } finally {
      setBusy(false);
    }
  }

  if (signedIn === null) return <p>…</p>;
  if (!signedIn) {
    return <section className={styles.section}><p>{tt("messages.signInRequired")}</p></section>;
  }

  const active = conversations.find((c) => c.id === activeId) ?? null;

  return (
    <section className={styles.section}>
      <p className={styles.eyebrow}>{tt("messages.eyebrow")}</p>
      <h1 className={styles.title}>{tt("messages.title")}</h1>
      <p className={styles.subtitle}>{tt("messages.subtitle")}</p>
      <form onSubmit={search} className={styles.toolbar}>
        <input className={styles.input} style={{ maxWidth: "20rem" }} value={query}
          placeholder={tt("messages.searchPlaceholder")} onChange={(ev) => setQuery(ev.target.value)} />
        <button type="submit" className={styles.buttonGhost} disabled={busy}>{tt("messages.search")}</button>
      </form>
      {matches.length > 0 ? (
        <ul className={styles.list} style={{ marginBottom: "1rem" }}>
          {matches.map((u) => (
            <li key={u.id} className={styles.item}>
              <span className={styles.avatarFallback}>{(u.nickname ?? "?").slice(0, 1)}</span>
              <div className={styles.itemBody}><p className={styles.itemText}>{u.nickname ?? u.id.slice(0, 8)}</p></div>
              <button type="button" className={styles.buttonGhost} disabled={busy}
                onClick={() => startConversation(u.id)}>{tt("messages.startConversation")}</button>
            </li>
          ))}
        </ul>
      ) : null}
      {errorKey ? <p role="alert" className={styles.alert}>{tt(errorKey)}</p> : null}
      {unavailable ? <p role="alert" className={styles.alert}>{tt("messages.unavailable")}</p> : null}
      <div className={styles.split}>
        <div className={styles.panel}>
          <h2 className={styles.label}>{tt("messages.conversations")}</h2>
          {conversations.length === 0
            ? <p className={styles.muted}>{tt("messages.noConversations")}</p>
            : <ul className={styles.list}>
              {conversations.map((c) => (
                <li key={c.id} className={styles.item}>
                  <button type="button" className={styles.buttonGhost}
                    aria-pressed={activeId === c.id} onClick={() => loadHistory(c.id)}>
                    {c.peerNickname ?? c.peerId.slice(0, 8)}
                    {c.unreadCount > 0 ? ` (${c.unreadCount})` : ""}
                  </button>
                </li>
              ))}
            </ul>}
        </div>
        <div className={styles.panel}>
          <div className={styles.toolbar}>
            <h2 className={styles.label}>{active ? (active.peerNickname ?? active.peerId.slice(0, 8)) : tt("messages.history")}</h2>
            {active && active.unreadCount > 0
              ? <button type="button" className={styles.buttonGhost} disabled={busy} onClick={markRead}>
                  {tt("messages.markRead")}
                </button>
              : null}
          </div>
          {messages.length === 0
            ? <p className={styles.muted}>{tt("messages.noMessages")}</p>
            : <div className={styles.stack}>
              {messages.map((m) => (
                <div key={m.id} className={`${styles.item} ${m.senderId === meId ? styles.mine : ""}`}>
                  <span className={styles.bubble} data-mine={m.senderId === meId ? "true" : "false"}
                    style={m.senderId === meId ? { borderColor: "var(--accent)", background: "#fbece8" } : undefined}>
                    {m.body}
                  </span>
                </div>
              ))}
            </div>}
          {activeId ? (
            <form onSubmit={send} className={styles.stack} style={{ marginTop: "1rem" }}>
              <textarea className={styles.textarea} value={draft}
                placeholder={tt("messages.placeholder")} onChange={(ev) => setDraft(ev.target.value)} />
              <button type="submit" className={styles.button} disabled={busy || !isValidDmBody(draft)}>
                {tt("messages.send")}
              </button>
            </form>
          ) : null}
        </div>
      </div>
    </section>
  );
}
