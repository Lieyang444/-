import { describe, expect, it, vi } from "vitest";
import {
  ASK_PATH,
  SCENE_TAG_ORDER,
  cardPath,
  guidePath,
  heroClickPlan,
  orderedSceneTiles,
  postPath,
  sectionItems,
  type SceneEntry,
} from "../src/lib/home";
import { TRACK_EVENTS, track } from "../src/lib/track";
import { en } from "../src/lib/copy/en";

// add-home-feed 3.1–3.4：首页纯函数/路由契约/埋点白名单/字典（spec §1.2、R6）。

describe("sectionItems (S1.2 区块隐藏)", () => {
  it("null 与 undefined 一律判隐（返回 null，零像素）", () => {
    expect(sectionItems(null)).toBeNull();
    expect(sectionItems(undefined)).toBeNull();
  });

  it("items:[] 判隐；非空返回原 items", () => {
    expect(sectionItems({ items: [], generatedAt: "2026-12-24T00:00:00.000Z" })).toBeNull();
    const items = [{ a: 1 }];
    expect(sectionItems({ items, generatedAt: "x" })).toBe(items);
  });

  it("items 非数组（上游异常形状）也判隐，不炸渲染", () => {
    expect(sectionItems({ generatedAt: "x" } as never)).toBeNull();
  });
});

describe("orderedSceneTiles (S6.1 / A-入口)", () => {
  const tile = (scenarioTag: string, slug = `s-${scenarioTag}`): SceneEntry => ({
    scenarioTag,
    slug,
    title: `T-${scenarioTag}`,
  });

  it("乱序输入 → 固定 6 位展示序输出", () => {
    const out = orderedSceneTiles([tile("dining"), tile("booking"), tile("payment"), tile("refund"), tile("transit"), tile("medical")]);
    expect(out.map((t) => t.scenarioTag)).toEqual([...SCENE_TAG_ORDER]);
  });

  it("缺 1 tag → 5 tile 不占空位（A-入口）", () => {
    const out = orderedSceneTiles(["transit", "payment", "medical", "dining", "refund"].map((g) => tile(g)));
    expect(out.map((t) => t.scenarioTag)).toEqual(["payment", "transit", "medical", "refund", "dining"]);
  });

  it("未知 tag（other/脏数据）丢弃；同 tag 重复取首个（后端已按最新）", () => {
    const out = orderedSceneTiles([
      tile("other"),
      { scenarioTag: "nonsense", slug: "x", title: "x" },
      tile("payment", "latest"),
      tile("payment", "older"),
    ]);
    expect(out).toEqual([tile("payment", "latest")]);
  });

  it("空输入 → 空数组（区块整体隐藏交给 sectionItems）", () => {
    expect(orderedSceneTiles([])).toEqual([]);
  });
});

describe("路由契约 (S6.2/S4.3)", () => {
  it("hero → /ask；tile → /cards/{slug}；帖 → /posts/{id}；guide 推荐 → /attractions/{slug}", () => {
    expect(ASK_PATH).toBe("/ask");
    expect(cardPath("alipay-arrival")).toBe("/cards/alipay-arrival");
    expect(cardPath("a b")).toBe("/cards/a%20b");
    expect(postPath("d0000000-0000-4000-8000-000000000001")).toBe("/posts/d0000000-0000-4000-8000-000000000001");
    expect(guidePath("the-bund")).toBe("/attractions/the-bund");
  });

  it("hero 点击决策：登录直达、匿名先登录浮层（S6.2）", () => {
    expect(heroClickPlan(true)).toBe("navigate");
    expect(heroClickPlan(false)).toBe("login");
  });
});

describe("埋点白名单与事件形状 (S6.3)", () => {
  it("A5 白名单含两事件（逐字登记名）", () => {
    expect(TRACK_EVENTS).toContain("home_section_view");
    expect(TRACK_EVENTS).toContain("home_cta_click");
  });

  it("home_cta_click props 逐字：ctaType/scenarioTag/targetSlug", () => {
    const spy = vi.spyOn(console, "debug").mockImplementation(() => {});
    track("home_cta_click", { ctaType: "scene", scenarioTag: "payment", targetSlug: "alipay-arrival" });
    expect(spy).toHaveBeenCalledWith("[track]", "home_cta_click", {
      ctaType: "scene",
      scenarioTag: "payment",
      targetSlug: "alipay-arrival",
    });
    spy.mockRestore();
  });

  it("home_section_view props {section}（每页每区块 1 次由组件保证）", () => {
    const spy = vi.spyOn(console, "debug").mockImplementation(() => {});
    track("home_section_view", { section: "hotPosts" });
    expect(spy).toHaveBeenCalledWith("[track]", "home_section_view", { section: "hotPosts" });
    spy.mockRestore();
  });
});

describe("hero 文案 (S6.2 草案 F4 逐字)", () => {
  it("en 值即草案原文 \"Stuck in China? Ask now\"", () => {
    expect(en["home.hero.cta" as keyof typeof en]).toBe("Stuck in China? Ask now");
  });
});
