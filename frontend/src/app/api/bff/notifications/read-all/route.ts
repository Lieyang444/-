// add-user-module R4：1:1 转发 /api/v1/notifications/read-all（BFF 零业务，仅登记路径与写门）。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, { path: "/api/v1/notifications/read-all", auth: true, write: true });
}
