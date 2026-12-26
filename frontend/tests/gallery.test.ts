// 图集纯函数（add-attraction-images tasks 4.1，design D8）：详情页 strip 的唯一逻辑层。
// 后端 R9 已挡脏数据，这里的闸只兜"上游形状漂移"（null/非数组/非 https 行），
// 保证渲染条件"非空才渲染"永远建立在一组可直接进 <img src> 的行上。
import { describe, expect, it } from "vitest";
import { galleryImages } from "../src/lib/gallery";

describe("galleryImages", () => {
  it("非数组（null/undefined/对象/字符串）一律收敛为空数组", () => {
    for (const bad of [null, undefined, "https://x", { url: "https://x" }, 42]) {
      expect(galleryImages(bad, "Gate")).toEqual([]);
    }
  });

  it("https 闸：非 https 或非字符串 url 的行整行丢弃（与封面 /^https:\\/\\//i 同判法）", () => {
    const rows = [
      { url: "https://cdn/a.jpg", alt: "A" },
      { url: "http://cdn/insecure.jpg", alt: "bad" },
      { url: "https:/cdn/typo.jpg", alt: "bad" },
      { url: "HTTPS://cdn/upper.jpg", alt: "upper ok" }, // 大写放行（与封面正则同口径）
      { url: 42, alt: "bad" },
      { alt: "no url" },
    ];
    expect(galleryImages(rows, "Gate")).toEqual([
      { url: "https://cdn/a.jpg", alt: "A" },
      { url: "HTTPS://cdn/upper.jpg", alt: "upper ok" },
    ]);
  });

  it("alt 非空字符串原样保留；null/空串/空白/非字符串兜底 nameEn", () => {
    const rows = [
      { url: "https://cdn/a.jpg", alt: " Main view " }, // 原样：后端 strip 过，前端不再动
      { url: "https://cdn/b.jpg", alt: null },
      { url: "https://cdn/c.jpg", alt: "" },
      { url: "https://cdn/d.jpg", alt: "   " },
      { url: "https://cdn/e.jpg" },
      { url: "https://cdn/f.jpg", alt: 7 },
    ];
    expect(galleryImages(rows, "City Wall").map((r) => r.alt)).toEqual([
      " Main view ",
      "City Wall",
      "City Wall",
      "City Wall",
      "City Wall",
      "City Wall",
    ]);
  });

  it("顺序即后端 sortOrder 升序：函数不重排、不去重", () => {
    const rows = [
      { url: "https://cdn/z.jpg", alt: "z" },
      { url: "https://cdn/a.jpg", alt: "a" },
      { url: "https://cdn/z.jpg", alt: "dup" },
    ];
    expect(galleryImages(rows, "X").map((r) => r.url)).toEqual([
      "https://cdn/z.jpg",
      "https://cdn/a.jpg",
      "https://cdn/z.jpg",
    ]);
  });

  it("非对象元素（字符串/null/数组）整行丢弃，不炸渲染", () => {
    const rows = ["just-a-string", null, ["url"], { url: "https://cdn/ok.jpg", alt: "ok" }];
    expect(galleryImages(rows, "X")).toEqual([{ url: "https://cdn/ok.jpg", alt: "ok" }]);
  });
});
