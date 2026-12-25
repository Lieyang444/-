// 帖子详情页（add-home-feed 3.3 / R5；add-post-engagement-ui 3.4 起挂了参与面）。
// 服务端仍然只取一次 GET /posts/{id}（ISR 60s，S3.2）：参与面的初值全部来自这一份响应，
// 只有"我的投票态/收藏态"和评论区在客户端按需取——把评论塞进这里会让刚发的评论最长 60s 看不见（design D5）。
// offline/不存在/非法 id 后端 404 三态字节一致（后端侧已断言）→ 前端同 cards 页复用 notFound。
import Link from "next/link";
import { notFound } from "next/navigation";
import { t } from "../../../lib/copy";
import { cardPath } from "../../../lib/home";
import { mdToHtml } from "../../../lib/markdown";
import { backendUrl } from "../../../server/backend";
import { PostEngagement } from "../../../components/PostEngagement";

export const revalidate = 60;

interface PostDto {
  id: string;
  title: string;
  bodyMd: string;
  cardSlug: string | null;
  publishedAt: string;
  /** V6 种子列：静态列，只在造数据时写死，不会随真实评论变动 */
  replyCount: number;
  authorType: string;
  /** 以下三键由 add-community-engagement（V14）实时聚合而来，是参与面的初值口径 */
  commentCount: number;
  upCount: number;
  downCount: number;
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
      {/* 两个计数口径并存且都不"修正"对方：replyCount 是 V6 种子列（造数据时写死的装饰数字），
          commentCount 是 V14 起的实时聚合。真正要看的评论数以评论区自己拉的 total 为准。 */}
      <p>
        {t("post.replies", { count: post.replyCount }, "en")} · {post.publishedAt}
      </p>
      {post.cardSlug ? (
        <p>
          <Link href={cardPath(post.cardSlug)}>{t("post.relatedCard", undefined, "en")}</Link>
        </p>
      ) : null}
      <section dangerouslySetInnerHTML={{ __html: mdToHtml(post.bodyMd) }} />
      <PostEngagement
        postId={post.id}
        counts={{ upCount: post.upCount, downCount: post.downCount, commentCount: post.commentCount }}
      />
    </main>
  );
}
