// GET /api/bff/attractions/[slug]/engagement → 景点参与面公开读（auth:false，游客 favorited=false）。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ slug: string }> };

export async function GET(req: Request, ctx: Ctx) {
  const { slug } = await ctx.params;
  return forward(req, { path: `/api/v1/attractions/${encodeURIComponent(slug)}/engagement` });
}
