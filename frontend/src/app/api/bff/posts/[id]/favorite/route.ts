// POST/DELETE /api/bff/posts/[id]/favorite → 收藏 / 取消收藏（community spec R8；1:1 登记零业务）。
// 后端 POST 幂等（201 首次 / 200 重复，带 alreadyFavorited），BFF 不折叠这个差异——
// 收藏态以服务端返回值为准（前端 commitFavorite 只认它），这里多裁一次反而多一处会漂移的口径。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ id: string }> };

const upstream = async (ctx: Ctx) => `/api/v1/posts/${encodeURIComponent((await ctx.params).id)}/favorite`;

export async function POST(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}

export async function DELETE(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}
