// /login（add-auth-pages 3.1；契约 S10.1/S10.2/S10.4）：RSC 壳出首屏表单，会话裁决交客户端结算。
// 本页面**不判会话**：at 的 Path=/api/bff、rt 的 Path=/api/bff/auth（specs/bff-credentials），
// 浏览器访问本页连 Cookie 头都不发，服务端读到的永远是"匿名"——判定只能由 AuthForm 挂载后
// 经 /api/bff/auth/me 完成（见 change 的 design.md 首节）。
// next 只能经 safeNext 收敛后才允许成为跳转目标：外部主机名与伪协议在这里就被判 null。
import { AuthPageShell } from "../../components/AuthPageShell";
import { safeNext } from "../../lib/next";

export default async function LoginPage({
  searchParams,
}: {
  searchParams: Promise<{ next?: string | string[] }>;
}) {
  const { next } = await searchParams;
  return <AuthPageShell mode="login" target={safeNext(next) ?? "/"} />;
}
