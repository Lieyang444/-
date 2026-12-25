// GET /api/bff/posts/[id]/engagement → 我的投票态 + 收藏态（community spec R7/R8；1:1 登记零业务）。
// 只有 GET，且 auth:true 是刻意的：这个端点回答的就是"我"投过没有，游客来问后端只能给全 null，
// 而前端 D3 的取数顺序本来就是 fetchMe() 命中才发这一枪——在 BFF 先 401 省一次上游 RTT。
// 不挂 write：读面不该要求 x-bff-client（挂了会把纯读请求挡成 403）。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ id: string }> };

const upstream = async (ctx: Ctx) => `/api/v1/posts/${encodeURIComponent((await ctx.params).id)}/engagement`;

export async function GET(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true });
}
