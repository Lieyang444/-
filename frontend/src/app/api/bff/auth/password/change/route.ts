// POST /api/bff/auth/password/change：R11 改密薄壳（后端 204 时已吊销该用户全部 refresh 族）。
// sessionEndOnSuccess：2xx → 清 at/rt（与 logout 同一清理路径），401（旧密码不符）按业务失败原样回，
// 不进静默刷新重放。页面据此清会话并跳 /login（tasks 4.1）。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, {
    path: "/api/v1/auth/password/change",
    auth: true,
    write: true,
    sessionEndOnSuccess: true,
  });
}
