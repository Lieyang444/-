// 景点排行榜纯函数与指标本地化契约（add-spot-ranking-page-and-api tasks 3.1）。
// vitest 无 DOM 环境；JSX 渲染层由 tsc + build + dev SSR 探针守。
import { describe, expect, it } from "vitest";
import { t } from "../src/lib/copy";
import {
  DEFAULT_RANKING_TOP,
  RANKING_TYPES,
  formatMetric,
  parseRankingType,
  rankTone,
  rankingTop,
  spotRankingHref,
  type SpotRankingItem,
} from "../src/lib/spotRanking";

function item(overrides: Partial<SpotRankingItem> = {}): SpotRankingItem {
  return {
    rank: 1,
    slug: "the-forbidden-city",
    nameEn: "The Forbidden City",
    nameZh: "故宫",
    cityCode: "CN-BJ",
    coverUrl: "https://cdn.test/forbidden.jpg",
    metricType: "views7d",
    metricValue: 42,
    ...overrides,
  };
}

describe("榜单类型与 top 参数（S10.2 / S11.1）", () => {
  it("三 Tab 顺序与解析白名单一致", () => {
    expect(RANKING_TYPES).toEqual(["heat", "rating", "bookmark"]);
    expect(parseRankingType("heat")).toBe("heat");
    expect(parseRankingType("rating")).toBe("rating");
    expect(parseRankingType("bookmark")).toBe("bookmark");
    expect(parseRankingType("cold")).toBeNull();
    expect(parseRankingType(undefined)).toBeNull();
    expect(parseRankingType(["heat", "rating"])).toBeNull();
  });

  it("top 默认 10 且钳在 1..20", () => {
    expect(DEFAULT_RANKING_TOP).toBe(10);
    expect(rankingTop(undefined)).toBe(10);
    expect(rankingTop("1")).toBe(1);
    expect(rankingTop("20")).toBe(20);
    expect(rankingTop("0")).toBe(10);
    expect(rankingTop("21")).toBe(10);
    expect(rankingTop("abc")).toBe(10);
  });

  it("Tab 链接带 type 与 top 两个后端查询参数", () => {
    expect(spotRankingHref("rating")).toBe("/spots/ranking?type=rating&top=10");
    expect(spotRankingHref("bookmark", 5)).toBe("/spots/ranking?type=bookmark&top=5");
  });
});

describe("前三名金银铜色阶（S11.1）", () => {
  it("仅 rank 1/2/3 有奖牌色，其余为 null", () => {
    expect(rankTone(1)).toBe("gold");
    expect(rankTone(2)).toBe("silver");
    expect(rankTone(3)).toBe("bronze");
    expect(rankTone(4)).toBeNull();
    expect(rankTone(0)).toBeNull();
  });
});

describe("对应数据按 metricType 本地化（A1 / S11.1）", () => {
  it("views7d / rating / favoriteCount 各走独立词典键", () => {
    expect(formatMetric(item({ metricType: "views7d", metricValue: 42 }), "en"))
      .toBe(t("spotsRanking.metric.views7d", { value: 42 }, "en"));
    expect(formatMetric(item({ metricType: "rating", metricValue: 4.9 }), "en"))
      .toBe(t("spotsRanking.metric.rating", { value: "4.9" }, "en"));
    expect(formatMetric(item({ metricType: "favoriteCount", metricValue: 7 }), "zh"))
      .toBe(t("spotsRanking.metric.favoriteCount", { value: 7 }, "zh"));
  });

  it("评分保留一位小数，浏览量与收藏数取整数", () => {
    expect(formatMetric(item({ metricType: "rating", metricValue: 4.5 }), "en")).toContain("4.5");
    expect(formatMetric(item({ metricType: "views7d", metricValue: 12 }), "en")).toContain("12");
  });
});
