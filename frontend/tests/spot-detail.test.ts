// 景点详情页真实 DTO 边界（connect-spots-to-backend tasks 4.1）。
// 可空字段、图集空缺与 stale 标记全由纯映射函数处理，页面不做判空分支。
import { describe, expect, it } from "vitest";
import { spotFromDetailDto } from "../src/lib/spots";

describe("详情 DTO 可空字段与图集边界（S5.1 / S6.2）", () => {
  it("可空字段原样保留为 null，空图集收敛为空数组", () => {
    const spot = spotFromDetailDto({
      attraction: {
        nameEn: "West Lake",
        nameZh: null,
        description: null,
        cityCode: "CN-HZ",
        addressEn: null,
        lat: null,
        lng: null,
        openHours: null,
        transport: [],
        ticketPriceNote: null,
        coverUrl: null,
        images: [],
        tags: [],
      },
      guide: { bodyMd: "" },
      publishedAt: "2026-12-24T04:00:00.000Z",
    }, "west-lake");
    expect(spot.slug).toBe("west-lake");
    expect(spot.nameZh).toBeNull();
    expect(spot.description).toBeNull();
    expect(spot.coverUrl).toBeNull();
    expect(spot.openHours).toBeNull();
    expect(spot.images).toEqual([]);
    expect(spot.tags).toEqual([]);
    expect(spot.stale).toBe(false);
  });

  it("stale 布尔原样透传给页面", () => {
    const spot = spotFromDetailDto({
      attraction: {
        nameEn: "Old Spot", nameZh: "旧景点", description: "d", cityCode: "CN-BJ",
        addressEn: "a", lat: null, lng: null, openHours: null, transport: [],
        ticketPriceNote: null, coverUrl: "https://cdn.test/a.jpg",
        images: [{ url: "https://cdn.test/a.jpg", alt: null }], tags: ["landmarks"],
      },
      guide: { bodyMd: "", stale: true },
      publishedAt: "2026-01-01T00:00:00.000Z",
    }, "old-spot");
    expect(spot.stale).toBe(true);
    expect(spot.coverUrl).toBe(spot.images[0]?.url);
  });
});
