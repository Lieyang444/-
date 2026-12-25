// /login（add-auth-pages 3.1；契约 S10.1/S10.2/S10.4）：RSC 壳出首屏表单，会话裁决交客户端结算。
// 本页面**不判会话**：at 的 Path=/api/bff、rt 的 Path=/api/bff/auth（specs/bff-credentials），
// 浏览器访问本页连 Cookie 头都不发，服务端读到的永远是"匿名"——判定只能由 AuthForm 挂载后
// 经 /api/bff/auth/me 完成（见 change 的 design.md 首节）。
// next 只能经 safeNext 收敛后才允许成为跳转目标：外部主机名与伪协议在这里就被判 null。
// changed（add-account-security 4.1）：改密成功 → BFF 已清 Cookie → 送回这里时说明为什么被登出。
// 该参数只当布尔标志用，值本身绝不进 DOM（渲染的是固定文案）。
import { AuthPageShell } from "../../components/AuthPageShell";
import { t } from "../../lib/copy";
import { safeNext } from "../../lib/next";

export default async function LoginPage({
  searchParams,
}: {
  searchParams: Promise<{ next?: string | string[]; changed?: string | string[] }>;
}) {
  const { next, changed } = await searchParams;
  const notice = changed ? t("password.done", undefined, "en") : undefined;
  return <AuthPageShell mode="login" target={safeNext(next) ?? "/"} notice={notice} />;
}
