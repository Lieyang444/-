"use client";
// 投票按钮组（community R11 / S11.1–S11.4）：算术与互斥切换全在 lib/engagement.ts 的纯函数里，
// 这里只做"先把 UI 改成 pending，再打后端；成功按服务端 value 收敛，失败整笔回滚到原对象"（design D4）。
// 为什么成功要以服务端 value 为准、却不回头重取详情：初值来自 ISR 缓存（可落后 60s），
// 重取会把用户刚点的这一下冲掉、还多打一次 /posts/{id}；服务端只回一个 value，够定 myVote 了。
import { useState } from "react";
import { ThumbsDown, ThumbsUp } from "lucide-react";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import {
  beginVote,
  castVote,
  commitVote,
  engagementErrorKey,
  rejectVote,
  withdrawVote,
  type Tally,
  type VoteSide,
  type VoteTx,
} from "../lib/engagement";
import { track } from "../lib/track";

export function VoteButtons({
  postId,
  tally,
  signedIn,
  onNeedAuth,
}: {
  postId: string;
  tally: Tally;
  signedIn: boolean;
  onNeedAuth: () => void;
}) {
  const [locale] = useState(detectLocale);
  const [state, setState] = useState<Tally>(tally);
  const [tx, setTx] = useState<VoteTx | null>(null);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  async function vote(side: VoteSide) {
    if (tx) return; // 请求期禁用：不让人在还没落定的态上叠第二次算术（D4）
    if (!signedIn) {
      onNeedAuth(); // 游客一个请求都不发（D7），乐观更新更无从谈起
      return;
    }
    const next = beginVote(state, side);
    setState(next.pending);
    setTx(next);
    setErrorKey(null);
    try {
      if (next.action === "cast") {
        const serverValue = await castVote(postId, side);
        setState(commitVote(next, serverValue));
        track("post_vote", { postId, value: serverValue }); // D10：只在后端落定后计数
      } else {
        await withdrawVote(postId);
        setState(next.pending); // 204 就是"撤成了"，本地那次 -1 照收
        track("post_vote", { postId, value: "none" });
      }
    } catch (err) {
      setState(rejectVote(next)); // 回滚到点击前那个对象，不"就近取整"
      setErrorKey(engagementErrorKey(err));
    } finally {
      setTx(null);
    }
  }

  const pill = (pressed: boolean) => ({
    display: "inline-flex",
    alignItems: "center",
    gap: 6,
    padding: "6px 12px",
    borderRadius: 999,
    border: `1px solid ${pressed ? "#1c7c4a" : "#e5e5ea"}`,
    background: pressed ? "#eaf6ef" : "transparent",
    color: pressed ? "#1c7c4a" : "#3c3c41",
    cursor: tx ? "default" : "pointer",
    fontSize: 14,
  });

  return (
    <span style={{ display: "inline-flex", flexDirection: "column", gap: 6 }}>
      <span style={{ display: "inline-flex", alignItems: "center", gap: 8 }}>
        <button
          type="button"
          onClick={() => void vote("up")}
          disabled={tx !== null}
          aria-pressed={state.myVote === "up"}
          aria-label={tt("engagement.voteUpLabel")}
          style={pill(state.myVote === "up")}
        >
          <ThumbsUp size={16} fill={state.myVote === "up" ? "currentColor" : "none"} />
          {state.upCount}
        </button>
        <button
          type="button"
          onClick={() => void vote("down")}
          disabled={tx !== null}
          aria-pressed={state.myVote === "down"}
          aria-label={tt("engagement.voteDownLabel")}
          style={pill(state.myVote === "down")}
        >
          <ThumbsDown size={16} fill={state.myVote === "down" ? "currentColor" : "none"} />
          {state.downCount}
        </button>
      </span>
      {errorKey ? (
        <p role="alert" style={{ color: "#b3261e", fontSize: 13, margin: 0 }}>
          {tt(errorKey)}
        </p>
      ) : null}
    </span>
  );
}
