import { describe, expect, it } from "vitest";
import { feedSse, type AskFrame } from "../src/lib/ask";

const ev = (o: Record<string, unknown>) => `data: ${JSON.stringify(o)}\n\n`;

describe("feedSse（qa §3.2 帧契约）", () => {
  it("完整多帧序列逐帧解析", () => {
    const wire =
      ev({ event: "meta", sessionId: "s1", messageId: "m1" }) +
      ev({ event: "delta", text: "Hel" }) +
      ev({ event: "delta", text: "lo" }) +
      ev({ event: "citations", items: [{ sourceType: "guide", sourceId: "g1", title: "T", slug: "t", score: 0.5 }] }) +
      ev({ event: "done", finishReason: "stop" });
    const { frames, rest } = feedSse("", wire);
    expect(frames.map((f) => f.event)).toEqual(["meta", "delta", "delta", "citations", "done"]);
    expect(rest).toBe("");
    expect(frames[1]).toEqual({ event: "delta", text: "Hel" });
  });

  it("半包跨 chunk 粘回（含 data 中段切断）", () => {
    const wire = ev({ event: "delta", text: "你好世界" });
    const cut = wire.indexOf("text") + 3;
    const a = feedSse("", wire.slice(0, cut));
    expect(a.frames).toEqual([]);
    const b = feedSse(a.rest, wire.slice(cut));
    expect(b.frames).toEqual([{ event: "delta", text: "你好世界" }]);
    expect(b.rest).toBe("");
  });

  it("单 chunk 多帧粘包 + 尾帧未完整进 rest", () => {
    const f1 = ev({ event: "delta", text: "a" });
    const wire = f1 + ev({ event: "done", finishReason: "stop" }).slice(0, 12);
    const { frames, rest } = feedSse("", wire);
    expect(frames).toEqual([{ event: "delta", text: "a" }]);
    expect(rest.length).toBeGreaterThan(0);
  });

  it(": ping 注释帧忽略且不打断后续帧", () => {
    const { frames, rest } = feedSse("", ": ping\n\n" + ev({ event: "delta", text: "x" }) + ": ping\n");
    expect(frames).toEqual([{ event: "delta", text: "x" }]);
    expect(rest).toBe(": ping\n");
  });

  it("坏 JSON/未知事件/缺字段帧静默丢弃", () => {
    const wire =
      "data: {not json}\n\n" +
      ev({ event: "wat", foo: 1 }) +
      ev({ event: "delta" }) + // 缺 text
      ev({ event: "citations", items: "nope" }) +
      ev({ event: "delta", text: "ok" });
    const { frames } = feedSse("", wire);
    expect(frames).toEqual([{ event: "delta", text: "ok" }] satisfies AskFrame[]);
  });

  it("error 帧保留 code/message/traceId", () => {
    const { frames } = feedSse("", ev({ event: "error", code: "LLM_TIMEOUT", message: "m", traceId: "t9" }));
    expect(frames[0]).toEqual({ event: "error", code: "LLM_TIMEOUT", message: "m", traceId: "t9" });
  });

  // upgrade-ai-chat-window 1.3（S2.6）：done 帧多一带 contextTruncated。
  // 接收侧为投影式（design §0）：缺字段/非布尔一律降级 false，绝不打断已渲染正文。
  it("done.contextTruncated：true/false 原样透传", () => {
    const { frames } = feedSse(
      "",
      ev({ event: "done", finishReason: "answered", contextTruncated: true }) +
        ev({ event: "done", finishReason: "answered", contextTruncated: false }),
    );
    expect(frames).toEqual([
      { event: "done", finishReason: "answered", contextTruncated: true },
      { event: "done", finishReason: "answered", contextTruncated: false },
    ]);
  });

  it("done.contextTruncated：缺字段或非布尔 → false（读旧流不报错）", () => {
    const { frames } = feedSse(
      "",
      ev({ event: "done", finishReason: "stop" }) + ev({ event: "done", finishReason: "stop", contextTruncated: "yes" }),
    );
    expect(frames).toEqual([
      { event: "done", finishReason: "stop", contextTruncated: false },
      { event: "done", finishReason: "stop", contextTruncated: false },
    ]);
  });

  it("done 帧带多余未知键仍成帧（§3.2 禁未知字段是发送侧纪律）", () => {
    const { frames } = feedSse(
      "",
      ev({ event: "done", finishReason: "answered", contextTruncated: true, bogus: 1 }),
    );
    expect(frames).toEqual([{ event: "done", finishReason: "answered", contextTruncated: true }]);
  });
});
