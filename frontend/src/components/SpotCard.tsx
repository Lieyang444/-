// 景点卡片（add-mock-spot-list tasks 2.2；add-mock-spot-detail 2.6 接入详情链接）：
// 封面图 + 评分 + 城市位置 + 中英文名 + 标签；城市与标签只带稳定 code/slug，文案查词典（design D4）。
import Link from "next/link";
import { t, type Locale } from "../lib/copy";
import type { CopyKey } from "../lib/copy/en";
import type { Spot } from "../lib/spots";
import styles from "../app/spots/spots.module.css";

export function SpotCard({ spot, locale }: { spot: Spot; locale: Locale }) {
  return (
    <Link className={styles.card} href={`/spots/${spot.id}`}>
      <div className={styles.cover}>
        <img src={spot.coverUrl} alt={spot.nameEn} loading="lazy" />
        <span
          className={styles.rating}
          aria-label={t("spots.ratingLabel", { rating: spot.rating.toFixed(1) }, locale)}
        >
          ★ {spot.rating.toFixed(1)}
        </span>
      </div>
      <div className={styles.body}>
        <p className={styles.city}>{t(`city.${spot.cityCode}` as CopyKey, undefined, locale)}</p>
        <h2 className={styles.nameZh}>{spot.nameZh}</h2>
        <p className={styles.nameEn}>{spot.nameEn}</p>
        <ul className={styles.tags}>
          {spot.tags.map((tag) => (
            <li key={tag}>{t(`spot.tag.${tag}` as CopyKey, undefined, locale)}</li>
          ))}
        </ul>
      </div>
    </Link>
  );
}
