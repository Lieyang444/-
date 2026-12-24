// GET /api/bff/attractions?city=&tag=&cursor= → 公开列表（仅"加载更多"用；首屏由 RSC 直连）。
import { forward } from "../../../../server/bff";

export const dynamic = "force-dynamic";

export function GET(req: Request) {
  return forward(req, { path: "/api/v1/attractions" });
}
