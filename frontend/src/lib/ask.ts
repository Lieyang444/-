// qa spec §3.2 SSE 帧契约的浏览器侧解析（纯函数，无 DOM——tests/ask-sse.test.ts 直测）：
// 每事件一行 `data: <json>` + 空行；`: ping` 为注释帧（心跳，忽略）；事件类型在 JSON 的 event 字段。
// 健壮性口径：坏帧/未知事件静默丢弃（契约漂移不能打挂已渲染正文），协议级完整性由 AskFlowTest 后端侧锁。
export interface CitationItem {
  sourceType: string;
  sourceId: string;
  title: string;
  slug: string;
  score: number;
}

export type AskFrame =
  | { event: "meta"; sessionId: string; messageId: string }
  | { event: "delta"; text: string }
  | { event: "citations"; items: CitationItem[] }
  // contextTruncated：本轮装配 Prompt 时确有消息被 10 条窗口丢弃（qa S2.6）。
  // 接收侧投影式：缺字段/非布尔降级 false（design §0），旧流读新前端不报错。
  | { event: "done"; finishReason: string; contextTruncated: boolean }
  | { event: "moderated"; reasonCode: string }
  | { event: "error"; code: string; message: string; traceId?: string };

export interface SseFeed {
  frames: AskFrame[];
  /** 未凑齐一帧的尾部字节（粘包/半包都要等下一个 chunk，不能丢） */
  rest: string;
}

/** 半包容忍：buffer(上次 rest) + 本次 chunk → 完整帧序列 + 新 rest。 */
export function feedSse(buffer: string, chunk: string): SseFeed {
  const combined = buffer + chunk;
  const pieces = combined.split("\n\n");
  const rest = pieces.pop() ?? "";
  const frames: AskFrame[] = [];
  for (const piece of pieces) {
    const f = parseBlock(piece);
    if (f) frames.push(f);
  }
  return { frames, rest };
}

function parseBlock(block: string): AskFrame | null {
  const dataLines: string[] = [];
  for (const line of block.split("\n")) {
    if (line === "") continue;
    if (line.startsWith(":")) continue; // 注释帧（ping）
    if (line.startsWith("data:")) {
      let v = line.slice(5);
      if (v.startsWith(" ")) v = v.slice(1); // SSE 规范：恰好吃掉一个前导空格
      dataLines.push(v);
    }
    // event:/id:/retry: 字段本契约不使用（类型在 JSON 内），出现即忽略
  }
  if (dataLines.length === 0) return null;
  let json: unknown;
  try {
    json = JSON.parse(dataLines.join("\n"));
  } catch {
    return null;
  }
  return narrowFrame(json);
}

function narrowFrame(j: unknown): AskFrame | null {
  if (typeof j !== "object" || j === null) return null;
  const o = j as Record<string, unknown>;
  const str = (v: unknown): v is string => typeof v === "string";
  switch (o.event) {
    case "meta":
      return str(o.sessionId) && str(o.messageId)
        ? { event: "meta", sessionId: o.sessionId, messageId: o.messageId }
        : null;
    case "delta":
      return str(o.text) ? { event: "delta", text: o.text } : null;
    case "citations":
      return Array.isArray(o.items)
        ? { event: "citations", items: o.items as CitationItem[] }
        : null;
    case "done":
      return str(o.finishReason)
        ? { event: "done", finishReason: o.finishReason, contextTruncated: o.contextTruncated === true }
        : null;
    case "moderated":
      return str(o.reasonCode) ? { event: "moderated", reasonCode: o.reasonCode } : null;
    case "error":
      return str(o.code) && str(o.message)
        ? { event: "error", code: o.code, message: o.message, traceId: str(o.traceId) ? o.traceId : undefined }
        : null;
    default:
      return null;
  }
}
