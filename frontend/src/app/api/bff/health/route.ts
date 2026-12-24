// 1:1 登记：GET /api/bff/health → 后端 /api/v1/health（规则全在 server/bff.ts）。
import { forward } from "../../../../server/bff";

export const dynamic = "force-dynamic";

export function GET(req: Request) {
  return forward(req, { path: "/api/v1/health" });
}
