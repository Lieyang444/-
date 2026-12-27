// 景点卡片（connect-spots-to-backend tasks 5.2）：封面 + 城市位置 + 中英文名 + 真实标签。
// 评分是 mock 期独有字段，真实后端无 rating，故不渲染评分角标（design D1）。
import Link from "next/link";
import { t, type Locale } from "../lib/copy";
import { en, type CopyKey } from "../lib/copy/en";
import type { Spot } from "../lib/spots";
import styles from "../app/spots/spots.module.css";

export function SpotCard({ spot, locale }: { spot: Spot; locale: Locale }) {
  const tagLabel = (tag: string) =>
    `spot.tag.${tag}` in en ? t(`spot.tag.${tag}` as CopyKey, undefined, locale) : tag;
  return (
    <Link className={styles.card} href={`/spots/${encodeURIComponent(spot.slug)}`}>
      <div className={styles.cover}>
        {spot.coverUrl ? (
          <img src={spot.coverUrl} alt={spot.nameEn} loading="lazy" />
        ) : (
          <div className={styles.coverPlaceholder} />
        )}
      </div>
      <div className={styles.body}>
        <p className={styles.city}>{t(`city.${spot.cityCode}` as CopyKey, undefined, locale)}</p>
        <h2 className={styles.nameZh}>{spot.nameZh ?? spot.nameEn}</h2>
        <p className={styles.nameEn}>{spot.nameEn}</p>
        <ul className={styles.tags}>
          {spot.tags.map((tag) => (
            <li key={tag}>{tagLabel(tag)}</li>
          ))}
        </ul>
      </div>
    </Link>
  );
}
