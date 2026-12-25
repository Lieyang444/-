// add-account-security 4.x 客户端契约（纯逻辑，node 环境即可；渲染由 next build + 浏览器走查覆盖，
// 与 add-account-profile 3.2/3.3 同一取舍）。锁的是三件事：打的路径与 body 形状、
// 403 EMAIL_UNVERIFIED 的可判定性（提示条的唯一依据）、新 code 在字典里有键（A1 永不解析 message）。
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "../src/lib/api";
import { en } from "../src/lib/copy/en";
import {
  changePassword,
  isUnverifiedError,
  resendVerificationLink,
  verificationToken,
  verifyEmail,
} from "../src/lib/account";

afterEach(() => vi.unstubAllGlobals());

/** 记录请求并回执一个响应；204 走空 body（后端成功码就是 204 无体）。 */
function stubFetch(status: number, body?: unknown) {
  const seen: { url: string; init: RequestInit }[] = [];
  const fetchStub = vi.fn(async (input: RequestInfo | URL, init: RequestInit = {}) => {
    seen.push({ url: String(input), init });
    return new Response(body === undefined ? null : JSON.stringify(body), { status });
  });
  vi.stubGlobal("fetch", fetchStub);
  return seen;
}

describe("verificationToken（?token= 的形态闸门）", () => {
  const ok = "a".repeat(64);
  it("64 位小写 hex 原样放行", () => {
    expect(verificationToken(ok)).toBe(ok);
  });
  it("大小写混合 / 短一位 / 空串一律 null", () => {
    expect(verificationToken("A".repeat(64))).toBeNull();
    expect(verificationToken("a".repeat(63))).toBeNull();
    expect(verificationToken("")).toBeNull();
  });
  it("searchParams 的数组形只取首个，非字符串同样拒", () => {
    expect(verificationToken([ok, "b".repeat(64)])).toBe(ok);
    expect(verificationToken(undefined)).toBeNull();
  });
});

describe("changePassword（R11 BFF 薄壳）", () => {
  it("打对路径、body 只有两个字段、带写门头、204 即成功", async () => {
    const seen = stubFetch(204);
    await expect(changePassword("old-pass-1", "new-pass-2")).resolves.toBeUndefined();
    expect(seen).toHaveLength(1);
    expect(seen[0].url).toBe("/api/bff/auth/password/change");
    const init = seen[0].init;
    expect(init.method).toBe("POST");
    expect(new Headers(init.headers).get("x-bff-client")).toBe("1");
    expect(JSON.parse(String(init.body))).toEqual({ currentPassword: "old-pass-1", newPassword: "new-pass-2" });
  });
  it("旧密码错 → 抛 INVALID_CREDENTIALS（文案由字典按 code 取，不解析 message）", async () => {
    stubFetch(401, { code: "INVALID_CREDENTIALS", message: "Incorrect email or password." });
    await expect(changePassword("wrong", "new-pass-2")).rejects.toMatchObject({
      status: 401, code: "INVALID_CREDENTIALS",
    });
  });
});

describe("verifyEmail / resendVerificationLink（R12）", () => {
  const token = "b".repeat(64);
  it("verify 匿名可达：不带任何 Authorization，body 只有 token", async () => {
    const seen = stubFetch(204);
    await expect(verifyEmail(token)).resolves.toBeUndefined();
    expect(seen[0].url).toBe("/api/bff/auth/email-verification/verify");
    expect(new Headers(seen[0].init.headers).get("Authorization")).toBeNull();
    expect(JSON.parse(String(seen[0].init.body))).toEqual({ token });
  });
  it("三类无效票同形 → 抛 VERIFICATION_INVALID", async () => {
    stubFetch(400, { code: "VERIFICATION_INVALID", message: "This verification link is no longer usable." });
    await expect(verifyEmail(token)).rejects.toMatchObject({ status: 400, code: "VERIFICATION_INVALID" });
  });
  it("send 204 → 'sent'（三种上游结果在客户端就是同一个词）", async () => {
    const seen = stubFetch(204);
    await expect(resendVerificationLink()).resolves.toBe("sent");
    expect(seen[0].url).toBe("/api/bff/auth/email-verification/send");
  });
  it("send 403 EMAIL_UNVERIFIED → 'unverified'（无会话可发，不当异常炸 UI）", async () => {
    stubFetch(403, { code: "EMAIL_UNVERIFIED", message: "Please verify your email before continuing." });
    await expect(resendVerificationLink()).resolves.toBe("unverified");
  });
  it("send 429 上抛（限流是真信号，得让用户看见 RATE_LIMITED）", async () => {
    stubFetch(429, { code: "RATE_LIMITED", message: "Too many requests." });
    await expect(resendVerificationLink()).rejects.toMatchObject({ status: 429, code: "RATE_LIMITED" });
  });
});

describe("isUnverifiedError（提示条的唯一判据）", () => {
  const err = (status: number, code: string) => new ApiError(status, { code, message: "x" });
  it("403 + EMAIL_UNVERIFIED 为真", () => {
    expect(isUnverifiedError(err(403, "EMAIL_UNVERIFIED"))).toBe(true);
  });
  it("其余 403（FORBIDDEN）与 401 都不算", () => {
    expect(isUnverifiedError(err(403, "FORBIDDEN"))).toBe(false);
    expect(isUnverifiedError(err(401, "AUTH_REQUIRED"))).toBe(false);
    expect(isUnverifiedError(new Error("boom"))).toBe(false);
  });
});

describe("新 code 的字典键（A1 + tasks 9.3）", () => {
  it("VERIFICATION_INVALID 有专属文案，不落到 generic", () => {
    expect(en["auth.err.VERIFICATION_INVALID"]).toBeTruthy();
  });
  it("改密页 / 验证页 / 提示条的键都在册", () => {
    for (const key of [
      "password.title", "password.subtitle", "password.current", "password.new",
      "password.submit", "password.submitting", "password.done", "password.needAuth",
      "verify.title", "verify.checking", "verify.done", "verify.invalid", "verify.signIn",
      "auth.verify.banner", "auth.verify.resend", "auth.verify.resent", "auth.verify.noSession",
    ] as const) {
      expect(en[key]).toBeTruthy();
    }
  });
});
