// 社区 P1 占位层（community spec R2/R5）：waitlist 提交封装 + 输入侧形状判据。
// 与 articles 同一封套族（{code,message,data}），拆解仍走 parseResponse，页面零散装 unwrap。
import { afterEach, describe, expect, it, vi } from "vitest";
import { joinWaitlist, trimWaitlistEmail, waitlistEmailError } from "../src/lib/community";

interface Call {
  url: string;
  init: RequestInit;
}

let calls: Call[] = [];

function stubFetch(body: unknown, status = 200) {
  calls = [];
  vi.stubGlobal("fetch", async (input: string | URL | Request, init: RequestInit = {}) => {
    calls.push({ url: String(input), init });
    return new Response(JSON.stringify(body), {
      status,
      headers: { "content-type": "application/json; charset=utf-8" },
    });
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("trimWaitlistEmail / waitlistEmailError（提交前的即时反馈，不是后端校验的复制品）", () => {
  it("首尾空白在送后端前就去掉（后端也会规范化，这里只是让幂等判定不因空格而失真）", () => {
    expect(trimWaitlistEmail("  Traveler@X.com  ")).toBe("Traveler@X.com");
  });

  it("形状判据与后端同一条：缺 @ / 缺域名点 / 内含空格都算非法", () => {
    expect(waitlistEmailError("")).toBe("community.err.email");
    expect(waitlistEmailError("   ")).toBe("community.err.email");
    expect(waitlistEmailError("not-an-email")).toBe("community.err.email");
    expect(waitlistEmailError("a@b")).toBe("community.err.email");
    expect(waitlistEmailError("sp ace@x.com")).toBe("community.err.email");
  });

  it("合法邮箱返回 null（大小写与长度都不在前端裁决）", () => {
    expect(waitlistEmailError("Traveler@Example.COM")).toBeNull();
    expect(waitlistEmailError("  a.b+c@d.co  ")).toBeNull();
  });
});

describe("joinWaitlist（公开写：不依赖会话，只挂写门头）", () => {
  it("POST /api/bff/community/waitlist + x-bff-client:1，201 封套拆出 alreadyOnList=false", async () => {
    stubFetch({ code: "OK", message: "success", data: { alreadyOnList: false } }, 201);
    await expect(joinWaitlist("  Traveler@X.com  ")).resolves.toEqual({ alreadyOnList: false });
    expect(calls[0].url).toBe("/api/bff/community/waitlist");
    expect(calls[0].init.method).toBe("POST");
    expect(new Headers(calls[0].init.headers).get("x-bff-client")).toBe("1");
    expect(calls[0].init.body).toBe(JSON.stringify({ email: "Traveler@X.com" }));
  });

  it("重复提交（200 + alreadyOnList=true）不是错误：走同一条拆封路径", async () => {
    stubFetch({ code: "OK", message: "success", data: { alreadyOnList: true } }, 200);
    await expect(joinWaitlist("dup@x.com")).resolves.toEqual({ alreadyOnList: true });
  });

  it("封套形状不符（无 data）抛错而非静默当作已加入", async () => {
    stubFetch({ code: "OK", message: "success" }, 201);
    await expect(joinWaitlist("x@y.com")).rejects.toThrow();
  });
});
