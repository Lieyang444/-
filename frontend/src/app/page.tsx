// 首页（add-home-feed 3.1）：SSR+ISR 60s，四区块按 spec 固定键序渲染。
// S1.2：区块 null 与 items:[] 一律整体隐藏（无空态、无空骨架）；上游不可达同形（只剩 hero）。
// 四区块投影均无图片字段、数据全走 RSC 服务端出帧（无客户端取数期）→ 本页无 <img>、
// 无骨架屏期；「图片宽高比声明」由此裁决闭合（tasks 3.1 证据）。
import Link from "next/link";
import { AccountWidget } from "../components/AccountWidget";
import { CtaLink } from "../components/CtaLink";
import { HeroCta } from "../components/HeroCta";
import { SectionViewTracker } from "../components/SectionViewTracker";
import { t } from "../lib/copy";
import { en, type CopyKey } from "../lib/copy/en";
import {
  cardPath,
  guidePath,
  orderedSceneTiles,
  postPath,
  sectionItems,
  type HomeSections,
} from "../lib/home";
import { backendUrl } from "../server/backend";

export const revalidate = 60;

async function loadSections(): Promise<HomeSections | null> {
  try {
    const res = await fetch(backendUrl("/api/v1/home/sections"), { next: { revalidate: 60 } });
    if (!res.ok) return null; // 429/5xx：与故障隔离同形，不炸页（S1.2 前端规则）
    return (await res.json()) as HomeSections;
  } catch {
    return null; // 后端不可达：hero 常驻可点，四区块零像素
  }
}

const dictLabel = (prefix: "city" | "tag", code: string) =>
  `${prefix}.${code}` in en ? t(`${prefix}.${code}` as CopyKey, undefined, "en") : code;

export default async function HomePage() {
  const sections = await loadSections();
  const picks = sectionItems(sections?.editorPicks);
  const hot = sectionItems(sections?.hotAttractions);
  const posts = sectionItems(sections?.hotPosts);
  const tiles = orderedSceneTiles(sectionItems(sections?.sceneEntries) ?? []);
  return (
    <main>
      <h1>{t("app.title", undefined, "en")}</h1>
      <HeroCta />
      {picks ? (
        <SectionViewTracker section="editorPicks">
          <h2>{t("home.section.editorPicks", undefined, "en")}</h2>
          <ul>
            {picks.map((p) =>
              p.targetType === "guide" ? (
                <li key={`guide:${p.attractionId}`}>
                  <Link href={guidePath(p.slug)}>
                    {p.nameEn} · {dictLabel("city", p.cityCode)}
                  </Link>
                </li>
              ) : (
                <li key={`card:${p.cardId}`}>
                  <Link href={cardPath(p.slug)}>{p.title}</Link>
                </li>
              ),
            )}
          </ul>
        </SectionViewTracker>
      ) : null}
      {hot ? (
        <SectionViewTracker section="hotAttractions">
          <h2>{t("home.section.hotAttractions", undefined, "en")}</h2>
          <ol>
            {hot.map((a) => (
              <li key={a.attractionId}>
                <Link href={guidePath(a.slug)}>
                  {a.nameEn} · {dictLabel("city", a.cityCode)}
                </Link>
              </li>
            ))}
          </ol>
        </SectionViewTracker>
      ) : null}
      {posts ? (
        <SectionViewTracker section="hotPosts">
          <h2>{t("home.section.hotPosts", undefined, "en")}</h2>
          <ul>
            {posts.map((p) => (
              <li key={p.postId}>
                <Link href={postPath(p.postId)}>
                  <strong>{p.title}</strong>
                </Link>
                <p>{p.excerpt}</p>
                <p>
                  {t("post.replies", { count: p.replyCount }, "en")} · {p.publishedAt}
                </p>
              </li>
            ))}
          </ul>
        </SectionViewTracker>
      ) : null}
      {tiles.length > 0 ? (
        <SectionViewTracker section="sceneEntries">
          <h2>{t("home.section.sceneEntries", undefined, "en")}</h2>
          <ul>
            {tiles.map((e) => (
              <li key={e.scenarioTag}>
                <CtaLink
                  href={cardPath(e.slug)}
                  props={{ ctaType: "scene", scenarioTag: e.scenarioTag, targetSlug: e.slug }}
                >
                  {dictLabel("tag", e.scenarioTag)}: {e.title}
                </CtaLink>
              </li>
            ))}
          </ul>
        </SectionViewTracker>
      ) : null}
      <nav>
        <Link href="/attractions">{t("nav.guides", undefined, "en")}</Link>
      </nav>
      <AccountWidget />
    </main>
  );
}
