// PUT/DELETE /api/bff/posts/[id]/vote → 投票 / 撤票（community spec R7；1:1 登记零业务）。
// 赞↔踩互斥切换在前端合成成"一次 PUT"（engagement.ts 的 voteAction 只按当前侧裁 HTTP 语义），
// 所以这里不需要第二个方法面。auth:true 是这条登记的前提（投票必须有身份），write:true 照旧。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ id: string }> };

// Next 已解码 params，原样拼接会把查询符/点段注入上游 URL（admin/[...path] 同纪律）。
const upstream = async (ctx: Ctx) => `/api/v1/posts/${encodeURIComponent((await ctx.params).id)}/vote`;

export async function PUT(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}

export async function DELETE(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}
