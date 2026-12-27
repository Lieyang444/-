// 景点真实 DTO 与纯函数契约（connect-spots-to-backend tasks 4.1）。
// vitest 无 DOM 环境，只钉数据映射与纯函数边界；JSX 层由 tsc + build + SSR 探针守。
import { describe, expect, it } from "vitest";
import {
  CITY_CODES,
  REAL_SPOT_TAGS,
  SPOT_PAGE_SIZE,
  citiesIn,
  filterByCity,
  getSpotBySlug,
  pageSpots,
  sortSpots,
  spotFromDetailDto,
  spotFromListDto,
  stepGalleryIndex,
  type Spot,
} from "../src/lib/spots";

function fixture(): Spot[] {
  const base = {
    nameZh: "名称",
    coverUrl: "https://cdn.test/cover.jpg",
    images: [{ url: "https://cdn.test/cover.jpg", alt: null }],
    tags: ["palaces"],
    description: "Overview",
    openHours: [{ day: "Mon", open: "09:00", close: "17:00" }],
    ticketPriceNote: "Free",
    addressEn: "Downtown",
    stale: false,
  };
  return [
    { ...base, slug: "b", nameEn: "Beta", cityCode: "CN-BJ", publishedAt: "2026-12-24T04:00:00.000Z" },
    { ...base, slug: "a", nameEn: "Alpha", cityCode: "CN-SH", publishedAt: "2026-12-24T04:00:00.000Z" },
    { ...base, slug: "c", nameEn: "Gamma", cityCode: "CN-BJ", publishedAt: "2026-12-23T04:00:00.000Z" },
  ];
}

describe("真实后端 DTO 映射（S1.1 / S1.2）", () => {
  it("列表卡片八键映射到 Spot，无 rating/summaryZh 字段，tags 恒数组", () => {
    const dto = {
      slug: "the-forbidden-city",
      nameEn: "The Forbidden City",
      cityCode: "CN-BJ" as const,
      coverUrl: "https://picsum.photos/seed/Forbidden_City/800/400",
      ticketPriceNote: "60 CNY",
      publishedAt: "2026-12-24T04:00:00.000Z",
      stale: false,
      tags: ["landmarks", "palaces"],
    };
    const spot = spotFromListDto(dto);
    expect(spot.slug).toBe("the-forbidden-city");
    expect(spot.nameEn).toBe("The Forbidden City");
    expect(spot.tags).toEqual(["landmarks", "palaces"]);
    expect(spot.images).toEqual([{ url: dto.coverUrl, alt: null }]);
    expect("rating" in spot).toBe(false);
    expect("summaryZh" in spot).toBe(false);
  });

  it("详情 DTO 映射保留可空字段、结构化时段与真实图集", () => {
    const spot = spotFromDetailDto({
      attraction: {
        nameEn: "The Forbidden City",
        nameZh: "故宫博物院",
        description: "Imperial palace",
        cityCode: "CN-BJ",
        addressEn: "4 Jingshan Sq",
        lat: 39.916345,
        lng: 116.397155,
        openHours: [{ day: "Tue", open: "08:30", close: "17:00" }],
        transport: [],
        ticketPriceNote: "60 CNY",
        coverUrl: "https://cdn.test/1.jpg",
        images: [
          { url: "https://cdn.test/1.jpg", alt: "main" },
          { url: "https://cdn.test/2.jpg", alt: null },
        ],
        tags: ["landmarks", "palaces"],
      },
      guide: { bodyMd: "body" },
      publishedAt: "2026-12-24T04:00:00.000Z",
    }, "the-forbidden-city");
    expect(spot.slug).toBe("the-forbidden-city");
    expect(spot.nameZh).toBe("故宫博物院");
    expect(spot.description).toBe("Imperial palace");
    expect(spot.openHours).toEqual([{ day: "Tue", open: "08:30", close: "17:00" }]);
    expect(spot.images).toHaveLength(2);
    expect(spot.tags).toEqual(["landmarks", "palaces"]);
  });

  it("真实标签词表为 10 个固定 slug 且与 CITY_CODES 同属稳定 code", () => {
    expect(REAL_SPOT_TAGS).toEqual([
      "landmarks", "temples", "palaces", "museums", "parks", "oldtown", "family", "art", "views", "shopping",
    ]);
    expect(CITY_CODES).toHaveLength(8);
  });
});

describe("filterByCity / citiesIn（S2.1）", () => {
  it("单城筛选只返回该城条目，且不修改入参", () => {
    const original = fixture();
    const before = original.map((s) => s.slug);
    for (const city of CITY_CODES) {
      const got = filterByCity(original, city);
      expect(got.every((s) => s.cityCode === city)).toBe(true);
      expect(got.length).toBeLessThanOrEqual(original.length);
    }
    expect(original.map((s) => s.slug)).toEqual(before);
  });

  it("ALL 返回全部条目；citiesIn 升序去重；getSpotBySlug 命中/未命中", () => {
    const rows = fixture();
    expect(filterByCity(rows, "ALL")).toEqual(rows);
    expect(citiesIn(rows)).toEqual(["CN-BJ", "CN-SH"]);
    expect(getSpotBySlug(rows, "a")).toBe(rows[1]);
    expect(getSpotBySlug(rows, "nope")).toBeUndefined();
  });
});

describe("sortSpots（S2.2）", () => {
  it("publishedAt-desc 同刻按 slug 升序破平，重复调用恒同序且不改入参", () => {
    const rows = fixture();
    const before = rows.map((s) => s.slug);
    expect(sortSpots(rows, "publishedAt-desc").map((s) => s.slug)).toEqual(["a", "b", "c"]);
    expect(sortSpots(rows, "publishedAt-desc").map((s) => s.slug)).toEqual(["a", "b", "c"]);
    expect(rows.map((s) => s.slug)).toEqual(before);
  });

  it("name-asc 按英文名排序并以 slug 破平", () => {
    expect(sortSpots(fixture(), "name-asc").map((s) => s.slug)).toEqual(["a", "b", "c"]);
  });
});

describe("pageSpots / stepGalleryIndex（S4.1 / S6）", () => {
  it("每批 SPOT_PAGE_SIZE=6，34 条按 6 分批收敛", () => {
    expect(SPOT_PAGE_SIZE).toBe(6);
    const rows = Array.from({ length: 34 }, (_, i) => ({ ...fixture()[0], slug: "s" + i }));
    expect(pageSpots(rows, 6)).toHaveLength(6);
    expect(pageSpots(rows, 30)).toHaveLength(30);
    expect(pageSpots(rows, 36)).toHaveLength(34);
    expect(pageSpots(rows, 0)).toEqual([]);
  });

  it("轮播首尾循环、空图 -1、单图恒 0", () => {
    expect(stepGalleryIndex(0, 3, -1)).toBe(2);
    expect(stepGalleryIndex(2, 3, 1)).toBe(0);
    expect(stepGalleryIndex(0, 0, 1)).toBe(-1);
    expect(stepGalleryIndex(0, 1, 1)).toBe(0);
  });
});
