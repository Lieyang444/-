// 景点详情页（add-mock-spot-detail 2.5）：mock 先行，RSC 按 id 取数（未知 → 404），
// 两列布局（左轮播、右两列基础信息），复用 BookmarkButton / CommentSection 的可选 mock adapter。
import { notFound } from "next/navigation";
import Link from "next/link";
import { getSpotById } from "../../../lib/spots";
import { mockSpots } from "../../../lib/mockSpots";
import { t } from "../../../lib/copy";
import type { CopyKey } from "../../../lib/copy/en";
import { SpotGallery } from "../../../components/SpotGallery";
import { SpotEngagement } from "../../../components/SpotEngagement";
import styles from "./detail.module.css";

export const metadata = { title: "Spot · WanderChina" };

export default async function SpotDetailPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const spot = getSpotById(mockSpots, id);
  if (!spot) notFound();

  const city = t(`city.${spot.cityCode}` as CopyKey, undefined, "en");
  const tagLabel = (tag: (typeof spot.tags)[number]) =>
    t(`spot.tag.${tag}` as CopyKey, undefined, "en");
  const tt = (key: CopyKey) => t(key, undefined, "en");

  return (
    <main className={styles.page}>
      <header className={styles.masthead}>
        <Link className={styles.back} href="/spots">
          {tt("spotDetail.backToList")}
        </Link>
        <p className={styles.eyebrow}>
          {city} · ★ {spot.rating.toFixed(1)}
        </p>
        <h1 className={styles.titleZh}>{spot.nameZh}</h1>
        <p className={styles.titleEn}>{spot.nameEn}</p>
        <div className={styles.tagRow}>
          {spot.tags.map((tag) => (
            <span key={tag} className={styles.tag}>
              {tagLabel(tag)}
            </span>
          ))}
        </div>
        <span className={styles.mockNotice}>{tt("spotDetail.mockNotice")}</span>
      </header>

      <div className={styles.columns}>
        <SpotGallery images={spot.images} nameEn={spot.nameEn} />

        <div className={styles.infoPanel}>
          <h2 className={styles.infoTitle}>{tt("spotDetail.infoTitle")}</h2>
          <dl className={styles.infoGrid}>
            <div>
              <dt>{tt("spotDetail.city")}</dt>
              <dd>{city}</dd>
            </div>
            <div>
              <dt>{tt("spotDetail.rating")}</dt>
              <dd>★ {spot.rating.toFixed(1)}</dd>
            </div>
            <div>
              <dt>{tt("spotDetail.openHours")}</dt>
              <dd>{spot.openHours}</dd>
            </div>
            <div>
              <dt>{tt("spotDetail.ticket")}</dt>
              <dd>{spot.ticketPriceNote}</dd>
            </div>
            <div className={styles.spanTwo}>
              <dt>{tt("spotDetail.address")}</dt>
              <dd>{spot.addressEn}</dd>
            </div>
            <div className={styles.spanTwo}>
              <dt>{tt("spotDetail.tags")}</dt>
              <dd>{spot.tags.map(tagLabel).join(" · ")}</dd>
            </div>
            <div className={styles.spanTwo}>
              <dt>{tt("spotDetail.summary")}</dt>
              <dd>
                {spot.summaryEn}
                <span className={styles.summaryZh}>{spot.summaryZh}</span>
              </dd>
            </div>
          </dl>

          <SpotEngagement spotId={spot.id} />
        </div>
      </div>
    </main>
  );
}
