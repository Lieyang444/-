// POST /api/bff/articles → 发布文章（auth+write；1:1 登记零业务）。
// 公开读（GET 列表/详情）由页面 RSC 直连后端 permitAll 端点，不走 BFF（attractions 首屏同例）；
// PUT/DELETE 等编辑/删除 UI 落地时再登记对偶路由。
import { forward } from "../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, { path: "/api/v1/articles", auth: true, write: true });
}
