// /settings/password（add-account-security 4.1）：RSC 壳出表单，会话裁决交客户端结算——
// 与 /login /register 同一取舍：at 的 Path=/api/bff、rt 的 Path=/api/bff/auth，
// 浏览器访问页面路由连 Cookie 都不发，服务端读到的永远是"匿名"（见 add-auth-pages design.md）。
import { PasswordForm } from "../../../components/PasswordForm";

export const dynamic = "force-dynamic";

export default function PasswordSettingsPage() {
  return <PasswordForm />;
}
