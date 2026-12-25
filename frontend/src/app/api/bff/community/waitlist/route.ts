// POST /api/bff/community/waitlist → 留邮箱（community spec R2；1:1 登记零业务）。
// auth:false 是这条登记的全部意义：社区还没账号，正是最该收邮箱的时候——
// 挂上 auth:true 会让游客在 BFF 就吃 401，后端那条 PERMIT_ALL 放行永远等不到请求。
// write:true 照旧（写门与登录态无关，是 CSRF 双保险）。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, { path: "/api/v1/community/waitlist", auth: false, write: true });
}
