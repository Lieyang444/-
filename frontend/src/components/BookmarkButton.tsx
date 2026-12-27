"use client";
// 收藏按钮（community R11 / S11.5–S11.6）：图标在 Bookmark（空心）与 BookmarkCheck（已收藏）间切换，
// 点击先翻 UI 再打后端，失败翻回去。
// 为什么成功后不显示 pending 而是 commitFavorite 的返回值：后端 POST 幂等（201 首次 / 200 重复），
// 两个码返回的是同一个"最终已收藏"，重复点也算成功——把它演成失败就是在骗人（同 WaitlistForm 的幂等口径）。
import { useState } from "react";
import { Bookmark, BookmarkCheck } from "lucide-react";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import {
  beginFavorite,
  commitFavorite,
  engagementErrorKey,
  rejectFavorite,
  setFavorite,
  type FavoriteAdapter,
  type FavoriteTx,
} from "../lib/engagement";
import { track } from "../lib/track";

export function BookmarkButton({
  postId,
  favorited,
  signedIn,
  onNeedAuth,
  adapter,
}: {
  postId: string;
  favorited: boolean;
  signedIn: boolean;
  onNeedAuth: () => void;
  adapter?: FavoriteAdapter;
}) {
  const [locale] = useState(detectLocale);
  const [saved, setSaved] = useState(favorited);
  const [tx, setTx] = useState<FavoriteTx | null>(null);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  async function toggle() {
    if (tx) return;
    if (!signedIn) {
      onNeedAuth();
      return;
    }
    const next = beginFavorite(saved);
    setSaved(next.pending);
    setTx(next);
    setErrorKey(null);
    try {
      // setFavorite 两面都返回最终收藏态（POST→true / DELETE→false）；commitFavorite 只认服务端那个值。
      // 传 adapter 时走 mock 本地态，不发 BFF 请求、不 emit post_* 域埋点（add-mock-spot-detail D1/D6）。
      const settled = commitFavorite(
        next,
        adapter ? await adapter.setFavorite(next.pending) : await setFavorite(postId, next.pending),
      );
      setSaved(settled);
      if (!adapter) track("post_favorite", { postId, favorited: settled }); // 一事件两态（D10）
    } catch (err) {
      setSaved(rejectFavorite(next));
      setErrorKey(engagementErrorKey(err));
    } finally {
      setTx(null);
    }
  }

  const pendingSave = tx !== null;

  return (
    <span style={{ display: "inline-flex", flexDirection: "column", gap: 6, alignItems: "flex-start" }}>
      <button
        type="button"
        onClick={() => void toggle()}
        disabled={pendingSave}
        aria-pressed={saved}
        aria-label={tt("engagement.saveLabel")}
        style={{
          display: "inline-flex",
          alignItems: "center",
          gap: 6,
          padding: "6px 12px",
          borderRadius: 999,
          border: `1px solid ${saved ? "#1d63c9" : "#e5e5ea"}`,
          background: saved ? "#eaf1fb" : "transparent",
          color: saved ? "#1d63c9" : "#3c3c41",
          cursor: pendingSave ? "default" : "pointer",
          fontSize: 14,
        }}
      >
        {saved ? <BookmarkCheck size={16} fill="currentColor" /> : <Bookmark size={16} />}
        {tt(saved ? "engagement.saved" : "engagement.save")}
      </button>
      {errorKey ? (
        <p role="alert" style={{ color: "#b3261e", fontSize: 13, margin: 0 }}>
          {tt(errorKey)}
        </p>
      ) : null}
    </span>
  );
}
