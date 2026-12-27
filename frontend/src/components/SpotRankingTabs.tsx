// 景点排行榜交互展示（add-spot-ranking-page-and-api tasks 3.2，design D3）：
// 三 Tab 链接驱动 URL ?type= 切换（RSC 按新参数取数），排名序号 + 封面 + 中英文名 + 城市 + 对应数据，
// 前三名金银铜高亮，整行跳 /spots/{slug}；A1 首帧恒 FALLBACK，挂载后再升级 locale。
"use client";
import { useEffect, useState } from "react";
import Link from "next/link";
import { FALLBACK, detectLocale, t, type Locale } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import {
  RANKING_TYPES,
  formatMetric,
  rankTone,
  spotRankingHref,
  type RankTone,
  type SpotRankingDto,
} from "../lib/spotRanking";
import styles from "../app/spots/ranking/ranking.module.css";

const TONE_CLASS: Record<Exclude<RankTone, null>, string> = {
  gold: styles.gold,
  silver: styles.silver,
  bronze: styles.bronze,
};

export function SpotRankingTabs({ dto, unavailable = false }: { dto: SpotRankingDto; unavailable?: boolean }) {
  const [locale, setLocale] = useState<Locale>(FALLBACK);
  useEffect(() => setLocale(detectLocale()), []);

  return (
    <>
      <header className={styles.masthead}>
        <p className={styles.eyebrow}>{t("spotsRanking.eyebrow", undefined, locale)}</p>
        <h1 className={styles.title}>{t("spotsRanking.title", undefined, locale)}</h1>
        <p className={styles.subtitle}>{t("spotsRanking.subtitle", undefined, locale)}</p>
        <Link className={styles.backLink} href="/spots">
          {t("spotsRanking.backToSpots", undefined, locale)}
        </Link>
        {unavailable ? (
          <p className={styles.unavailable}>{t("spotsRanking.unavailable", undefined, locale)}</p>
        ) : null}
      </header>

      <nav className={styles.tabs} aria-label={t("spotsRanking.title", undefined, locale)}>
        {RANKING_TYPES.map((type) => (
          <Link
            key={type}
            className={styles.tab}
            href={spotRankingHref(type, dto.top)}
            aria-current={dto.type === type ? "page" : undefined}
          >
            {t(`spotsRanking.tab.${type}` as CopyKey, undefined, locale)}
          </Link>
        ))}
      </nav>

      <div className={styles.content}>
        {dto.items.length === 0 ? (
          <p className={styles.empty}>{t("spotsRanking.empty", undefined, locale)}</p>
        ) : (
          <ol className={styles.list}>
            {dto.items.map((item) => {
              const tone = rankTone(item.rank);
              return (
                <li key={item.slug} className={tone ? TONE_CLASS[tone] : undefined}>
                  <Link className={styles.row} href={`/spots/${encodeURIComponent(item.slug)}`}>
                    <span className={styles.rank} aria-label={String(item.rank)}>
                      {item.rank}
                    </span>
                    <span className={styles.cover}>
                      {item.coverUrl ? (
                        <img src={item.coverUrl} alt={item.nameEn} loading="lazy" />
                      ) : (
                        <span className={styles.coverPlaceholder} />
                      )}
                    </span>
                    <span className={styles.info}>
                      <span className={styles.city}>{t(`city.${item.cityCode}` as CopyKey, undefined, locale)}</span>
                      <span className={styles.nameZh}>{item.nameZh ?? item.nameEn}</span>
                      <span className={styles.nameEn}>{item.nameEn}</span>
                    </span>
                    <span className={styles.metric}>{formatMetric(item, locale)}</span>
                  </Link>
                </li>
              );
            })}
          </ol>
        )}
      </div>
    </>
  );
}
