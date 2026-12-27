// DELETE /api/bff/attraction-comments/[commentId] → 景点评论软删（auth:true, write:true，作者门在后端）。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ commentId: string }> };

export async function DELETE(req: Request, ctx: Ctx) {
  const { commentId } = await ctx.params;
  return forward(req, { path: `/api/v1/attraction-comments/${encodeURIComponent(commentId)}`, auth: true, write: true });
}
