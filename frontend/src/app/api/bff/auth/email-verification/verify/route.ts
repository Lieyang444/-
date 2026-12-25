// POST /api/bff/auth/email-verification/verify：R12 完成验证的薄壳。
// 故意不挂 auth：待验证账户按 R9 拿不到任何会话（login/refresh/me 一律 403），若这里要求会话，
// "完成验证"就没有入口了。write 仍要（POST 走写门）。三类无效票同形 400 VERIFICATION_INVALID，
// 状态码与 code 原样透传，落地页据此出文案，永不解析 message。
import { forward } from "../../../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, {
    path: "/api/v1/auth/email-verification/verify",
    write: true,
  });
}
