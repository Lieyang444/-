// POST/DELETE /api/bff/attractions/[slug]/favorite → 景点收藏/取消（auth:true, write:true）。
// 后端 201 首次 / 200 幂等重放，BFF 不折叠差异；前端 adapter 只认最终态。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ slug: string }> };

const upstream = async (ctx: Ctx) =>
  `/api/v1/attractions/${encodeURIComponent((await ctx.params).slug)}/favorite`;

export async function POST(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}

export async function DELETE(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}
