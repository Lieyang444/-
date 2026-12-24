"use client";
// 反馈组件（qa tasks 3.4 / S6.2 一次性）：unsolved 必带原因单选；提交后锁定不可改。
// 409 FEEDBACK_LOCKED = 并发/他端已答 → 直接进锁定态（不是错误提示）。
import { useState } from "react";
import { ApiError } from "../lib/api";
import { detectLocale, t } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import { UNSOLVED_REASONS, sendFeedback, type UnsolvedReason } from "../lib/chat";
import { errCopyKey } from "../lib/session";
import { track } from "../lib/track";

interface Props {
  messageId: string;
  /** 历史回载的已反馈态（null = 未反馈可交互） */
  initialSolved: boolean | null;
}

export function FeedbackWidget({ messageId, initialSolved }: Props) {
  const [locale] = useState(detectLocale);
  const [locked, setLocked] = useState(initialSolved !== null);
  const [choice, setChoice] = useState<"solved" | "unsolved" | null>(null);
  const [reason, setReason] = useState<UnsolvedReason | "">("");
  const [busy, setBusy] = useState(false);
  const [errorKey, setErrorKey] = useState<CopyKey | null>(null);

  const tt = (key: CopyKey, vars?: Record<string, string | number>) => t(key, vars, locale);

  async function submit() {
    if (busy || choice === null) return;
    setBusy(true);
    setErrorKey(null);
    try {
      const fb =
        choice === "solved"
          ? ({ solved: true } as const)
          : ({ solved: false, unsolvedReason: reason as UnsolvedReason } as const);
      await sendFeedback(messageId, fb);
      track("ai_feedback_submit", {
        solved: choice === "solved",
        ...(choice === "unsolved" ? { unsolvedReason: reason } : {}),
      });
      setLocked(true);
    } catch (e) {
      setErrorKey(e instanceof ApiError ? errCopyKey(e.code) : "auth.err.generic");
    } finally {
      setBusy(false);
    }
  }

  if (locked) return <p role="status" style={{ fontSize: 13, color: "#3c3c43" }}>{tt("ask.feedback.thanks")}</p>;

  return (
    <div style={{ fontSize: 13 }}>
      <p style={{ margin: "4px 0" }}>{tt("ask.feedback.question")}</p>
      <div style={{ display: "flex", gap: 8 }}>
        {(["solved", "unsolved"] as const).map((c) => (
          <button
            key={c}
            type="button"
            aria-pressed={choice === c}
            onClick={() => setChoice(c)}
            style={{ fontWeight: choice === c ? 700 : 400 }}
          >
            {tt(c === "solved" ? "ask.feedback.solved" : "ask.feedback.unsolved")}
          </button>
        ))}
      </div>
      {choice === "unsolved" ? (
        <fieldset style={{ border: "none", margin: "8px 0 0", padding: 0 }}>
          <legend>{tt("ask.feedback.reasonTitle")}</legend>
          {UNSOLVED_REASONS.map((r) => (
            <label key={r} style={{ display: "block" }}>
              <input
                type="radio"
                name={`fb-reason-${messageId}`}
                value={r}
                checked={reason === r}
                onChange={() => setReason(r)}
              />
              {tt(`ask.feedback.reason.${r}` as CopyKey)}
            </label>
          ))}
        </fieldset>
      ) : null}
      {errorKey ? <p role="alert" style={{ color: "#b3261e" }}>{tt(errorKey)}</p> : null}
      {choice !== null && (choice === "solved" || reason !== "") ? (
        <button type="button" disabled={busy} onClick={submit} style={{ marginTop: 8 }}>
          {tt("ask.feedback.submit")}
        </button>
      ) : null}
    </div>
  );
}
