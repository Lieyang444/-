// GET /api/bff/auth/me → 后端 me（R5：契约路径是 /api/v1/auth/me，非 users）；at 失效走单飞刷新重放。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

export function GET(req: Request) {
  return forward(req, { path: "/api/v1/auth/me", auth: true });
}
