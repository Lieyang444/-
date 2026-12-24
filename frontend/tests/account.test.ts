// add-account-profile 3.2/3.3 客户端契约（纯逻辑，node 环境即可；UI 渲染由 build+浏览器 E2E 覆盖）。
import { afterEach, describe, expect, it, vi } from "vitest";
import { en } from "../src/lib/copy/en";
import { zh } from "../src/lib/copy/zh";
import { errCopyKey, fetchMe } from "../src/lib/session";
import { TRACK_EVENTS } from "../src/lib/track";

afterEach(() => vi.unstubAllGlobals());

describe("A5 埋点白名单", () => {
  it("proposal 登记的 5 事件逐字在册（未登记事件编译失败的名单本身）", () => {
    for (const e of ["auth_register", "auth_login_success", "auth_login_fail", "auth_logout", "profile_save"]) {
      expect(TRACK_EVENTS).toContain(e);
    }
  });
});

describe("A1 错误映射（code→key，永不解析 message）", () => {
  it("已登记 code 命中专属文案 key", () => {
    expect(errCopyKey("INVALID_CREDENTIALS")).toBe("auth.err.INVALID_CREDENTIALS");
    expect(errCopyKey("REFRESH_REUSED")).toBe("auth.err.REFRESH_REUSED");
    expect(errCopyKey("RATE_LIMITED")).toBe("auth.err.RATE_LIMITED");
  });
  it("未登记 code 回落 generic", () => {
    expect(errCopyKey("CITY_UNKNOWN")).toBe("auth.err.generic");
    expect(errCopyKey("")).toBe("auth.err.generic");
  });
});

describe("fetchMe（token 永不进浏览器，401 即匿名）", () => {
  function stub(status: number, body: unknown) {
    return vi.fn(async () => new Response(JSON.stringify(body), {
      status, headers: { "content-type": "application/json" },
    }));
  }
  it("200 → 平铺 Me", async () => {
    vi.stubGlobal("fetch", stub(200, { id: "u1", email: "a@b.c", createdAt: "x" }));
    await expect(fetchMe()).resolves.toEqual({ id: "u1", email: "a@b.c", createdAt: "x" });
  });
  it("401（BFF 判死会话）→ null 匿名语义", async () => {
    vi.stubGlobal("fetch", stub(401, { code: "AUTH_REQUIRED", message: "Authentication is required." }));
    await expect(fetchMe()).resolves.toBeNull();
  });
  it("非 401 错误上抛（不吞 429/5xx）", async () => {
    vi.stubGlobal("fetch", stub(429, { code: "RATE_LIMITED", message: "Too many requests. Please slow down." }));
    await expect(fetchMe()).rejects.toMatchObject({ status: 429, code: "RATE_LIMITED" });
  });
});

describe("字典全量 key（tasks 3.3）", () => {
  it("8 城 × {en,zh} 逐城在册", () => {
    for (const c of ["CN-BJ", "CN-SH", "CN-XA", "CN-CD", "CN-CQ", "CN-HZ", "CN-GZ", "CN-SZ"] as const) {
      expect(en[`city.${c}`]).toBeTruthy();
      expect(zh[`city.${c}`]).toBeTruthy();
    }
  });
});
