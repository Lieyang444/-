// /register（add-auth-pages 3.2）：与 /login 完全同构 —— next 白名单收敛、会话裁决落点、
// 互跳带上下文，三项语义一致（S10.2 / S10.4）。
import { AuthPageShell } from "../../components/AuthPageShell";
import { safeNext } from "../../lib/next";

export default async function RegisterPage({
  searchParams,
}: {
  searchParams: Promise<{ next?: string | string[] }>;
}) {
  const { next } = await searchParams;
  return <AuthPageShell mode="register" target={safeNext(next) ?? "/"} />;
}
