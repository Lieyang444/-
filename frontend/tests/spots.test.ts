// 景点列表页纯函数与假数据契约（add-mock-spot-list tasks 1.1，design D2）。
// vitest 无 DOM 环境，本文件只钉数据完整性与纯函数边界；JSX 层由 tsc + 代码审查守。
import { describe, expect, it } from "vitest";
import {
  CITY_CODES,
  SPOT_PAGE_SIZE,
  SPOT_TAGS,
  citiesIn,
  filterByCity,
  pageSpots,
  sortSpots,
  type Spot,
} from "../src/lib/spots";
import { mockSpots } from "../src/lib/mockSpots";

function fixture(): Spot[] {
  const base = {
    images: [{ url: "data:image/svg+xml,X", alt: null }],
    summaryZh: "摘要",
    summaryEn: "Summary",
    openHours: "09:00-17:00",
    ticketPriceNote: "Free",
    addressEn: "Downtown",
  };
  return [
    { ...base, id: "b", nameZh: "乙", nameEn: "Beta", cityCode: "CN-BJ", rating: 4.8, coverUrl: "data:image/svg+xml,B", tags: ["heritage"] },
    { ...base, id: "a", nameZh: "甲", nameEn: "Alpha", cityCode: "CN-SH", rating: 4.8, coverUrl: "data:image/svg+xml,A", tags: ["museum"] },
    { ...base, id: "c", nameZh: "丙", nameEn: "Gamma", cityCode: "CN-BJ", rating: 4.2, coverUrl: "data:image/svg+xml,C", tags: ["nature", "scenic"] },
  ];
}

describe("mockSpots 数据完整性（S1.1 / S1.2）", () => {
  it("恰 15 条、id 唯一、覆盖全部 8 城、评分在 [0,5]、标签合法且中英文名非空", () => {
    expect(mockSpots).toHaveLength(15);
    expect(new Set(mockSpots.map((s) => s.id)).size).toBe(15);
    expect(citiesIn(mockSpots)).toEqual([...CITY_CODES]);
    for (const s of mockSpots) {
      expect(CITY_CODES).toContain(s.cityCode);
      expect(s.rating).toBeGreaterThanOrEqual(0);
      expect(s.rating).toBeLessThanOrEqual(5);
      expect(s.nameZh.trim()).not.toBe("");
      expect(s.nameEn.trim()).not.toBe("");
      expect(s.tags.length).toBeGreaterThan(0);
      for (const tag of s.tags) expect(SPOT_TAGS).toContain(tag);
    }
  });

  it("封面是本地确定性 SVG data URI，无外部图片域名依赖且互不全同", () => {
    const covers = mockSpots.map((s) => s.coverUrl);
    for (const url of covers) {
      expect(url.startsWith("data:image/svg+xml")).toBe(true);
      expect(url).not.toMatch(/https?:\/\//i);
    }
    expect(new Set(covers).size).toBeGreaterThan(1);
  });
});

describe("filterByCity / citiesIn（S2.1）", () => {
  it("单城筛选只返回该城条目，且不修改入参", () => {
    const original = fixture();
    const before = original.map((s) => s.id);
    for (const city of CITY_CODES) {
      const got = filterByCity(original, city);
      expect(got.every((s) => s.cityCode === city)).toBe(true);
      expect(got.length).toBeLessThanOrEqual(original.length);
    }
    expect(original.map((s) => s.id)).toEqual(before);
  });

  it("ALL 返回全部条目；citiesIn 升序去重", () => {
    const rows = fixture();
    expect(filterByCity(rows, "ALL")).toEqual(rows);
    expect(citiesIn(rows)).toEqual(["CN-BJ", "CN-SH"]);
  });
});

describe("sortSpots（S2.2）", () => {
  it("rating-desc 同分按 id 升序破平，重复调用恒同序且不改入参", () => {
    const rows = fixture();
    const before = rows.map((s) => s.id);
    const first = sortSpots(rows, "rating-desc").map((s) => s.id);
    expect(first).toEqual(["a", "b", "c"]);
    expect(sortSpots(rows, "rating-desc").map((s) => s.id)).toEqual(first);
    expect(rows.map((s) => s.id)).toEqual(before);
  });

  it("rating-asc 与 name-asc 按预期排序", () => {
    const rows = fixture();
    expect(sortSpots(rows, "rating-asc").map((s) => s.id)).toEqual(["c", "a", "b"]);
    expect(sortSpots(rows, "name-asc").map((s) => s.id)).toEqual(["a", "b", "c"]);
  });
});

describe("pageSpots（S4.1）", () => {
  it("每批 SPOT_PAGE_SIZE=6，15 条按 6/6/3 分批收敛", () => {
    expect(SPOT_PAGE_SIZE).toBe(6);
    const ids = mockSpots.map((s) => s.id);
    expect(pageSpots(mockSpots, 6).map((s) => s.id)).toEqual(ids.slice(0, 6));
    expect(pageSpots(mockSpots, 12).map((s) => s.id)).toEqual(ids.slice(0, 12));
    expect(pageSpots(mockSpots, 18).map((s) => s.id)).toEqual(ids);
  });

  it("visibleCount <= 0 返回空数组，不改入参", () => {
    const rows = fixture();
    expect(pageSpots(rows, 0)).toEqual([]);
    expect(pageSpots(rows, -3)).toEqual([]);
    expect(rows).toHaveLength(3);
  });
});
