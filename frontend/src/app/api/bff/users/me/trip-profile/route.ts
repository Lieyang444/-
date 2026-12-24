// GET|PATCH /api/bff/users/me/trip-profile → 后端 R6（S6 全场景，BFF 侧仅登记路径零业务）。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

export function GET(req: Request) {
  return forward(req, { path: "/api/v1/users/me/trip-profile", auth: true });
}

export function PATCH(req: Request) {
  return forward(req, { path: "/api/v1/users/me/trip-profile", auth: true, write: true });
}
