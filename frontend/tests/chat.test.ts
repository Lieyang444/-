import { describe, expect, it, vi } from "vitest";
import { ApiError } from "../src/lib/api";
import {
  MAX_IMAGE_BYTES,
  anchorCitations,
  askOnce,
  chatInstantIso,
  deleteSession,
  fallbackBannerKey,
  formatChatTime,
  planUpload,
  questionCodePoints,
  shouldAnnounce,
  shouldFollowScroll,
  showCommunityCta,
  stoppedTurn,
  validateQuestion,
} from "../src/lib/chat";

describe("提问预检（S1.2 码点口径）", () => {
  it("码点口径与 Java codePointCount 对齐", () => {
    expect(questionCodePoints("😀a")).toBe(2); // 代理对 = 1 码点
    expect(questionCodePoints("🇨🇳a")).toBe(3); // 区域指示符序列 = 2 码点（非字素簇）
  });
  it("边界 2/3/2000/2001", () => {
    expect(validateQuestion("aa")).toBe(false);
    expect(validateQuestion("aaa")).toBe(true);
    expect(validateQuestion("a".repeat(2000))).toBe(true);
    expect(validateQuestion("a".repeat(2001))).toBe(false);
  });
});

describe("planUpload（tasks 3.3 压缩预检）", () => {
  it("非 jpg/png 直接拒（不打网络）", () => {
    expect(planUpload({ type: "image/gif", size: 1000 })).toEqual({
      action: "reject",
      copyKey: "auth.err.INVALID_IMAGE",
    });
  });
  it("异常体积（>25MB）拒；10MB 上限仅作口径锚", () => {
    expect(planUpload({ type: "image/png", size: 26 * 1024 * 1024 })).toEqual({
      action: "reject",
      copyKey: "auth.err.IMAGE_TOO_LARGE",
    });
    expect(MAX_IMAGE_BYTES).toBe(10 * 1024 * 1024);
  });
  it(">1.5MB 走压缩；小图直通", () => {
    expect(planUpload({ type: "image/jpeg", size: 11 * 1024 * 1024 }).action).toBe("compress");
    expect(planUpload({ type: "image/png", size: 1_500_001 }).action).toBe("compress");
    expect(planUpload({ type: "image/jpeg", size: 1_500_000 })).toEqual({ action: "upload" });
  });
});

describe("anchorCitations（tasks 3.2 锚点）", () => {
  it("1..count 成锚，越界与 0 保留原文", () => {
    const html = "<p>a [1] b [2] c [3] d [0]</p>";
    const out = anchorCitations(html, 2);
    expect(out).toContain('<a href="#cite-1" data-cite="1">[1]</a>');
    expect(out).toContain('<sup class="cite"><a href="#cite-2" data-cite="2">[2]</a></sup>');
    expect(out).toContain("c [3] d [0]");
  });
  it("无引用时逐字不动", () => {
    expect(anchorCitations("x [1] y", 0)).toBe("x [1] y");
  });
  it("输入为已转义 HTML：不新增可执行面", () => {
    const out = anchorCitations("&lt;script&gt;[1]&lt;/script&gt;", 1);
    expect(out).not.toContain("<script");
    expect(out).toContain("<sup");
  });
});

describe("finishReason 展示态映射", () => {
  it("banner/社区引导", () => {
    expect(fallbackBannerKey("stop")).toBeNull();
    expect(fallbackBannerKey("truncated")).toBe("ask.banner.truncated");
    expect(fallbackBannerKey("moderated")).toBe("ask.banner.moderated");
    expect(fallbackBannerKey("fallback")).toBe("ask.banner.fallback");
    expect(fallbackBannerKey("off_topic")).toBe("ask.banner.offTopic");
    expect(showCommunityCta("fallback")).toBe(true);
    expect(showCommunityCta("off_topic")).toBe(true);
    expect(showCommunityCta("stop")).toBe(false);
  });
});

// —— askOnce：mock fetch 流（无 jsdom，判例 bff.test.ts 纯逻辑口径）——
function streamRes(chunks: string[]): Response {
  const enc = new TextEncoder();
  const body = {
    getReader: () => {
      let i = 0;
      return {
        read: async () =>
          i < chunks.length ? { done: false, value: enc.encode(chunks[i++]) } : { done: true, value: undefined },
      };
    },
  };
  return { ok: true, status: 200, body } as unknown as Response;
}

const ev = (o: Record<string, unknown>) => `data: ${JSON.stringify(o)}\n\n`;

describe("askOnce（S1.3 断流语义收口）", () => {
  it("预检错误 → ApiError（code 透传，供 errCopyKey）", async () => {
    vi.stubGlobal("fetch", async () => ({
      ok: false,
      status: 409,
      json: async () => ({ code: "ASK_IN_PROGRESS", message: "busy" }),
    }));
    await expect(askOnce({ message: "abc" }, {})).rejects.toMatchObject({
      status: 409,
      code: "ASK_IN_PROGRESS",
    });
    vi.unstubAllGlobals();
  });

  it("正常流：meta/delta/citations/done 全回调 + done 收口（含 ping 与任意切点）", async () => {
    const wire =
      ev({ event: "meta", sessionId: "s1", messageId: "m2" }) +
      ": ping\n\n" +
      ev({ event: "delta", text: "Hel" }) +
      ev({ event: "delta", text: "Hel" }) +
      ev({ event: "citations", items: [] }) +
      ev({ event: "done", finishReason: "stop" });
    const chunks = [wire.slice(0, 37), wire.slice(37, 128), wire.slice(128)];
    vi.stubGlobal("fetch", async () => streamRes(chunks));
    const deltas: string[] = [];
    let meta: [string, string] | null = null;
    let cites = -1;
    const outcome = await askOnce(
      { message: "abc" },
      {
        onMeta: (s, m) => (meta = [s, m]),
        onDelta: (t) => deltas.push(t),
        onCitations: (items) => (cites = items.length),
      },
    );
    expect(meta).toEqual(["s1", "m2"]);
    expect(deltas).toEqual(["Hel", "Hel"]);
    expect(cites).toBe(0);
    expect(outcome).toEqual({ kind: "done", finishReason: "stop", contextTruncated: false });
    vi.unstubAllGlobals();
  });

  it("done 帧的 contextTruncated 原样透传给调用方（S2.6）", async () => {
    vi.stubGlobal("fetch", async () =>
      streamRes([ev({ event: "delta", text: "a" }), ev({ event: "done", finishReason: "answered", contextTruncated: true })]),
    );
    await expect(askOnce({ message: "abc" }, {})).resolves.toEqual({
      kind: "done",
      finishReason: "answered",
      contextTruncated: true,
    });
    vi.unstubAllGlobals();
  });

  it("流内 error 帧 → streamError（已收 delta 不回滚）", async () => {
    vi.stubGlobal("fetch", async () =>
      streamRes([ev({ event: "delta", text: "part" }) + ev({ event: "error", code: "LLM_TIMEOUT", message: "x" })]),
    );
    const deltas: string[] = [];
    const outcome = await askOnce({ message: "abc" }, { onDelta: (t) => deltas.push(t) });
    expect(deltas).toEqual(["part"]);
    expect(outcome).toEqual({ kind: "streamError", code: "LLM_TIMEOUT" });
    vi.unstubAllGlobals();
  });

  it("moderated 帧 → moderated 收口", async () => {
    vi.stubGlobal("fetch", async () => streamRes([ev({ event: "moderated", reasonCode: "OUTPUT_MODERATED" })]));
    await expect(askOnce({ message: "abc" }, {})).resolves.toEqual({
      kind: "moderated",
      reasonCode: "OUTPUT_MODERATED",
    });
    vi.unstubAllGlobals();
  });

  it("未见 done 即断流 → networkError（调用方保留已收 + 重试）", async () => {
    vi.stubGlobal("fetch", async () => streamRes([ev({ event: "delta", text: "half" })]));
    await expect(askOnce({ message: "abc" }, {})).resolves.toEqual({ kind: "networkError" });
    vi.unstubAllGlobals();
  });

  it("fetch 抛网络错 → networkError", async () => {
    vi.stubGlobal("fetch", async () => {
      throw new TypeError("down");
    });
    await expect(askOnce({ message: "abc" }, {})).resolves.toEqual({ kind: "networkError" });
    vi.unstubAllGlobals();
  });

  it("ApiError 类形态回归（封套字段齐）", () => {
    const e = new ApiError(429, { code: "ASK_QUOTA_EXCEEDED", message: "m", traceId: "t" });
    expect([e.status, e.code, e.traceId]).toEqual([429, "ASK_QUOTA_EXCEEDED", "t"]);
  });
});

// —— upgrade-ai-chat-window 1.1/3.1：聊天窗可测层 ——
describe("shouldFollowScroll（S9.1 贴底判据）", () => {
  it("贴底（含 0 距与恰好 80px）跟随", () => {
    expect(shouldFollowScroll({ scrollTop: 300, scrollHeight: 800, clientHeight: 500 })).toBe(true);
    expect(shouldFollowScroll({ scrollTop: 220, scrollHeight: 800, clientHeight: 500 })).toBe(true);
  });
  it("上翻离底 81px 起停跟随", () => {
    expect(shouldFollowScroll({ scrollTop: 219, scrollHeight: 800, clientHeight: 500 })).toBe(false);
    expect(shouldFollowScroll({ scrollTop: 0, scrollHeight: 2000, clientHeight: 500 })).toBe(false);
  });
  it("内容未超视口恒视为贴底（scrollHeight == clientHeight）", () => {
    expect(shouldFollowScroll({ scrollTop: 0, scrollHeight: 500, clientHeight: 500 })).toBe(true);
  });
  it("阈值可覆盖（自定义 200px）", () => {
    expect(shouldFollowScroll({ scrollTop: 100, scrollHeight: 800, clientHeight: 500 }, 200)).toBe(true);
  });
});

describe("shouldAnnounce（S9.4 播报节流）", () => {
  it("无历史播报点 → 播报（首个稳定点必达）", () => {
    expect(shouldAnnounce(1000, null)).toBe(true);
  });
  it("距上次 ≥1200ms → 播报；<1200ms → 抑制", () => {
    expect(shouldAnnounce(2200, 1000)).toBe(true);
    expect(shouldAnnounce(2199, 1000)).toBe(false);
  });
  it("阈值可覆盖（慢速设备放宽）", () => {
    expect(shouldAnnounce(1500, 1000, 400)).toBe(true);
  });
});

describe("stoppedTurn（S9.2 停止收尾口径）", () => {
  it("保留已收文本 + stopped 横幅 + 不挂重试", () => {
    expect(stoppedTurn("半句话")).toEqual({
      content: "半句话",
      bannerKey: "ask.banner.stopped",
      retry: null,
    });
  });
  it("零字符也走同一路径（meta 前停止仍要落一条可见消息）", () => {
    expect(stoppedTurn("").bannerKey).toBe("ask.banner.stopped");
  });
});

describe("formatChatTime / chatInstantIso（S9.4 时间显示）", () => {
  it("后端 createdAt 是 UTC 裸串：必须按 UTC 解释，不得被浏览器时区改写", () => {
    // 两端各压一次：跨 UTC±12 的任意 runner 时区都能证伪"当本地时间解析"
    const early = formatChatTime("2026-12-28T00:30:00", "en", "UTC");
    const late = formatChatTime("2026-12-28T23:30:00", "en", "UTC");
    expect(early).toContain("Dec 28, 2026");
    expect(early).toContain("12:30");
    expect(late).toContain("Dec 28, 2026");
    expect(late).toContain("11:30");
  });
  it("zh 与 en 各按 locale 成形", () => {
    expect(formatChatTime("2026-12-28T06:03:00", "zh", "UTC")).toContain("2026");
    expect(formatChatTime("2026-12-28T06:03:00", "zh", "UTC")).toMatch(/06:03|6:03/);
  });
  it("空/坏值不渲染（返回空串而非 Invalid Date）", () => {
    expect(formatChatTime("", "en", "UTC")).toBe("");
    expect(formatChatTime("not-a-date", "en", "UTC")).toBe("");
  });
  it("裸串补 Z 成机器可读瞬时；已带时区的原样透传", () => {
    expect(chatInstantIso("2026-12-28T06:03:00.123")).toBe("2026-12-28T06:03:00.123Z");
    expect(chatInstantIso("2026-12-28T06:03:00Z")).toBe("2026-12-28T06:03:00Z");
    expect(chatInstantIso("")).toBe("");
  });
});

describe("deleteSession（S2.7 写面）", () => {
  it("DELETE 走 /api/bff/chat/sessions/{id}，带写门头，204 空体解析为 undefined", async () => {
    const calls: { url: string; method: string; headers: Headers }[] = [];
    vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
      calls.push({
        url,
        method: (init.method ?? "GET").toUpperCase(),
        headers: new Headers(init.headers),
      });
      return { ok: true, status: 204, text: async () => "" };
    });
    // apiFetch 对空体统一给 null（既有契约），调用方不读返回值
    await expect(deleteSession("s/1")).resolves.toBeNull();
    expect(calls[0].url).toBe("/api/bff/chat/sessions/s%2F1");
    expect(calls[0].method).toBe("DELETE");
    expect(calls[0].headers.get("x-bff-client")).toBe("1");
    vi.unstubAllGlobals();
  });

  it("404 同形上抛 ApiError(SESSION_NOT_FOUND)（非本人=不存在，防探测）", async () => {
    vi.stubGlobal("fetch", async () => ({
      ok: false,
      status: 404,
      text: async () => JSON.stringify({ code: "SESSION_NOT_FOUND", message: "gone" }),
    }));
    await expect(deleteSession("s9")).rejects.toMatchObject({ status: 404, code: "SESSION_NOT_FOUND" });
    vi.unstubAllGlobals();
  });
});
