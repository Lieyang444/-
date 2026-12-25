// add-auth-pages 2.1：`?next=` 回跳白名单（open redirect 防线，契约见 specs/auth R10 / S10.4）。
// 规则：只接受同源根相对路径 —— 以 "/" 开头、第二字符非 "/" 且非 "\"、不含协议方案。
// query/hash 里出现的 "//" 不属危险形态（它已被首个 "/" 锚定为路径的一部分），原样保留。
import { describe, expect, it } from "vitest";
import { safeNext } from "../src/lib/next";

describe("safeNext（同源根相对路径白名单）", () => {
  it("普通站内路径原样放行", () => {
    expect(safeNext("/profile")).toBe("/profile");
    expect(safeNext("/ask")).toBe("/ask");
    expect(safeNext("/")).toBe("/");
  });

  it("带 query/hash 的站内路径放行（含 query 内的 //，不判危险）", () => {
    expect(safeNext("/foo?x=//evil.com")).toBe("/foo?x=//evil.com");
    expect(safeNext("/posts/7#top")).toBe("/posts/7#top");
    expect(safeNext("/attractions?next=/ask")).toBe("/attractions?next=/ask");
  });

  it("协议相对形与反斜杠变体拒绝（浏览器会解析成外部主机）", () => {
    expect(safeNext("//evil.com")).toBeNull();
    expect(safeNext("//evil.com/x")).toBeNull();
    expect(safeNext("/\\evil.com")).toBeNull();
    expect(safeNext("/%5Cevil.com")).toBe("/%5Cevil.com"); // 百分号编码的反斜杠不是路径分隔符
  });

  it("绝对 URL 与伪协议拒绝", () => {
    expect(safeNext("https://evil.com/x")).toBeNull();
    expect(safeNext("http://localhost:3000/profile")).toBeNull();
    expect(safeNext("javascript:alert(1)")).toBeNull();
    expect(safeNext("evil.com/profile")).toBeNull();
  });

  it("空值/非字符串/多值取首个后仍非法 → null", () => {
    expect(safeNext(undefined)).toBeNull();
    expect(safeNext("")).toBeNull();
    expect(safeNext("/")).toBe("/");
    expect(safeNext([])).toBeNull();
    expect(safeNext(["/profile", "/other"])).toBe("/profile");
    expect(safeNext(["//evil.com", "/profile"])).toBeNull();
  });
});
