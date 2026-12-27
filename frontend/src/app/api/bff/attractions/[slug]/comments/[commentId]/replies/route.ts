// GET /api/bff/attractions/[slug]/comments/[commentId]/replies → 回复分页（auth:false，公开读）。
import { forward } from "../../../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ slug: string; commentId: string }> };

export async function GET(req: Request, ctx: Ctx) {
  const { slug, commentId } = await ctx.params;
  return forward(req, {
    path: `/api/v1/attractions/${encodeURIComponent(slug)}/comments/${encodeURIComponent(commentId)}/replies`,
    auth: false,
  });
}
