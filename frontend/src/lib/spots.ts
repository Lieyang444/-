// 景点真实 DTO 与纯函数（connect-spots-to-backend tasks 4.1，design D1/D2/D3）。
// 城市与标签只存稳定 code/slug，UI 文案由 copy 词典按 code 映射（project.md A1）。
// 数据源为真实后端 /api/v1/attractions 与 /api/v1/attractions/{slug}；
// 列表与详情各有一个纯映射函数，RSC 页面只负责取数与交棒，不做判空分支。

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

/** /api/v1/tags 的真实标签 slug（全站标签字典，与 /attractions 筛选同源）。 */
export const REAL_SPOT_TAGS = [
  "landmarks",
  "temples",
  "palaces",
  "museums",
  "parks",
  "oldtown",
  "family",
  "art",
  "views",
  "shopping",
] as const;
export type SpotTag = (typeof REAL_SPOT_TAGS)[number];

export interface SpotImage {
  url: string;
  alt: string | null;
}

export interface SpotOpenHour {
  day: string;
  open: string;
  close: string;
}

/** 对应真实后端列表卡片 ∪ 详情 attraction 投影；后端不存在的 rating/summaryZh 一律不出现。 */
export interface Spot {
  slug: string;
  nameEn: string;
  nameZh: string | null;
  cityCode: CityCode;
  coverUrl: string | null;
  images: SpotImage[];
  tags: string[];
  description: string | null;
  openHours: SpotOpenHour[] | null;
  ticketPriceNote: string | null;
  addressEn: string | null;
  publishedAt: string;
  stale: boolean;
}

/** 后端 /api/v1/attractions 列表卡片八键（tags 为末键）。 */
export interface SpotListDto {
  slug: string;
  nameEn: string;
  cityCode: CityCode;
  coverUrl: string | null;
  ticketPriceNote: string | null;
  publishedAt: string;
  stale: boolean;
  tags: string[];
}

/** 后端 /api/v1/attractions/{slug} 详情（仅列出 /spots 消费的字段）。 */
export interface SpotDetailDto {
  attraction: {
    nameEn: string;
    nameZh: string | null;
    description: string | null;
    cityCode: CityCode;
    addressEn: string | null;
    lat?: number | null;
    lng?: number | null;
    openHours: SpotOpenHour[] | null;
    transport?: unknown[];
    ticketPriceNote: string | null;
    coverUrl: string | null;
    images: SpotImage[];
    tags: string[];
  };
  publishedAt: string;
  guide?: { bodyMd?: string; stale?: boolean };
}

export function spotFromListDto(dto: SpotListDto): Spot {
  return {
    slug: dto.slug,
    nameEn: dto.nameEn,
    nameZh: null, // 列表卡片八键不含 nameZh，详情页由详情 DTO 补
    cityCode: dto.cityCode,
    coverUrl: dto.coverUrl,
    images: dto.coverUrl ? [{ url: dto.coverUrl, alt: null }] : [],
    tags: Array.isArray(dto.tags) ? dto.tags : [],
    description: null,
    openHours: null,
    ticketPriceNote: dto.ticketPriceNote,
    addressEn: null,
    publishedAt: dto.publishedAt,
    stale: dto.stale === true,
  };
}

export function spotFromDetailDto(dto: SpotDetailDto, slug: string): Spot {
  const a = dto.attraction;
  return {
    slug,
    nameEn: a.nameEn,
    nameZh: a.nameZh,
    cityCode: a.cityCode,
    coverUrl: a.coverUrl,
    images: Array.isArray(a.images) ? a.images : [],
    tags: Array.isArray(a.tags) ? a.tags : [],
    description: a.description,
    openHours: Array.isArray(a.openHours) ? a.openHours : null,
    ticketPriceNote: a.ticketPriceNote,
    addressEn: a.addressEn,
    publishedAt: dto.publishedAt,
    stale: dto.guide?.stale === true,
  };
}

export type SpotSort = "publishedAt-desc" | "name-asc";
export const SPOT_PAGE_SIZE = 6;

export function filterByCity(spots: readonly Spot[], city: CityCode | "ALL"): Spot[] {
  return city === "ALL" ? [...spots] : spots.filter((s) => s.cityCode === city);
}

// slug 是最终破平位：同刻/同名时顺序确定，翻页不跳位。
export function sortSpots(spots: readonly Spot[], sort: SpotSort): Spot[] {
  const copy = [...spots];
  switch (sort) {
    case "publishedAt-desc":
      return copy.sort((a, b) => b.publishedAt.localeCompare(a.publishedAt) || a.slug.localeCompare(b.slug));
    case "name-asc":
      return copy.sort((a, b) => a.nameEn.localeCompare(b.nameEn) || a.slug.localeCompare(b.slug));
  }
}

export function pageSpots(spots: readonly Spot[], visibleCount: number): Spot[] {
  return visibleCount <= 0 ? [] : spots.slice(0, visibleCount);
}

export function citiesIn(spots: readonly Spot[]): CityCode[] {
  return CITY_CODES.filter((city) => spots.some((s) => s.cityCode === city));
}

export function getSpotBySlug(spots: readonly Spot[], slug: string): Spot | undefined {
  return spots.find((s) => s.slug === slug);
}

/** 轮播索引循环；total <= 0 返回 -1（无图 sentinel），total=1 恒 0。 */
export function stepGalleryIndex(current: number, total: number, delta: 1 | -1): number {
  if (total <= 0) return -1;
  return ((current + delta) % total + total) % total;
}
