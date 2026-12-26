// posts 模块契约：articles 走 add-backend-crud 的 /api/v1/articles（字段与 PostDTO 1:1），
// R12 帖子列表走 /api/v1/posts（七键列表项 + 五键容器 + 游标续页）。
// 与 auth/home 裸对象族不同：articles 全部端点走 BaseResponse 封套 {code,message,data}，
// 拆解收口在 parseResponse 一处（浏览器与 RSC 共用），页面/表单零散装 unwrap。
// A1 纪律照旧：渲染只认声明字段，永不解析 message。
import { apiFetch } from "./api";

export interface ArticleDto {
  id: string;
  authorId: string;
  title: string;
  content: string;
  coverImage: string | null;
  tags: string[] | null;
  status: "draft" | "published";
  createdAt: string;
  updatedAt: string;
}

export interface ArticlePage {
  list: ArticleDto[];
  total: number;
  page: number;
  size: number;
}

export interface CreateArticleInput {
  title: string;
  content: string;
  coverImage?: string | null;
  tags?: string[];
  status?: "draft" | "published";
}

/** 封套拆解：OK 取 data；形状不符/非 OK/缺 data 一律抛（协议违规不吞，message 不进渲染）。 */
export function parseResponse<T>(json: unknown): T {
  if (typeof json !== "object" || json === null) throw new Error("bad envelope");
  const env = json as { code?: unknown; data?: unknown };
  if (env.code !== "OK") throw new Error(`unexpected envelope code: ${String(env.code)}`);
  if (env.data == null) throw new Error("envelope missing data");
  return env.data as T;
}

/** 浏览器侧创建（发布）：apiFetch 保证 /api/bff 前缀 + 写门头；非 2xx 抛 ApiError 原样上抛。 */
export async function createArticle(input: CreateArticleInput): Promise<ArticleDto> {
  const json = await apiFetch<unknown>("/articles", { method: "POST", body: JSON.stringify(input) });
  return parseResponse<ArticleDto>(json);
}

/** 标签输入 → 后端 tags 数组（逗号分隔；上限/长度由后端校验，前端不复制规则）。 */
export function splitTags(raw: string): string[] {
  return raw
    .split(",")
    .map((s) => s.trim())
    .filter((s) => s.length > 0);
}

/** 封面 URL 白名单：仅 https 可进 <img src>（与 markdown.ts 链接红线同口径）。 */
export function safeCoverUrl(url: string | null | undefined): string | null {
  return url && /^https:\/\//i.test(url) ? url : null;
}

/** 路由契约唯一出口（页面/测试共用，防拼串漂移；home.ts S6.2 同法）。 */
export const ARTICLES_PATH = "/articles";
export const articlePath = (id: string): string => `/articles/${encodeURIComponent(id)}`;

// ---- community R12：帖子列表读面（GET /api/v1/posts，游标/offset 双分页 + 三个实时计数）----
// 列表项**不含** V5 静态种子列 replyCount：它和实时 commentCount 并排等于让读者挑一个错的去读。
// page 可空是契约的一部分（游标模式下后端回 page=null，声明"本次不是 offset 模式"），不是缺数据。

export interface PostFeedItem {
  postId: string;
  title: string;
  excerpt: string;
  publishedAt: string;
  commentCount: number;
  upCount: number;
  favoriteCount: number;
}

export interface PostFeedPage {
  list: PostFeedItem[];
  total: number;
  /** offset 模式回页码；游标模式恒为 null（S12.7）。 */
  page: number | null;
  size: number;
  /** 到末尾为 null（不是空串、不是缺键）；客户端据此决定还要不要"加载更多"。 */
  nextCursor: string | null;
}

export const POSTS_FEED_PATH = "/posts";

/** R13 排序取值 = 后端响应字段名 = 后端 S13.7 白名单同一词表（design D1），不另起第三套名。 */
export type PostFeedSort = "publishedAt" | "upCount" | "commentCount";

/**
 * 分页查询串（纯函数，页面与测试共用一份拼串）。
 * cursor 存在就不再发 page —— 后端 S12.7 以 cursor 为准，多发一个 page 只是让人误以为它生效。
 * 游标逐字符原样进查询串：URLSearchParams 对 base64url 的 `-` `_` 与分隔符 `.` 都不做编码，
 * 而 base64url 里永远不会出现会被当成空格的 `+`，所以这里不存在"二次编码毁游标"的口子。
 * sort 缺省即不发（缺省裁决权在后端）；聚合排序 × 游标是后端的 400 组合（S13.5），
 * 这里不预判也不改写——拼串器一旦开始"体贴"地删参数，前后端就各有一套组合语义了。
 */
export function postsFeedQuery(
  q: { page?: number | null; size?: number; cursor?: string | null; sort?: PostFeedSort | null } = {},
): string {
  const params = new URLSearchParams();
  if (!q.cursor && q.page != null) params.set("page", String(q.page));
  if (q.size != null) params.set("size", String(q.size));
  if (q.cursor) params.set("cursor", q.cursor);
  if (q.sort) params.set("sort", q.sort);
  const search = params.toString();
  return search ? `?${search}` : "";
}

/**
 * 列表读面唯一出口：offset 模式 `fetchPostsFeed(2, 20)`，续页 `fetchPostsFeed(null, 20, nextCursor)`，
 * 排序 `fetchPostsFeed(1, 20, null, "upCount")`（聚合排序续页的工具是 page，不是游标，S13.6）。
 * 坏游标/超限非法值都以 ApiError 原样上抛——"过期即回第一页重取"是消费方的处置，这里不代它决定。
 */
export async function fetchPostsFeed(
  page?: number | null,
  size?: number,
  cursor?: string | null,
  sort?: PostFeedSort | null,
): Promise<PostFeedPage> {
  const json = await apiFetch<unknown>(POSTS_FEED_PATH + postsFeedQuery({ page, size, cursor, sort }));
  return parseResponse<PostFeedPage>(json);
}
