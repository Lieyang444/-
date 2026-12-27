// 景点排行榜 DTO、参数解析与纯函数（add-spot-ranking-page-and-api tasks 3.1，design D3）。
// 与后端 GET /api/spots/ranking 的 {type, top, items} 八键行同形；城市/指标只带稳定 code，文案走词典（A1）。
import { t, type Locale } from "./copy";
import type { CopyKey } from "./copy/en";
import type { CityCode } from "./spots";

export const RANKING_TYPES = ["heat", "rating", "bookmark"] as const;
export type RankingType = (typeof RANKING_TYPES)[number];
export type RankingMetricType = "views7d" | "rating" | "favoriteCount";
export type RankTone = "gold" | "silver" | "bronze" | null;

export const DEFAULT_RANKING_TOP = 10;
export const MAX_RANKING_TOP = 20;

export interface SpotRankingItem {
  rank: number;
  slug: string;
  nameEn: string;
  nameZh: string | null;
  cityCode: CityCode;
  coverUrl: string | null;
  metricType: RankingMetricType;
  metricValue: number;
}

export interface SpotRankingDto {
  type: RankingType;
  top: number;
  items: SpotRankingItem[];
}

export function parseRankingType(raw: string | string[] | undefined): RankingType | null {
  if (typeof raw !== "string") return null;
  return (RANKING_TYPES as readonly string[]).includes(raw) ? (raw as RankingType) : null;
}

export function rankingTop(raw: string | string[] | null | undefined): number {
  if (typeof raw !== "string" || !/^\d+$/.test(raw)) return DEFAULT_RANKING_TOP;
  const parsed = Number(raw);
  if (!Number.isInteger(parsed) || parsed < 1 || parsed > MAX_RANKING_TOP) return DEFAULT_RANKING_TOP;
  return parsed;
}

export function spotRankingHref(type: RankingType, top: number = DEFAULT_RANKING_TOP): string {
  return `/spots/ranking?type=${type}&top=${top}`;
}

/** 前三名金银铜色阶由前端 rank 决定，API 不返回任何展示样式（A1）。 */
export function rankTone(rank: number): RankTone {
  if (rank === 1) return "gold";
  if (rank === 2) return "silver";
  if (rank === 3) return "bronze";
  return null;
}

export function formatMetric(item: SpotRankingItem, locale: Locale): string {
  const value = item.metricType === "rating" ? item.metricValue.toFixed(1) : String(Math.round(item.metricValue));
  return t(`spotsRanking.metric.${item.metricType}` as CopyKey, { value }, locale);
}
