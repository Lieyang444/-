// POST /api/bff/auth/refresh：rt Cookie 换发双 Cookie（204，无 body）。
// 内部自动刷新（at 过期重放）在 server/bff.ts 单飞实现，不经此路由。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, { path: "/api/v1/auth/refresh", write: true, refreshRotate: true });
}
