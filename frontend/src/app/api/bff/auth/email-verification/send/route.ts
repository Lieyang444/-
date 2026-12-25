// POST /api/bff/auth/email-verification/send：R12 重发验证链接的薄壳（需会话 + 写门）。
// 上游三种结果（首发 / 已验证 / 有效期内已有票）一律 204，BFF 不分辨也不解释——
// 链接只经后端发信通道出去，永不穿响应体（R12），所以这里连 body 都没有可透传的东西。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, {
    path: "/api/v1/auth/email-verification/send",
    auth: true,
    write: true,
  });
}
