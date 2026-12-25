// GET/POST /api/bff/posts/[id]/comments → 顶层评论分页 / 发评论（community spec R6；1:1 登记零业务）。
// 两个方法的 auth 相反，这就是这条登记的全部内容：
//   GET  auth:false —— 后端把评论读面放进 PERMIT_ALL_GET，挂上 auth 游客会在 BFF 吃 401，
//        后端那条放行永远等不到请求（community/waitlist 同机理的反面）；
//   POST auth:true + write:true —— 发评论必须有身份，写门与登录态无关。
// 分页查询串由 forward 原样透传（url.search 拼接），BFF 不解释 page/size。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ id: string }> };

const upstream = async (ctx: Ctx) => `/api/v1/posts/${encodeURIComponent((await ctx.params).id)}/comments`;

export async function GET(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: false });
}

export async function POST(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}
