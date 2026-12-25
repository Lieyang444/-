// articles 模块契约（后端 add-backend-crud：/api/v1/articles，字段与 PostDTO 1:1）。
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
