// POST /api/bff/auth/register → 后端 register；token 剥写入 Cookie（S1.1 BFF 侧）。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, { path: "/api/v1/auth/register", write: true, tokenIssue: true });
}
