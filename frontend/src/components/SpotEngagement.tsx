// 景点详情页参与面客户端边界（add-mock-spot-detail 2.5，design D7）：
// RSC 不能把 adapter 对象里的方法或 onNeedAuth 传给 Client Component，
// 因此只从页面接收可序列化 spotId，在客户端构造内存适配并挂载既有共享组件。
"use client";
import { useMemo } from "react";
import { MOCK_SPOT_VIEWER_ID, mockSpotEngagementFor } from "../lib/mockSpotEngagement";
import { BookmarkButton } from "./BookmarkButton";
import { CommentSection } from "./CommentSection";
import styles from "../app/spots/[id]/detail.module.css";

export function SpotEngagement({ spotId }: { spotId: string }) {
  const { favorite, comments } = useMemo(() => mockSpotEngagementFor(spotId), [spotId]);
  return (
    <>
      <div className={styles.engage}>
        <BookmarkButton
          postId={spotId}
          favorited={false}
          signedIn
          onNeedAuth={() => {}}
          adapter={favorite}
        />
      </div>
      <div className={styles.comments}>
        <CommentSection
          postId={spotId}
          commentCount={2}
          meId={MOCK_SPOT_VIEWER_ID}
          signedIn
          onNeedAuth={() => {}}
          adapter={comments}
        />
      </div>
    </>
  );
}
