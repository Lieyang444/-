// GET /api/bff/comments/[id]/replies → 某条顶层评论的回复分页（community spec R6；1:1 登记零业务）。
// auth:false：回复和顶层评论同为公开读面，游客能读完整评论区（design D7 只把写入口拦到 /login）。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ id: string }> };

const upstream = async (ctx: Ctx) => `/api/v1/comments/${encodeURIComponent((await ctx.params).id)}/replies`;

export async function GET(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: false });
}
