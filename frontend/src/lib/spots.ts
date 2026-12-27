// 景点列表页数据形状与纯函数（add-mock-spot-list tasks 1.2，design D2/D4）。
// 城市与标签只存稳定 code/slug，UI 文案由 copy 词典按 code 映射（project.md A1）。
// mock 期数据源是 mockSpots.ts；将来接真接口时只需替换数据源，这些函数不动。

export const CITY_CODES = [
  "CN-BJ",
  "CN-SH",
  "CN-XA",
  "CN-CD",
  "CN-CQ",
  "CN-HZ",
  "CN-GZ",
  "CN-SZ",
] as const;
export type CityCode = (typeof CITY_CODES)[number];

export const SPOT_TAGS = [
  "heritage",
  "nature",
  "museum",
  "architecture",
  "food",
  "scenic",
  "nightlife",
  "family",
] as const;
export type SpotTag = (typeof SPOT_TAGS)[number];

export interface SpotImage {
  url: string;
  alt: string | null;
}

export interface Spot {
  id: string;
  nameZh: string;
  nameEn: string;
  cityCode: CityCode;
  rating: number;
  coverUrl: string;
  images: SpotImage[];
  tags: SpotTag[];
  summaryZh: string;
  summaryEn: string;
  openHours: string;
  ticketPriceNote: string;
  addressEn: string;
}

export type SpotSort = "rating-desc" | "rating-asc" | "name-asc";
export const SPOT_PAGE_SIZE = 6;

export function filterByCity(spots: readonly Spot[], city: CityCode | "ALL"): Spot[] {
  return city === "ALL" ? [...spots] : spots.filter((s) => s.cityCode === city);
}

// id 是最终破平位：同分/同名时顺序确定，翻页不跳位。
export function sortSpots(spots: readonly Spot[], sort: SpotSort): Spot[] {
  const copy = [...spots];
  switch (sort) {
    case "rating-desc":
      return copy.sort((a, b) => b.rating - a.rating || a.id.localeCompare(b.id));
    case "rating-asc":
      return copy.sort((a, b) => a.rating - b.rating || a.id.localeCompare(b.id));
    case "name-asc":
      return copy.sort((a, b) => a.nameEn.localeCompare(b.nameEn) || a.id.localeCompare(b.id));
  }
}

export function pageSpots(spots: readonly Spot[], visibleCount: number): Spot[] {
  return visibleCount <= 0 ? [] : spots.slice(0, visibleCount);
}

export function citiesIn(spots: readonly Spot[]): CityCode[] {
  return CITY_CODES.filter((city) => spots.some((s) => s.cityCode === city));
}

export function getSpotById(spots: readonly Spot[], id: string): Spot | undefined {
  return spots.find((s) => s.id === id);
}

/** 轮播索引循环；total <= 0 返回 -1（无图 sentinel），total=1 恒 0。 */
export function stepGalleryIndex(current: number, total: number, delta: 1 | -1): number {
  if (total <= 0) return -1;
  return ((current + delta) % total + total) % total;
}
