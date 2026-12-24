// 场景卡详情（tasks 3.3 前半）：与攻略详情同款 ISR 60s + 404 notFound（draft 不可见同形）。
import { notFound } from "next/navigation";
import { backendUrl } from "../../../server/backend";
import { mdToHtml } from "../../../lib/markdown";
import { t } from "../../../lib/copy";
import type { CopyKey } from "../../../lib/copy/en";
import { en } from "../../../lib/copy/en";
import { SourceLinks } from "../../../components/SourceLinks";
import { ViewTracker } from "../../../components/ViewTracker";

export const revalidate = 60;

interface CardDto {
  slug: string;
  title: string;
  scenarioTag: string;
  bodyMd: string;
  sourceLinks: { title: string; url: string }[];
  lastVerifiedAt: string;
  stale: boolean;
}

async function loadCard(slug: string): Promise<CardDto | null> {
  const res = await fetch(backendUrl(`/api/v1/scene-cards/${encodeURIComponent(slug)}`), {
    next: { revalidate: 60 },
  });
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`card upstream ${res.status}`);
  return (await res.json()) as CardDto;
}

const tagLabel = (tag: string) =>
  `tag.${tag}` in en ? t(`tag.${tag}` as CopyKey, undefined, "en") : tag;

export default async function CardPage({ params }: { params: Promise<{ slug: string }> }) {
  const { slug } = await params;
  const card = await loadCard(slug);
  if (!card) notFound();
  return (
    <main>
      <ViewTracker event="card_view" props={{ slug: card.slug }} />
      {card.stale && <p role="alert">{t("guide.stale", undefined, "en")}</p>}
      <h1>{card.title}</h1>
      <p>
        {t("card.tag", undefined, "en")}: {tagLabel(card.scenarioTag)}
      </p>
      <section dangerouslySetInnerHTML={{ __html: mdToHtml(card.bodyMd) }} />
      <section>
        <h2>{t("guide.sources", undefined, "en")}</h2>
        <p>{t("guide.lastVerified", { date: card.lastVerifiedAt }, "en")}</p>
        <SourceLinks links={card.sourceLinks} />
      </section>
    </main>
  );
}
