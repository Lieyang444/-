// POST /api/bff/auth/login → 后端 login；token 剥写入 Cookie（S2.1 BFF 侧）。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, { path: "/api/v1/auth/login", write: true, tokenIssue: true });
}
