// 攻略详情（tasks 3.1）：ISR 60s——公开读、可缓存，故走裸 fetch(next.revalidate) 而非
// serverFetch（其强制 no-store 会废掉 ISR）；draft/不存在上游 404 → notFound()（Next 404 页，
// 与"不存在"同形状，无探测泄露）。en 为服务端主语言（A1），zh 在客户端组件内水合后生效。
import { notFound } from "next/navigation";
import Link from "next/link";
import { backendUrl } from "../../../server/backend";
import { mdToHtml } from "../../../lib/markdown";
import { t } from "../../../lib/copy";
import type { CopyKey } from "../../../lib/copy/en";
import { en } from "../../../lib/copy/en";
import { SourceLinks } from "../../../components/SourceLinks";
import { ViewTracker } from "../../../components/ViewTracker";

export const revalidate = 60;

interface OpenHour {
  day: string;
  open: string;
  close: string;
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
    ticketPriceNote: string | null;
    coverUrl: string | null;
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

export default async function AttractionPage({
  params,
}: {
  params: Promise<{ slug: string }>;
}) {
  const { slug } = await params;
  const data = await loadDetail(slug);
  if (!data) notFound();
  const { attraction: a, guide: g } = data;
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
      {a.coverUrl && /^https:\/\//i.test(a.coverUrl) && (
        // eslint-disable-next-line @next/next/no-img-element
        <img src={a.coverUrl} alt={a.nameEn} />
      )}
      <section>
        <h2>{t("guide.openHours", undefined, "en")}</h2>
        {a.openHours?.length ? (
          <ul>
            {a.openHours.map((h) => (
              <li key={h.day}>
                {h.day}: {h.open}–{h.close}
              </li>
            ))}
          </ul>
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
