// 文章只读详情：公开读 = RSC 直连（posts/[id] 同法）。draft 与不存在后端同形 404
// （ArticleService 侧已断言）→ 一律 notFound，不给侧信道。
// 正文经 mdToHtml（转义优先 + 仅 https 链接）；封面走 safeCoverUrl https 白名单，非 https 整体不渲染。
import Link from "next/link";
import { notFound } from "next/navigation";
import { t } from "../../../../lib/copy";
import { ARTICLES_PATH, parseResponse, safeCoverUrl, type ArticleDto } from "../../../../lib/posts";
import { mdToHtml } from "../../../../lib/markdown";
import { backendUrl } from "../../../../server/backend";

export const revalidate = 60;

async function loadArticle(id: string): Promise<ArticleDto | null> {
  const res = await fetch(backendUrl(`/api/v1/articles/${encodeURIComponent(id)}`), {
    next: { revalidate: 60 },
  });
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`articles upstream ${res.status}`);
  return parseResponse<ArticleDto>(await res.json());
}

export default async function ArticlePage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const article = await loadArticle(id);
  if (!article) notFound();
  const cover = safeCoverUrl(article.coverImage);
  return (
    <main style={{ maxWidth: 720, margin: "0 auto", padding: 16 }}>
      <p>
        <Link href={ARTICLES_PATH}>{t("article.backToList", undefined, "en")}</Link>
      </p>
      <h1>{article.title}</h1>
      <p style={{ fontSize: "0.875rem", opacity: 0.75 }}>
        {article.createdAt}
        {article.tags && article.tags.length > 0 ? ` · ${article.tags.join(", ")}` : ""}
      </p>
      {cover ? <img src={cover} alt="" style={{ maxWidth: "100%" }} /> : null}
      <section dangerouslySetInnerHTML={{ __html: mdToHtml(article.content) }} />
    </main>
  );
}
