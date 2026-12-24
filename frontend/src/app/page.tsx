// 首页（add-home-feed 3.1 + 2026-12-24 杂志化改版）：SSR+ISR 60s，四区块按 spec 固定键序渲染。
// S1.2：区块 null 与 items:[] 一律整体隐藏（无空态、无空骨架）；上游不可达同形（只剩 hero 封面）。
// 改版只动版式（home.module.css + 组件 className 透传）：取数、埋点、路由、键序零改动。
// 四区块投影均无图片字段、数据全走 RSC 服务端出帧 → 本页无 <img>；封面视觉为纯 CSS
// （Didone 大字 + duotone 渐变卡面 + 噪点纹理），「图片宽高比声明」裁决仍闭合（tasks 3.1 证据）。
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
import s from "./home.module.css";

export const revalidate = 60;

async function loadSections(): Promise<HomeSections | null> {
  try {
    const res = await fetch(backendUrl("/api/v1/home/sections"), { next: { revalidate: 60 } });
    if (!res.ok) return null; // 429/5xx：与故障隔离同形，不炸页（S1.2 前端规则）
    return (await res.json()) as HomeSections;
  } catch {
    return null; // 后端不可达：hero 封面常驻可点，四区块零像素
  }
}

const dictLabel = (prefix: "city" | "tag", code: string) =>
  `${prefix}.${code}` in en ? t(`${prefix}.${code}` as CopyKey, undefined, "en") : code;

/** 引语卡 meta 行：ISO → "23 DEC 2026"（SSR 单侧渲染，输出确定；非法串原样透传）。 */
const fmtDate = (iso: string): string => {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return new Intl.DateTimeFormat("en-GB", { day: "2-digit", month: "short", year: "numeric" })
    .format(d)
    .toUpperCase();
};

/** 封面跑马灯城市带（纯装饰 aria-hidden，取城市字典 en 值）。 */
const TICKER_CITIES = ["CN-BJ", "CN-SH", "CN-XA", "CN-CD", "CN-CQ", "CN-HZ", "CN-GZ", "CN-SZ"];

/** 栏目标签：序号 + 杂志 kicker + 既有栏目名（S6.2 键不动，仅升格为刊头排版）。 */
function SectionHead({ no, kickerKey, titleKey }: { no: string; kickerKey: CopyKey; titleKey: CopyKey }) {
  return (
    <header className={s.secHead}>
      <span className={s.secNo} aria-hidden="true">
        {no}
      </span>
      <div>
        <span className={s.kicker}>{t(kickerKey, undefined, "en")}</span>
        <h2 className={s.secTitle}>{t(titleKey, undefined, "en")}</h2>
      </div>
    </header>
  );
}

export default async function HomePage() {
  const sections = await loadSections();
  const picks = sectionItems(sections?.editorPicks);
  const hot = sectionItems(sections?.hotAttractions);
  const posts = sectionItems(sections?.hotPosts);
  const tiles = orderedSceneTiles(sectionItems(sections?.sceneEntries) ?? []);
  const ticker = TICKER_CITIES.map((c) => dictLabel("city", c)).join(" — ");
  return (
    <main className={s.page}>
      <header className={s.masthead}>
        <div className={s.mastRow}>
          <span className={s.issue}>{t("home.issue", undefined, "en")}</span>
          <AccountWidget className={s.account} />
        </div>
        <h1 className={s.wordmark}>{t("app.title", undefined, "en")}</h1>
        <nav className={s.strip} aria-label={t("nav.guides", undefined, "en")}>
          <Link href="/attractions" className={s.stripLink}>
            {t("nav.guides", undefined, "en")}
          </Link>
        </nav>
      </header>

      <section className={s.cover}>
        <span className={s.watermark} aria-hidden="true">
          C
        </span>
        <span className={s.coverRail} aria-hidden="true">
          Field notes for the curious arrival
        </span>
        <div className={s.coverInner}>
          <p className={s.headline}>
            <span className={s.headlineA}>{t("home.cover.l1", undefined, "en")}</span>
            <span className={s.headlineB}>{t("home.cover.l2", undefined, "en")}</span>
          </p>
          <p className={s.deck}>{t("home.cover.deck", undefined, "en")}</p>
          <HeroCta className={s.cta} />
        </div>
        <div className={s.ticker} aria-hidden="true">
          <div className={s.tickerTrack}>
            <span className={s.tickerGroup}>{ticker}</span>
            <span className={s.tickerGroup}>{ticker}</span>
          </div>
        </div>
      </section>

      {picks ? (
        <SectionViewTracker section="editorPicks" className={s.section}>
          <SectionHead no="01" kickerKey="home.kicker.edit" titleKey="home.section.editorPicks" />
          <ul className={s.editList}>
            {picks.map((p, i) => (
              <li className={s.editRow} key={p.targetType === "guide" ? `guide:${p.attractionId}` : `card:${p.cardId}`}>
                <Link href={p.targetType === "guide" ? guidePath(p.slug) : cardPath(p.slug)} className={s.editLink}>
                  <span className={s.editNo} aria-hidden="true">
                    {String(i + 1).padStart(2, "0")}
                  </span>
                  <span className={s.editTitle}>{p.targetType === "guide" ? p.nameEn : p.title}</span>
                  <span className={s.editDots} aria-hidden="true" />
                  {p.targetType === "guide" ? (
                    <span className={s.editCity}>{dictLabel("city", p.cityCode)}</span>
                  ) : null}
                  <span className={s.editArrow} aria-hidden="true">
                    ↗
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        </SectionViewTracker>
      ) : null}

      {hot ? (
        <SectionViewTracker section="hotAttractions" className={s.section}>
          <SectionHead no="02" kickerKey="home.kicker.ground" titleKey="home.section.hotAttractions" />
          <ol className={s.groundGrid}>
            {hot.map((a, i) => (
              <li key={a.attractionId} className={s.groundItem}>
                <Link href={guidePath(a.slug)} className={s.groundCard}>
                  <span className={s.groundCover} aria-hidden="true">
                    <span className={s.groundNo}>{String(i + 1).padStart(2, "0")}</span>
                    <span className={s.groundCityTag}>{dictLabel("city", a.cityCode)}</span>
                  </span>
                  <span className={s.groundName}>{a.nameEn}</span>
                </Link>
              </li>
            ))}
          </ol>
        </SectionViewTracker>
      ) : null}

      {posts ? (
        <SectionViewTracker section="hotPosts" className={s.section}>
          <SectionHead no="03" kickerKey="home.kicker.voices" titleKey="home.section.hotPosts" />
          <ul className={s.voicesGrid}>
            {posts.map((p) => (
              <li key={p.postId} className={s.voiceCard}>
                <Link href={postPath(p.postId)} className={s.voiceLink}>
                  <p className={s.voiceQuote}>&ldquo;{p.title}&rdquo;</p>
                  <p className={s.voiceExcerpt}>{p.excerpt}</p>
                  <p className={s.voiceMeta}>
                    <span>{t("post.replies", { count: p.replyCount }, "en")}</span>
                    <span aria-hidden="true">·</span>
                    <span>{fmtDate(p.publishedAt)}</span>
                  </p>
                </Link>
              </li>
            ))}
          </ul>
        </SectionViewTracker>
      ) : null}

      {tiles.length > 0 ? (
        <SectionViewTracker section="sceneEntries" className={s.section}>
          <SectionHead no="04" kickerKey="home.kicker.desk" titleKey="home.section.sceneEntries" />
          <ul className={s.deskGrid}>
            {tiles.map((e) => (
              <li key={e.scenarioTag} className={s.deskTile}>
                <CtaLink
                  href={cardPath(e.slug)}
                  props={{ ctaType: "scene", scenarioTag: e.scenarioTag, targetSlug: e.slug }}
                >
                  <span className={s.deskTag}>{dictLabel("tag", e.scenarioTag)}</span>
                  <span className={s.deskTitle}>{e.title}</span>
                  <span className={s.deskArrow} aria-hidden="true">
                    →
                  </span>
                </CtaLink>
              </li>
            ))}
          </ul>
        </SectionViewTracker>
      ) : null}

      <footer className={s.colophon}>
        <p className={s.colophonMark} aria-hidden="true">
          WanderChina
        </p>
        <p className={s.colophonLine}>{t("home.colophon", undefined, "en")}</p>
      </footer>
    </main>
  );
}
