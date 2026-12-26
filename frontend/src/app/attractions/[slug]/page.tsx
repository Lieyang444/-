// 攻略详情（tasks 3.1）：ISR 60s——公开读、可缓存，故走裸 fetch(next.revalidate) 而非
// serverFetch（其强制 no-store 会废掉 ISR）；draft/不存在上游 404 → notFound()（Next 404 页，
// 与"不存在"同形状，无探测泄露）。en 为服务端主语言（A1），zh 在客户端组件内水合后生效。
import { notFound } from "next/navigation";
import Link from "next/link";
import { backendUrl } from "../../../server/backend";
import { mdToHtml } from "../../../lib/markdown";
import { galleryImages } from "../../../lib/gallery";
import { t } from "../../../lib/copy";
import type { CopyKey } from "../../../lib/copy/en";
import { en } from "../../../lib/copy/en";
import { SourceLinks } from "../../../components/SourceLinks";
import { CopyAddress } from "../../../components/CopyAddress";
import { ViewTracker } from "../../../components/ViewTracker";

export const revalidate = 60;

interface OpenHour {
  day: string;
  open: string;
  close: string;
}
// S2.7：交通到达方式（景点表结构化列，禁止从正文派生）；mode 枚举与后端 R6 同一份口径
interface TransportItem {
  mode: "metro" | "bus" | "ferry" | "train" | "taxi" | "walk" | "other";
  line?: string;
  station?: string;
  note?: string;
}
interface DetailDto {
  attraction: {
    nameEn: string;
    nameZh: string | null;
    cityCode: string;
    addressEn: string | null;
    lat: number | null;
    lng: number | null;
    openHours: OpenHour[] | null;
    transport: TransportItem[];
    ticketPriceNote: string | null;
    coverUrl: string | null;
    // S2.8 图集读面：恒数组、sortOrder 升序；alt 可空（前端兜底 nameEn）
    images: { url: string; alt: string | null }[];
  };
  guide: {
    bodyMd: string;
    requiresBooking: boolean;
    passportChannelNote: string | null;
    docsRequired: string[];
    paymentNote: string | null;
    checklist: string[];
    sourceLinks: { title: string; url: string }[];
    lastVerifiedAt: string;
    stale: boolean;
  };
  publishedAt: string;
}

async function loadDetail(slug: string): Promise<DetailDto | null> {
  const res = await fetch(backendUrl(`/api/v1/attractions/${encodeURIComponent(slug)}`), {
    next: { revalidate: 60 },
  });
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`guides detail upstream ${res.status}`);
  return (await res.json()) as DetailDto;
}

const cityLabel = (code: string) =>
  `city.${code}` in en ? t(`city.${code}` as CopyKey, undefined, "en") : code;

// S2.7：mode 标签查词典，词典外原样显示（后端 R6 已挡枚举，这里只兜词典漂移）
const modeLabel = (mode: string) =>
  `guide.mode.${mode}` in en ? t(`guide.mode.${mode}` as CopyKey, undefined, "en") : mode;

// DECIMAL(9,6) 口径：6 位小数；高德网页版 marker 位置参数是 "经度,纬度"
const fmtCoord = (n: number) => n.toFixed(6);
const amapUrl = (lat: number, lng: number) =>
  `https://uri.amap.com/marker?position=${fmtCoord(lng)},${fmtCoord(lat)}`;

export default async function AttractionPage({
  params,
}: {
  params: Promise<{ slug: string }>;
}) {
  const { slug } = await params;
  const data = await loadDetail(slug);
  if (!data) notFound();
  const { attraction: a, guide: g } = data;
  const hasGeo = a.lat !== null && a.lng !== null; // 坐标缺失则坐标行与外链整块不渲染（不做占位）
  const gallery = galleryImages(a.images, a.nameEn); // https 闸＋alt 兜底收敛在这里（lib/gallery）
  return (
    <main>
      <ViewTracker event="guide_view" props={{ slug }} />
      <p>
        <Link href="/attractions">{t("guide.backToList", undefined, "en")}</Link>
      </p>
      {g.stale && <p role="alert">{t("guide.stale", undefined, "en")}</p>}
      <h1>
        {a.nameEn}
        {a.nameZh ? ` ${a.nameZh}` : ""}
      </h1>
      <p>
        {cityLabel(a.cityCode)}
        {a.addressEn ? ` · ${a.addressEn}` : ""}
      </p>
      {(a.addressEn || hasGeo) && (
        // Out-of-Scope 的内嵌地图以「复制地址 ＋ 打开高德网页版」两个纯静态动作代替（不引 SDK/key）
        <p>
          {a.addressEn && <CopyAddress address={a.addressEn} />}
          {hasGeo && (
            <>
              {" · "}
              {t("guide.coordinates", undefined, "en")}: {fmtCoord(a.lat!)}, {fmtCoord(a.lng!)}{" "}
              <a href={amapUrl(a.lat!, a.lng!)} rel="noopener noreferrer" target="_blank">
                {t("guide.openInAmap", undefined, "en")}
              </a>
            </>
          )}
        </p>
      )}
      {a.coverUrl && /^https:\/\//i.test(a.coverUrl) && (
        // eslint-disable-next-line @next/next/no-img-element
        <img src={a.coverUrl} alt={a.nameEn} />
      )}
      {gallery.length > 0 && (
        // S2.8：横滑 strip、屏外图懒载；图集是展示面增强，零新增埋点（design D8）
        <section aria-label={t("guide.gallery", undefined, "en")}>
          <h2>{t("guide.gallery", undefined, "en")}</h2>
          <div style={{ display: "flex", gap: "0.75rem", overflowX: "auto" }}>
            {gallery.map((img, i) => (
              // eslint-disable-next-line @next/next/no-img-element
              <img
                key={`${img.url}-${i}`}
                src={img.url}
                alt={img.alt}
                loading="lazy"
                width={320}
                height={200}
                style={{ flex: "0 0 auto", objectFit: "cover" }}
              />
            ))}
          </div>
        </section>
      )}
      {a.transport.length > 0 && (
        <section>
          <h2>{t("guide.transport", undefined, "en")}</h2>
          <table>
            <thead>
              <tr>
                <th>{t("guide.transportTable.mode", undefined, "en")}</th>
                <th>{t("guide.transportTable.line", undefined, "en")}</th>
                <th>{t("guide.transportTable.station", undefined, "en")}</th>
                <th>{t("guide.transportTable.note", undefined, "en")}</th>
              </tr>
            </thead>
            <tbody>
              {a.transport.map((tr, i) => (
                <tr key={`${tr.mode}-${i}`}>
                  <td>{modeLabel(tr.mode)}</td>
                  <td>{tr.line ?? ""}</td>
                  <td>{tr.station ?? ""}</td>
                  <td>{tr.note ?? ""}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
      <section>
        <h2>{t("guide.openHours", undefined, "en")}</h2>
        {a.openHours?.length ? (
          <table>
            <thead>
              <tr>
                <th>{t("guide.hoursTable.day", undefined, "en")}</th>
                <th>{t("guide.hoursTable.open", undefined, "en")}</th>
                <th>{t("guide.hoursTable.close", undefined, "en")}</th>
              </tr>
            </thead>
            <tbody>
              {a.openHours.map((h) => (
                <tr key={h.day}>
                  <td>{h.day}</td>
                  <td>{h.open}</td>
                  <td>{h.close}</td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : (
          <p>—</p>
        )}
        {a.ticketPriceNote && (
          <p>
            {t("guide.ticketPrice", undefined, "en")}: {a.ticketPriceNote}
          </p>
        )}
      </section>
      <section
        dangerouslySetInnerHTML={{ __html: mdToHtml(g.bodyMd) }}
        aria-label={t("guides.listTitle", undefined, "en")}
      />
      <section>
        {g.requiresBooking && <p>{t("guide.booking", undefined, "en")}</p>}
        {g.passportChannelNote && <p>{g.passportChannelNote}</p>}
        {g.docsRequired.length > 0 && (
          <p>
            {t("guide.docs", undefined, "en")}: {g.docsRequired.join(", ")}
          </p>
        )}
        {g.paymentNote && (
          <p>
            {t("guide.payment", undefined, "en")}: {g.paymentNote}
          </p>
        )}
        {g.checklist.length > 0 && (
          <>
            <h2>{t("guide.checklist", undefined, "en")}</h2>
            <ul>
              {g.checklist.map((c) => (
                <li key={c}>{c}</li>
              ))}
            </ul>
          </>
        )}
      </section>
      <section>
        <h2>{t("guide.sources", undefined, "en")}</h2>
        <p>{t("guide.lastVerified", { date: g.lastVerifiedAt }, "en")}</p>
        <SourceLinks links={g.sourceLinks} />
      </section>
    </main>
  );
}
