// 景点详情页参与面客户端岛（connect-spots-to-backend tasks 5.4，design D5/D6）：
// RSC 只传可序列化 slug 与占位计数；本岛取真实会话与我的收藏态，构造真实 BFF adapter，
// 复用共享三组件并传 tracking="spot" 发 spot_* 域埋点。
"use client";
import { useCallback, useEffect, useMemo, useState } from "react";
import { useRouter } from "next/navigation";
import { detectLocale, t } from "../lib/copy";
import { fetchMe, type Me } from "../lib/session";
import {
  fetchSpotEngagement,
  spotCommentAdapter,
  spotFavoriteAdapter,
  type SpotEngagementData,
} from "../lib/spotApi";
import { BookmarkButton } from "./BookmarkButton";
import { CommentSection } from "./CommentSection";
import styles from "../app/spots/[id]/detail.module.css";

export function SpotEngagement({ slug, commentCount }: { slug: string; commentCount: number }) {
  const router = useRouter();
  const [locale] = useState(detectLocale);
  const [me, setMe] = useState<Me | null>(null);
  const [engagement, setEngagement] = useState<SpotEngagementData | null>(null);
  const [ready, setReady] = useState(false);

  const adapters = useMemo(
    () => ({ favorite: spotFavoriteAdapter(slug), comments: spotCommentAdapter(slug) }),
    [slug],
  );

  useEffect(() => {
    let dead = false;
    setReady(false);
    void (async () => {
      let who: Me | null = null;
      try {
        who = await fetchMe();
      } catch {
        who = null;
      }
      let known: SpotEngagementData | null = null;
      try {
        known = await fetchSpotEngagement(slug);
      } catch {
        known = null;
      }
      if (dead) return;
      setMe(who);
      setEngagement(known);
      setReady(true);
    })();
    return () => {
      dead = true;
    };
  }, [slug]);

  const needAuth = useCallback(() => {
    router.replace(`/login?next=${encodeURIComponent(`/spots/${slug}`)}`);
  }, [router, slug]);

  return (
    <>
      <div className={styles.engage}>
        {ready ? (
          <BookmarkButton
            postId={slug}
            favorited={engagement?.favorited ?? false}
            signedIn={me !== null}
            onNeedAuth={needAuth}
            adapter={adapters.favorite}
            tracking="spot"
          />
        ) : (
          <span style={{ fontSize: 14, color: "#8a8a8e" }}>{t("engagement.loading", undefined, locale)}</span>
        )}
      </div>
      <div className={styles.comments}>
        <CommentSection
          postId={slug}
          commentCount={commentCount}
          meId={me?.id ?? null}
          signedIn={me !== null}
          onNeedAuth={needAuth}
          adapter={adapters.comments}
          tracking="spot"
        />
      </div>
    </>
  );
}
