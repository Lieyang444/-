"use client";
// 评论/回复输入框（community R11 S11.8–S11.9）：发出去的那条一律用服务端回的单条（id/createdAt 是
// 权威，评论区按 createdAt ASC 分页，本地插一条"临时评论"会在下一页跳位）——所以不做乐观插入，
// 只把按钮压成"发送中"（design 非目标第 4 条）。
// 长度不复制后端的码点上限（design D8）：超限就让后端 VALIDATION_FAILED 回来，由 engagementErrorKey
// 按 fieldErrors[].field 分流到同一句文案；两处各写一份上限迟早漂移。
import { useState, type FormEvent } from "react";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { engagementErrorKey, postComment, type CommentAdapter, type CommentDto } from "../lib/engagement";
import { track } from "../lib/track";

export function CommentForm({
  postId,
  parentId = null,
  signedIn,
  onNeedAuth,
  onCreated,
  onDone,
  adapter,
  tracking,
}: {
  postId: string;
  parentId?: string | null;
  signedIn: boolean;
  onNeedAuth: () => void;
  onCreated: (comment: CommentDto) => void;
  onDone?: () => void;
  adapter?: CommentAdapter;
  /** 缺省 `adapter ? "off" : "post"`；景点真实数据源传 "spot"（design D6）。 */
  tracking?: "post" | "spot" | "off";
}) {
  const mode = tracking ?? (adapter ? "off" : "post");
  const [locale] = useState(detectLocale);
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);
  const isReply = parentId !== null && parentId !== undefined;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    if (!signedIn) {
      onNeedAuth(); // 游客不打这一枪：后端只会回 401，而 comment 桶是 10/min（D7）
      return;
    }
    const content = text.trim();
    if (!content) return; // 空串同理，白烧一次额度
    setBusy(true);
    setErrorKey(null);
    try {
      const created = adapter
        ? await adapter.postComment(content, parentId ?? null)
        : await postComment(postId, content, parentId ?? null);
      setText("");
      onCreated(created);
      onDone?.();
      if (mode !== "off") {
        const event =
          mode === "spot"
            ? isReply ? "spot_comment_reply" : "spot_comment_post"
            : isReply ? "comment_reply" : "comment_post";
        track(event, {
          postId,
          commentId: created.id,
          ...(isReply ? { parentCommentId: parentId } : {}),
        });
      }
    } catch (err) {
      // 草稿留着：写了半天的字不该被一次 429 或网络抖动清空（S11.10 的回滚口径）
      setErrorKey(engagementErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={(e) => void submit(e)} style={{ display: "grid", gap: 8 }}>
      <textarea
        value={text}
        onChange={(e) => setText(e.target.value)}
        placeholder={tt(isReply ? "engagement.replyPlaceholder" : "engagement.commentPlaceholder")}
        aria-label={tt(isReply ? "engagement.replyPlaceholder" : "engagement.commentPlaceholder")}
        rows={isReply ? 2 : 3}
        disabled={busy}
        style={{ width: "100%", boxSizing: "border-box", font: "inherit", padding: 8, borderRadius: 8, border: "1px solid #e5e5ea" }}
      />
      <span style={{ display: "inline-flex", gap: 8 }}>
        <button type="submit" disabled={busy || !text.trim()}>
          {tt(busy ? "engagement.sending" : isReply ? "engagement.replySubmit" : "engagement.commentSubmit")}
        </button>
        {onDone ? (
          <button type="button" onClick={onDone} disabled={busy}>
            {tt("engagement.cancel")}
          </button>
        ) : null}
      </span>
      {errorKey ? (
        <p role="alert" style={{ color: "#b3261e", fontSize: 13, margin: 0 }}>
          {tt(errorKey)}
        </p>
      ) : null}
    </form>
  );
}
