// GET/POST /api/bff/todos → todo 列表读面 + 创建写面（add-todo-list tasks 4.2；1:1 登记零业务）。
// auth:true —— Todo 全私有（spec §1：userId 只从 JWT 来），后端 SecurityConfig 没给 todo 任何
//   PERMIT_ALL_GET，游客打到后端也是 401；BFF 这道 auth 不是"第二把锁"（posts/route.ts 那条
//   反对意见的前提是后端有放行，这里没有），而是让游客请求根本不出 BFF。
// POST 挂 write:true —— CSRF 写门（§4.2）：缺 x-bff-client 头 403 BFF_CLIENT_REQUIRED，不打后端。
// 查询串 status/limit/cursor 由 forward 原样透传（bff.ts 拼 url.search）：游标是 HMAC 签名的
//   不透明串，BFF 经手重新编码一次就当场作废。
import { forward } from "../../../../server/bff";

export const dynamic = "force-dynamic";

export function GET(req: Request) {
  return forward(req, { path: "/api/v1/todos", auth: true });
}

export function POST(req: Request) {
  return forward(req, { path: "/api/v1/todos", auth: true, write: true });
}
