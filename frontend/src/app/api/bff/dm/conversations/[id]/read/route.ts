// add-user-module R4：1:1 转发 POST /api/v1/dm/conversations/[id]/read。
import { forward } from "../../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ id: string }> };

export async function POST(req: Request, ctx: Ctx) {
  const id = encodeURIComponent((await ctx.params).id);
  return forward(req, { path: `/api/v1/dm/conversations/${id}/read`, auth: true, write: true });
}
