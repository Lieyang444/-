// 改密与邮箱验证的浏览器侧动作（add-account-security 4.x）。
// 与 lib/session.ts 同一分层：只认 status 与 code，永不解析 message（A1）；token 全程不进浏览器，
// 这里出现 token 的地方只有邮箱里那枚**一次性验证票**——它不是会话凭据，30 分钟且一次即烧。
import { apiFetch, ApiError } from "./api";

/** 与后端 EmailVerificationService 的签发口径同源：32 字节的小写 hex。 */
const TOKEN_HEX = /^[0-9a-f]{64}$/;

/**
 * `?token=` 的形态闸门（/verify-email 服务端第一步）。
 * 不合形就不发请求、也不把那串字符带进任何状态里：省一次匿名端点的额度，
 * 也避免把任意外部字符串交给下游渲染。数组形只取首个（与 safeNext 同一处理）。
 */
export function verificationToken(raw: string | string[] | undefined): string | null {
  const v = Array.isArray(raw) ? raw[0] : raw;
  return typeof v === "string" && TOKEN_HEX.test(v) ? v : null;
}

/** 403 + EMAIL_UNVERIFIED 是"未验证"的唯一可判定信号（`me` 契约不新增字段，见 tasks 4.3）。 */
export function isUnverifiedError(e: unknown): boolean {
  return e instanceof ApiError && e.status === 403 && e.code === "EMAIL_UNVERIFIED";
}

/** R11 改密。成功 204 无体；BFF 已在 2xx 时清掉 at/rt，调用方随后必须把会话当已死处理。 */
export async function changePassword(currentPassword: string, newPassword: string): Promise<void> {
  await apiFetch<void>("/auth/password/change", {
    method: "POST",
    body: JSON.stringify({ currentPassword, newPassword }),
  });
}

/** R12 verify：故意不带会话（待验证账户按 R9 拿不到任何 token），三类无效票同形 400。 */
export async function verifyEmail(token: string): Promise<void> {
  await apiFetch<void>("/auth/email-verification/verify", {
    method: "POST",
    body: JSON.stringify({ token }),
  });
}

/**
 * R12 send 的两种可观察结果：
 * - `sent`：上游 204（首发 / 已验证 / 有效期内已有票三种语义在客户端就是同一个词，也不该有探测面）
 * - `unverified`：403，当前这趟请求根本没有可用会话去发信（开关开启后注册的账户拿不到 token）
 * 其余（429 限流、上游故障）向上抛，由调用方按 code 出文案——限流被咽掉就是"点了没反应"。
 */
export type ResendOutcome = "sent" | "unverified";

export async function resendVerificationLink(): Promise<ResendOutcome> {
  try {
    await apiFetch<void>("/auth/email-verification/send", { method: "POST", body: "{}" });
    return "sent";
  } catch (e) {
    if (isUnverifiedError(e)) return "unverified";
    throw e;
  }
}
