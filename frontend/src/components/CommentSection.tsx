"use client";
// 评论区（community R11 / S11.7–S11.12）。三条不那么显然的口径：
// 1) 取数在客户端而不是页面 RSC：详情页 ISR 60s，评论挂进去会让刚发的评论最长 60s 看不见（design D5）。
//    三个计数仍走 RSC——那是列表页也要用的便宜数字，且它本来就有 60s 陈旧的余地。
// 2) 分页只追加不重置，`hasMore = 已加载 < total`（appendPage 按 id 去重，design D6）：
//    并发发评论会让 total 变大、删评论会让它变小，用"页码翻到空"当终止条件会提前收尾。
// 3) 回复线程按需拉：后端顶层评论投影里没有 replyCount，没有"未点开就知道有几条"这回事，
//    所以点开这个动作同时负责拉那一页回复（size 固定 20），而不是给每条顶层评论预取一枪。
import { useCallback, useEffect, useState } from "react";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import {
  appendPage,
  canDeleteComment,
  deleteComment,
  emptyFeed,
  engagementErrorKey,
  fetchComments,
  fetchReplies,
  hasMore,
  removeComment,
  type CommentAdapter,
  type CommentDto,
  type CommentFeed,
} from "../lib/engagement";
import { track } from "../lib/track";
import { CommentForm } from "./CommentForm";

export function CommentSection({
  postId,
  commentCount,
  meId,
  signedIn,
  onNeedAuth,
  adapter,
  tracking,
}: {
  postId: string;
  commentCount: number;
  meId: string | null;
  signedIn: boolean;
  onNeedAuth: () => void;
  adapter?: CommentAdapter;
  /** 缺省 `adapter ? "off" : "post"`；景点真实数据源传 "spot"（design D6）。 */
  tracking?: "post" | "spot" | "off";
}) {
  const mode = tracking ?? (adapter ? "off" : "post");
  const [locale] = useState(detectLocale);
  // total 先用详情带的静态数字占位（首屏就有"N comments"），拉到第一页后换成后端实时值。
  const [feed, setFeed] = useState<CommentFeed>({ list: [], total: commentCount, page: 0 });
  const [loading, setLoading] = useState(true);
  const [failed, setFailed] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [replies, setReplies] = useState<Record<string, CommentDto[]>>({});
  const [open, setOpen] = useState<Record<string, boolean>>({});
  const [busyId, setBusyId] = useState<string | null>(null);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  const load = useCallback(async () => {
    setLoading(true);
    setFailed(false);
    try {
      setFeed(appendPage(emptyFeed(), adapter ? await adapter.fetchComments(1) : await fetchComments(postId, 1)));
    } catch {
      setFailed(true); // 评论区挂掉不连带整页崩：帖子正文可读，这里只说"没加载出来"
    } finally {
      setLoading(false);
    }
  }, [postId, adapter]);

  useEffect(() => {
    void load();
  }, [load]);

  async function loadMore() {
    if (loadingMore || loading) return;
    setLoadingMore(true);
    setErrorKey(null);
    try {
      const data = adapter ? await adapter.fetchComments(feed.page + 1) : await fetchComments(postId, feed.page + 1);
      setFeed((f) => appendPage(f, data));
    } catch (err) {
      setErrorKey(engagementErrorKey(err));
    } finally {
      setLoadingMore(false);
    }
  }

  /** 顶层评论追加服务端回的那条；回复挂进对应线程。两处都按 id 兜一层重（同一秒双击）。 */
  function attach(comment: CommentDto) {
    if (comment.parentCommentId) {
      setReplies((prev) => {
        const thread = prev[comment.parentCommentId as string] ?? [];
        return thread.some((c) => c.id === comment.id)
          ? prev
          : { ...prev, [comment.parentCommentId as string]: [...thread, comment] };
      });
      setOpen((o) => ({ ...o, [comment.parentCommentId as string]: true }));
      return;
    }
    setFeed((f) =>
      f.list.some((c) => c.id === comment.id)
        ? f
        : { ...f, list: [...f.list, comment], total: f.total + 1 },
    );
  }

  function detach(comment: CommentDto) {
    if (!comment.parentCommentId) {
      setFeed((f) => ({ ...f, list: removeComment(f.list, comment.id), total: Math.max(0, f.total - 1) }));
      return;
    }
    const key = comment.parentCommentId;
    setReplies((prev) => ({ ...prev, [key]: removeComment(prev[key] ?? [], comment.id) }));
  }

  /** 展开/收起某条顶层评论的回复：第一次展开顺手把那一页回复拉回来（见文件头第 3 条）。 */
  async function toggleThread(comment: CommentDto) {
    const id = comment.id;
    if (open[id]) {
      setOpen((o) => ({ ...o, [id]: false }));
      return;
    }
    setOpen((o) => ({ ...o, [id]: true }));
    if (replies[id]) return;
    setBusyId(id);
    setErrorKey(null);
    try {
      const data = adapter ? await adapter.fetchReplies(id) : await fetchReplies(id);
      setReplies((prev) => ({ ...prev, [id]: data.list }));
    } catch (err) {
      setErrorKey(engagementErrorKey(err));
      setOpen((o) => ({ ...o, [id]: false })); // 没拉到就别留一个空壳在页上
    } finally {
      setBusyId(null);
    }
  }

  async function remove(comment: CommentDto) {
    if (busyId) return;
    if (!signedIn) {
      onNeedAuth();
      return;
    }
    setBusyId(comment.id);
    setErrorKey(null);
    try {
      if (adapter) await adapter.deleteComment(comment.id);
      else await deleteComment(comment.id); // 204：软删除，列表里直接消失（本 change 不做"已删除"占位）
      detach(comment);
      if (mode !== "off") {
        track(mode === "spot" ? "spot_comment_delete" : "comment_delete", { postId, commentId: comment.id });
      }
    } catch (err) {
      setErrorKey(engagementErrorKey(err)); // 非作者删 → 403 FORBIDDEN，按 D8 归一句文案
    } finally {
      setBusyId(null);
    }
  }

  return (
    <section style={{ borderTop: "1px solid #e5e5ea", marginTop: 32, paddingTop: 20 }}>
      <h2 style={{ marginTop: 0, fontSize: 18 }}>
        {tt("engagement.commentsTitle")}
        {feed.total > 0 ? <span style={{ color: "#8a8a8e", fontWeight: 400 }}> · {tt("engagement.commentsCount", { count: feed.total })}</span> : null}
      </h2>

      {loading ? (
        <p style={{ color: "#8a8a8e", fontSize: 14 }}>{tt("engagement.loading")}</p>
      ) : null}
      {failed ? (
        <p role="alert" style={{ color: "#b3261e", fontSize: 14 }}>
          {tt("engagement.commentsFailed")}{" "}
          <button type="button" onClick={() => void load()}>
            {tt("engagement.loadMore")}
          </button>
        </p>
      ) : null}
      {!loading && !failed && feed.list.length === 0 ? (
        <p style={{ color: "#8a8a8e", fontSize: 14 }}>{tt("engagement.empty")}</p>
      ) : null}

      <ul style={{ listStyle: "none", padding: 0, display: "grid", gap: 16, margin: "0 0 16px" }}>
        {feed.list.map((c) => (
          <li key={c.id} style={{ borderBottom: "1px solid #f0f0f2", paddingBottom: 12 }}>
            <p style={{ margin: 0, fontSize: 14 }}>{c.content}</p>
            <span style={{ display: "inline-flex", gap: 10, alignItems: "center", marginTop: 6 }}>
              <button type="button" onClick={() => void toggleThread(c)} disabled={busyId === c.id}>
                {open[c.id]
                  ? tt("engagement.hideReplies")
                  : replies[c.id]?.length
                    ? tt("engagement.replies", { count: replies[c.id].length })
                    : tt("engagement.reply")}
              </button>
              {canDeleteComment(c, meId) ? (
                <button type="button" onClick={() => void remove(c)} disabled={busyId === c.id}>
                  {tt("engagement.delete")}
                </button>
              ) : null}
            </span>
            {open[c.id] ? (
              <div style={{ marginTop: 10, paddingLeft: 14, borderLeft: "2px solid #f0f0f2", display: "grid", gap: 10 }}>
                {(replies[c.id] ?? []).map((r) => (
                  <div key={r.id}>
                    <p style={{ margin: 0, fontSize: 14 }}>{r.content}</p>
                    {canDeleteComment(r, meId) ? (
                      <button type="button" onClick={() => void remove(r)} disabled={busyId === r.id} style={{ fontSize: 13 }}>
                        {tt("engagement.delete")}
                      </button>
                    ) : null}
                  </div>
                ))}
                <p style={{ margin: 0, fontSize: 13, color: "#8a8a8e" }}>{tt("engagement.replyingTo")}</p>
                <CommentForm
                  postId={postId}
                  parentId={c.id}
                  signedIn={signedIn}
                  onNeedAuth={onNeedAuth}
                  onCreated={attach}
                  adapter={adapter}
                  tracking={mode}
                />
              </div>
            ) : null}
          </li>
        ))}
      </ul>

      {errorKey ? (
        <p role="alert" style={{ color: "#b3261e", fontSize: 13 }}>
          {tt(errorKey)}
        </p>
      ) : null}

      {hasMore(feed) && !loading && !failed ? (
        <button type="button" onClick={() => void loadMore()} disabled={loadingMore}>
          {tt(loadingMore ? "engagement.loading" : "engagement.loadMore")}
        </button>
      ) : null}

      {!loading ? (
        <div style={{ marginTop: 20 }}>
          <CommentForm postId={postId} signedIn={signedIn} onNeedAuth={onNeedAuth} onCreated={attach} adapter={adapter} tracking={mode} />
        </div>
      ) : null}
    </section>
  );
}
