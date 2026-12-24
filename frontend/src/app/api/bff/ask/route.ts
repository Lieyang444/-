// POST /api/bff/ask → 后端 SSE 问答流：auth + 写门 + 不缓冲透传（qa spec S1.1 / §4.1）。
import { forward } from "../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, { path: "/api/v1/ask", auth: true, write: true, sse: true });
}
