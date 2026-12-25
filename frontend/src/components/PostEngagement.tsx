"use client";
// 详情页参与面的客户端岛（design D3）：会话取一次、engagement 取一次，投票/收藏/评论区共用。
// 让三个子组件各自去取，会打三枪 /auth/me 加两枪 /engagement——后者在 60/min 的限流桶里，
// 而且"我这侧该不该高亮"这件事在一屏之内只允许有一个答案。
// engagement 只在有会话时才取：那个端点 BFF 侧 auth:true，游客去了只会白吃一个 401。
// 取不到（会话刚过期又刷不动 / 上游抖动）一律降级成"无已知态"的中性初值：按钮照样能点，
// 真投一次就是一次正常 PUT，成功了照样收敛——宁可初值保守，不要把整个参与面藏起来。
import { useCallback, useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { detectLocale, t } from "../lib/copy";
import { fetchEngagement, loginHrefForPost, tallyFrom, type Engagement } from "../lib/engagement";
import { fetchMe, type Me } from "../lib/session";
import { BookmarkButton } from "./BookmarkButton";
import { CommentSection } from "./CommentSection";
import { VoteButtons } from "./VoteButtons";

export function PostEngagement({
  postId,
  counts,
}: {
  postId: string;
  counts: { upCount: number; downCount: number; commentCount: number };
}) {
  const router = useRouter();
  const [locale] = useState(detectLocale);
  const [me, setMe] = useState<Me | null>(null);
  const [engagement, setEngagement] = useState<Engagement | null>(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    let dead = false;
    setReady(false);
    void (async () => {
      let who: Me | null = null;
      try {
        who = await fetchMe(); // 401 全家 → null（匿名语义收在 session.ts），其余错误也不炸页
      } catch {
        who = null;
      }
      let known: Engagement | null = null;
      if (who) {
        try {
          known = await fetchEngagement(postId);
        } catch {
          known = null;
        }
      }
      if (dead) return; // 换帖/卸载后的迟到响应不许写回上一个帖子的态
      setMe(who);
      setEngagement(known);
      setReady(true);
    })();
    return () => {
      dead = true;
    };
  }, [postId]);

  // 游客点任何写入口都走这一条（D7）：一个请求都不发。跳去 /login 后 AuthForm 会 fetchMe，
  // 若会话其实还在（只是岛这边先输了个竞态）它立刻 replace 回本页，不会把人关在门外。
  const needAuth = useCallback(() => {
    router.replace(loginHrefForPost(postId));
  }, [router, postId]);

  const tally = tallyFrom(counts, engagement);

  return (
    <>
      <div style={{ display: "flex", gap: 12, alignItems: "center", flexWrap: "wrap", marginTop: 16 }}>
        {ready ? (
          <>
            <VoteButtons postId={postId} tally={tally} signedIn={me !== null} onNeedAuth={needAuth} />
            <BookmarkButton postId={postId} favorited={engagement?.favorited ?? false} signedIn={me !== null} onNeedAuth={needAuth} />
          </>
        ) : (
          <span style={{ fontSize: 14, color: "#8a8a8e" }}>{t("engagement.loading", undefined, locale)}</span>
        )}
      </div>
      <CommentSection
        postId={postId}
        commentCount={counts.commentCount}
        meId={me?.id ?? null}
        signedIn={me !== null}
        onNeedAuth={needAuth}
      />
    </>
  );
}
