// 景点列表交互（connect-spots-to-backend tasks 5.2，design D7）：
// 城市筛选 + 排序 + 卡片网格 + IntersectionObserver 无限滚动（可见按钮兜底）。
// 派生列表不另存状态，恒由 filter → sort → page 单一链路计算，避免筛选切换后串批。
"use client";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { FALLBACK, detectLocale, t, type Locale } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import {
  SPOT_PAGE_SIZE,
  citiesIn,
  filterByCity,
  pageSpots,
  sortSpots,
  type CityCode,
  type Spot,
  type SpotSort,
} from "../lib/spots";
import { SpotCard } from "./SpotCard";
import styles from "../app/spots/spots.module.css";

const SORTS: readonly SpotSort[] = ["publishedAt-desc", "name-asc"];

export function SpotList({ spots, unavailable = false }: { spots: readonly Spot[]; unavailable?: boolean }) {
  // D6：SSR 无 navigator，首帧恒 FALLBACK，挂载后再升级，避免水合失配。
  const [locale, setLocale] = useState<Locale>(FALLBACK);
  const [city, setCity] = useState<CityCode | "ALL">("ALL");
  const [sort, setSort] = useState<SpotSort>("publishedAt-desc");
  const [visibleCount, setVisibleCount] = useState(SPOT_PAGE_SIZE);
  // 切换筛选/排序时递增：让旧哨兵 effect 断开，并复位同帧重复触发的加载锁。
  const [generation, setGeneration] = useState(0);
  const sentinelRef = useRef<HTMLDivElement | null>(null);
  const loadingRef = useRef(false);

  useEffect(() => setLocale(detectLocale()), []);
  useEffect(() => {
    loadingRef.current = false;
  }, [visibleCount, generation]);

  const cities = useMemo(() => citiesIn(spots), [spots]);
  const filtered = useMemo(() => sortSpots(filterByCity(spots, city), sort), [spots, city, sort]);
  const visible = pageSpots(filtered, visibleCount);
  const hasMore = visible.length < filtered.length;

  const loadNext = useCallback(() => {
    if (loadingRef.current || !hasMore) return;
    loadingRef.current = true;
    setVisibleCount((n) => n + SPOT_PAGE_SIZE);
  }, [hasMore]);

  useEffect(() => {
    const node = sentinelRef.current;
    if (!node || !hasMore || typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting)) loadNext();
      },
      { rootMargin: "160px" },
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, [hasMore, loadNext, generation, visibleCount]);

  function selectCity(next: CityCode | "ALL") {
    setGeneration((g) => g + 1);
    setCity(next);
    setVisibleCount(SPOT_PAGE_SIZE);
  }

  function selectSort(next: SpotSort) {
    setGeneration((g) => g + 1);
    setSort(next);
    setVisibleCount(SPOT_PAGE_SIZE);
  }

  return (
    <>
      <header className={styles.masthead}>
        <p className={styles.eyebrow}>{t("spots.eyebrow", undefined, locale)}</p>
        <h1 className={styles.title}>{t("spots.title", undefined, locale)}</h1>
        <p className={styles.subtitle}>{t("spots.subtitle", undefined, locale)}</p>
        {unavailable ? <span className={styles.unavailable}>{t("spots.unavailable", undefined, locale)}</span> : null}
      </header>

      <div className={styles.toolbar}>
        <div className={styles.cityBar} role="group" aria-label={t("spots.filterCity", undefined, locale)}>
          <span className={styles.filterLabel}>{t("spots.filterCity", undefined, locale)}</span>
          <button
            type="button"
            className={styles.chip}
            aria-current={city === "ALL" ? "page" : undefined}
            onClick={() => selectCity("ALL")}
          >
            {t("spots.filterAll", undefined, locale)}
          </button>
          {cities.map((c) => (
            <button
              key={c}
              type="button"
              className={styles.chip}
              aria-current={city === c ? "page" : undefined}
              onClick={() => selectCity(c)}
            >
              {t(`city.${c}` as CopyKey, undefined, locale)}
            </button>
          ))}
        </div>

        <div className={styles.sortBar}>
          <label className={styles.filterLabel} htmlFor="spot-sort">
            {t("spots.sortLabel", undefined, locale)}
          </label>
          <select
            id="spot-sort"
            className={styles.sortSelect}
            value={sort}
            onChange={(e) => selectSort(e.target.value as SpotSort)}
          >
            {SORTS.map((s) => (
              <option key={s} value={s}>
                {t(`spots.sort.${s}` as CopyKey, undefined, locale)}
              </option>
            ))}
          </select>
          <span className={styles.count}>{t("spots.count", { count: filtered.length }, locale)}</span>
        </div>
      </div>

      <div className={styles.content}>
        {visible.length === 0 ? (
          <p className={styles.empty}>
            {t(unavailable ? "spots.unavailable" : "spots.empty", undefined, locale)}
          </p>
        ) : (
          <ul className={styles.grid}>
            {visible.map((spot) => (
              <li key={spot.slug}>
                <SpotCard spot={spot} locale={locale} />
              </li>
            ))}
          </ul>
        )}
        <div className={styles.footer}>
          {visible.length > 0 && hasMore && (
            <button type="button" className={styles.loadMore} onClick={loadNext}>
              {t("spots.loadMore", undefined, locale)}
            </button>
          )}
          {visible.length > 0 && !hasMore && (
            <p className={styles.endNote}>{t("spots.allLoaded", undefined, locale)}</p>
          )}
          {hasMore && <div ref={sentinelRef} className={styles.sentinel} aria-hidden="true" />}
        </div>
      </div>
    </>
  );
}
