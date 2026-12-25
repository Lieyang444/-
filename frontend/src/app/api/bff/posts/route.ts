// GET /api/bff/posts → 帖子列表读面（community R12；1:1 路径登记，零业务）。
// auth:false —— 后端已把这条路径登记进 SecurityConfig.PERMIT_ALL_GET（注意 Ant 通配 `/api/v1/posts/*`
//   匹配不到零尾段的 `/api/v1/posts`，两行都得在）；BFF 再挂一道 auth 就成了第二把锁：
//   游客在 BFF 吃 401，后端那条放行永远等不到请求（posts/[id]/comments GET 同机理）。
// 上游路径就是 /api/v1/posts 本身（零尾段，与 /posts/[id]/… 那三条登记互不相干）。
// 分页参数 page/size/cursor 由 forward 原样透传（bff.ts:158 拼 url.search）：BFF 既不解释分页，
// 也不碰游标——游标是 HMAC 签名的不透明串，经手重新编码一次就当场作废。
import { forward } from "../../../../server/bff";

export const dynamic = "force-dynamic";

export function GET(req: Request) {
  return forward(req, { path: "/api/v1/posts", auth: false });
}
