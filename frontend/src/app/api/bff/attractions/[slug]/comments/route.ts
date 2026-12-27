// GET/POST /api/bff/attractions/[slug]/comments → 顶层评论分页 / 发评论（GET auth:false，POST auth:true+write:true）。
// 分页查询串由 forward 原样透传，BFF 不解释 page/size。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ slug: string }> };

const upstream = async (ctx: Ctx) =>
  `/api/v1/attractions/${encodeURIComponent((await ctx.params).slug)}/comments`;

export async function GET(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: false });
}

export async function POST(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}
