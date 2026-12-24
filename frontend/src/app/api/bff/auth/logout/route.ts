// POST /api/bff/auth/logout：后端全端下线（204 幂等）；BFF 必清双 Cookie（S4.x）。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, { path: "/api/v1/auth/logout", write: true, logout: true });
}
