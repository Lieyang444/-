// add-user-module R4：1:1 转发 GET|POST /api/v1/dm/conversations/[id]/messages。
import { forward } from "../../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ id: string }> };
const upstream = async (ctx: Ctx) =>
  `/api/v1/dm/conversations/${encodeURIComponent((await ctx.params).id)}/messages`;

export async function GET(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true });
}

export async function POST(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}
