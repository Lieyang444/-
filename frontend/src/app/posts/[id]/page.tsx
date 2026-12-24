// 帖子只读详情页（add-home-feed 3.3 / R5）：服务端取 GET /posts/{id}（ISR 60s）。
// offline/不存在/非法 id 后端 404 三态字节一致（后端侧已断言）→ 前端同 cards 页复用 notFound。
import Link from "next/link";
import { notFound } from "next/navigation";
import { t } from "../../../lib/copy";
import { cardPath } from "../../../lib/home";
import { mdToHtml } from "../../../lib/markdown";
import { backendUrl } from "../../../server/backend";

export const revalidate = 60;

interface PostDto {
  id: string;
  title: string;
  bodyMd: string;
  cardSlug: string | null;
  publishedAt: string;
  replyCount: number;
  authorType: string;
}

async function loadPost(id: string): Promise<PostDto | null> {
  const res = await fetch(backendUrl(`/api/v1/posts/${encodeURIComponent(id)}`), {
    next: { revalidate: 60 },
  });
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`post upstream ${res.status}`);
  return (await res.json()) as PostDto;
}

export default async function PostPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const post = await loadPost(id);
  if (!post) notFound();
  return (
    <main>
      <h1>{post.title}</h1>
      <p>
        {t("post.replies", { count: post.replyCount }, "en")} · {post.publishedAt}
      </p>
      {post.cardSlug ? (
        <p>
          <Link href={cardPath(post.cardSlug)}>{t("post.relatedCard", undefined, "en")}</Link>
        </p>
      ) : null}
      <section dangerouslySetInnerHTML={{ __html: mdToHtml(post.bodyMd) }} />
    </main>
  );
}
