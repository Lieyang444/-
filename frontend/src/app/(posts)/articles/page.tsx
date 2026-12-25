// 文章列表（spec 字面 app/(posts)/page.tsx 落地为 (posts)/articles：组根会映射 "/"，
// 与 home 的 app/page.tsx 形成 ambiguous route，且组根 [id] 会吞所有一级路径；
// 后端路由即 /api/v1/articles，页面与 API 同名最直读）。
// 公开读 = RSC 直连后端 permitAll（attractions 首屏同例，浏览器零 fetch）；
// 分页走 searchParams 导航（无客户端取数），上游故障与空态同形（S1.2 前端规则）。
import Link from "next/link";
import { t } from "../../../lib/copy";
import { ARTICLES_PATH, articlePath, parseResponse, type ArticlePage } from "../../../lib/posts";
import { backendUrl } from "../../../server/backend";

export const revalidate = 60;

const PAGE_SIZE = 20; // 与后端默认一致；越界由后端钳制（size≤50），前端不复刻

async function loadPage(page: number): Promise<ArticlePage | null> {
  try {
    const res = await fetch(backendUrl(`/api/v1/articles?page=${page}&size=${PAGE_SIZE}`), {
      next: { revalidate: 60 },
    });
    if (!res.ok) return null;
    return parseResponse<ArticlePage>(await res.json());
  } catch {
    return null; // 后端不可达：页面照常出帧，列表位空态
  }
}

/** ISO → "2026-01-01"（SSR 单侧渲染输出确定；非法串原样透传，posts 详情同法）。 */
const fmtDate = (iso: string): string => {
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : d.toISOString().slice(0, 10);
};

export default async function ArticlesPage({
  searchParams,
}: {
  searchParams: Promise<{ page?: string }>;
}) {
  const sp = await searchParams;
  const raw = Number.parseInt(sp.page ?? "1", 10);
  const page = Number.isFinite(raw) && raw > 0 ? raw : 1;
  const data = await loadPage(page);
  const items = data?.list ?? [];
  const totalPages = data && data.size > 0 ? Math.max(1, Math.ceil(data.total / data.size)) : 1;
  return (
    <main style={{ maxWidth: 720, margin: "0 auto", padding: 16, display: "grid", gap: 16 }}>
      <header style={{ display: "flex", justifyContent: "space-between", alignItems: "baseline" }}>
        <h1 style={{ margin: 0 }}>{t("article.listTitle", undefined, "en")}</h1>
        <Link href="/articles/create">{t("article.new", undefined, "en")}</Link>
      </header>
      {items.length === 0 ? (
        <p>{t("article.empty", undefined, "en")}</p>
      ) : (
        <ul style={{ listStyle: "none", padding: 0, margin: 0, display: "grid", gap: 12 }}>
          {items.map((a) => (
            <li key={a.id}>
              <Link href={articlePath(a.id)}>
                <strong>{a.title}</strong>
              </Link>
              <div style={{ fontSize: "0.875rem", opacity: 0.75 }}>
                {fmtDate(a.createdAt)}
                {a.tags && a.tags.length > 0 ? ` · ${a.tags.join(", ")}` : ""}
              </div>
            </li>
          ))}
        </ul>
      )}
      <nav aria-label="pagination" style={{ display: "flex", gap: 16 }}>
        {page > 1 ? <Link href={`${ARTICLES_PATH}?page=${page - 1}`}>{t("article.prevPage", undefined, "en")}</Link> : null}
        {page < totalPages ? (
          <Link href={`${ARTICLES_PATH}?page=${page + 1}`}>{t("article.nextPage", undefined, "en")}</Link>
        ) : null}
      </nav>
    </main>
  );
}
