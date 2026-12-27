// 景点详情页（connect-spots-to-backend tasks 5.3）：真实后端公开读（RSC），未知 → 404。
// 两列布局（左轮播、右两列基础信息），开放时间为结构化时段表，简介取 description；
// 无评分/示例数据角标；参与面由客户端岛 SpotEngagement 接真实 BFF。
import { notFound } from "next/navigation";
import Link from "next/link";
import { serverFetch } from "../../../server/backend";
import { spotFromDetailDto, type SpotDetailDto } from "../../../lib/spots";
import { t } from "../../../lib/copy";
import type { CopyKey } from "../../../lib/copy/en";
import { en } from "../../../lib/copy/en";
import { SpotGallery } from "../../../components/SpotGallery";
import { SpotEngagement } from "../../../components/SpotEngagement";
import styles from "./detail.module.css";

export const dynamic = "force-dynamic";
export const metadata = { title: "Spot · WanderChina" };

async function loadDetail(slug: string): Promise<SpotDetailDto | null> {
  try {
    return await serverFetch<SpotDetailDto>(`/api/v1/attractions/${encodeURIComponent(slug)}`);
  } catch {
    return null; // 404 / 上游不可用 → 与未知 slug 同走 notFound()，不泄露探测差
  }
}

const tagLabel = (tag: string) =>
  `spot.tag.${tag}` in en ? t(`spot.tag.${tag}` as CopyKey, undefined, "en") : tag;

export default async function SpotDetailPage({ params }: { params: Promise<{ id: string }> }) {
  const { id: slug } = await params;
  const dto = await loadDetail(slug);
  if (!dto) notFound();
  const spot = spotFromDetailDto(dto, slug);
  const tt = (key: CopyKey) => t(key, undefined, "en");
  const city = tt(`city.${spot.cityCode}` as CopyKey);

  return (
    <main className={styles.page}>
      <header className={styles.masthead}>
        <Link className={styles.back} href="/spots">
          {tt("spotDetail.backToList")}
        </Link>
        <p className={styles.eyebrow}>{city}</p>
        <h1 className={styles.titleZh}>{spot.nameZh ?? spot.nameEn}</h1>
        <p className={styles.titleEn}>{spot.nameZh ? spot.nameEn : ""}</p>
        <div className={styles.tagRow}>
          {spot.tags.map((tag) => (
            <span key={tag} className={styles.tag}>
              {tagLabel(tag)}
            </span>
          ))}
        </div>
        {spot.stale ? <span className={styles.staleNotice}>{tt("spotDetail.stale")}</span> : null}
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
              <dt>{tt("spotDetail.ticket")}</dt>
              <dd>{spot.ticketPriceNote ?? "—"}</dd>
            </div>
            <div className={styles.spanTwo}>
              <dt>{tt("spotDetail.address")}</dt>
              <dd>{spot.addressEn ?? "—"}</dd>
            </div>
            <div className={styles.spanTwo}>
              <dt>{tt("spotDetail.tags")}</dt>
              <dd>{spot.tags.length ? spot.tags.map(tagLabel).join(" · ") : "—"}</dd>
            </div>
            <div className={styles.spanTwo}>
              <dt>{tt("spotDetail.openHours")}</dt>
              <dd>
                {spot.openHours?.length ? (
                  <table className={styles.hoursTable}>
                    <thead>
                      <tr>
                        <th>{tt("spotDetail.openHoursTable.day")}</th>
                        <th>{tt("spotDetail.openHoursTable.open")}</th>
                        <th>{tt("spotDetail.openHoursTable.close")}</th>
                      </tr>
                    </thead>
                    <tbody>
                      {spot.openHours.map((h) => (
                        <tr key={`${h.day}-${h.open}-${h.close}`}>
                          <td>{h.day}</td>
                          <td>{h.open}</td>
                          <td>{h.close}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                ) : (
                  "—"
                )}
              </dd>
            </div>
            <div className={styles.spanTwo}>
              <dt>{tt("spotDetail.summary")}</dt>
              <dd>{spot.description ?? "—"}</dd>
            </div>
          </dl>

          {/* 真实评论数由客户端岛经 BFF 取（CommentSection 首屏拉取后替换占位） */}
          <SpotEngagement slug={spot.slug} commentCount={0} />
        </div>
      </div>
    </main>
  );
}
