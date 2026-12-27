"use client";
// add-user-module 7.2：通知列表、未读标记与一键已读（A1 locale 首帧 FALLBACK→挂载升级）。
import { useCallback, useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { apiFetch } from "../lib/api";
import { detectLocale, FALLBACK, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { fetchMe } from "../lib/session";
import {
  avatarInitial, BFF_PATHS, notificationHref, notificationLabel,
  type NotificationItem, type Paged,
} from "../lib/userModule";
import styles from "./UserModule.module.css";

export function NotificationsPanel() {
  const router = useRouter();
  const [locale, setLocale] = useState(FALLBACK);
  const [signedIn, setSignedIn] = useState<boolean | null>(null);
  const [unreadOnly, setUnreadOnly] = useState(false);
  const [unreadCount, setUnreadCount] = useState(0);
  const [list, setList] = useState<NotificationItem[]>([]);
  const [unavailable, setUnavailable] = useState(false);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async (onlyUnread: boolean) => {
    try {
      const [page, count] = await Promise.all([
        apiFetch<Paged<NotificationItem>>(`${BFF_PATHS.notifications}?unreadOnly=${onlyUnread}`),
        apiFetch<{ unreadCount: number }>(BFF_PATHS.unreadCount),
      ]);
      setList(page.list);
      setUnreadCount(count.unreadCount);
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
          router.replace("/login?next=/notifications");
          return;
        }
        setSignedIn(true);
        await load(false);
      } catch {
        if (alive) setUnavailable(true);
      }
    })();
    return () => { alive = false; };
  }, [router, load]);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  async function changeFilter(only: boolean) {
    setUnreadOnly(only);
    await load(only);
  }

  async function markRead(id: string) {
    if (busy) return;
    setBusy(true);
    try {
      await apiFetch(BFF_PATHS.notificationRead(id), { method: "POST" });
      await load(unreadOnly);
    } catch {
      setUnavailable(true);
    } finally {
      setBusy(false);
    }
  }

  async function markAllRead() {
    if (busy) return;
    setBusy(true);
    try {
      await apiFetch(BFF_PATHS.readAll, { method: "POST" });
      await load(unreadOnly);
    } catch {
      setUnavailable(true);
    } finally {
      setBusy(false);
    }
  }

  if (signedIn === null) return <p>…</p>;
  if (!signedIn) {
    return <section className={styles.section}><p>{tt("notifications.signInRequired")}</p></section>;
  }

  return (
    <section className={styles.section}>
      <p className={styles.eyebrow}>{tt("notifications.eyebrow")}</p>
      <h1 className={styles.title}>{tt("notifications.title")}</h1>
      <p className={styles.subtitle}>{tt("notifications.subtitle")}</p>
      <div className={styles.toolbar}>
        <button type="button" className={styles.buttonGhost}
          aria-pressed={!unreadOnly} onClick={() => changeFilter(false)}>{tt("notifications.all")}</button>
        <button type="button" className={styles.buttonGhost}
          aria-pressed={unreadOnly} onClick={() => changeFilter(true)}>
          {tt("notifications.unread")} ({tt("notifications.unreadCount", { count: unreadCount })})
        </button>
        <button type="button" className={styles.buttonGhost} disabled={busy || unreadCount === 0}
          onClick={markAllRead}>{tt("notifications.markAllRead")}</button>
      </div>
      {unavailable ? <p role="alert" className={styles.alert}>{tt("notifications.unavailable")}</p> : null}
      {list.length === 0
        ? <p className={styles.muted}>{tt("notifications.empty")}</p>
        : <ul className={styles.list}>
          {list.map((item) => (
            <li key={item.id} className={`${styles.item} ${item.read ? "" : styles.itemUnread}`}>
              <span className={styles.avatarFallback}>{avatarInitial(item.actorNickname)}</span>
              <div className={styles.itemBody}>
                <p className={styles.itemText}>
                  <a className={styles.link} href={notificationHref(item)}>
                    {item.actorNickname ?? item.actorId.slice(0, 8)}
                  </a>{" "}
                  {notificationLabel(item.type, locale)}
                </p>
                <p className={styles.itemMeta}>{item.createdAt}{item.read ? "" : ` · ${tt("notifications.unread")}`}</p>
              </div>
              {!item.read
                ? <button type="button" className={styles.buttonGhost} disabled={busy}
                    onClick={() => markRead(item.id)}>{tt("notifications.markRead")}</button>
                : null}
            </li>
          ))}
        </ul>}
    </section>
  );
}
