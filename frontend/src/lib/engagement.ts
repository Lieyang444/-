// 帖子参与面（投票 / 收藏 / 评论）的唯一逻辑层（add-post-engagement-ui，spec/community R11）。
//
// 为什么状态机在这里而不在组件里（design D2）：本仓库 vitest 跑在 node 环境（无 jsdom），
// 组件渲染进不了自动门禁。而参与面**唯一会算错的东西**恰好是纯算术——赞踩互斥、撤票、
// 计数钳位、乐观回滚、分页追加——所以把它们抽成纯函数并逐条钉住，组件只剩 JSX 与 useState。
//
// 乐观更新的口径（design D4）：begin 算出即时态 → 请求落定后 commit 以服务端裁定收敛、
// reject 整体退回 previous。刻意**不重取详情**：详情页 ISR 60s，重取大概率拿回同一份缓存，
// 反而会把用户刚成功的那次点击抹掉；代价是这里的计数是"本地算术值"而非全局真值。
import { apiFetch, ApiError } from "./api";
import { postPath } from "./home";
import { parseResponse } from "./posts";
import type { CopyKey } from "./copy/en";

export type VoteSide = "up" | "down";
export type MyVote = VoteSide | null;

export interface Tally {
  myVote: MyVote;
  upCount: number;
  downCount: number;
}

export interface Engagement {
  myVote: MyVote;
  favorited: boolean;
}

/** 后端 PageResult 形状（community R7/R10 的分页封套内层）。 */
export interface PageData<T> {
  list: T[];
  total: number;
  page: number;
  size: number;
}

/** 评论投影，两处复用同形（community R6/R7）；作者只有 authorId，全站无 displayName 事实源。 */
export interface CommentDto {
  id: string;
  postId: string;
  parentCommentId: string | null;
  content: string;
  authorId: string;
  createdAt: string;
  updatedAt: string;
}

export interface CommentFeed {
  list: CommentDto[];
  total: number;
  page: number;
}

/**
 * 可选本地数据源接口（add-mock-spot-detail design D1/D2）：
 * 三个参与面组件不传 adapter 时逐字保持真实 BFF 行为；传入时改调这些方法与本地内存态交互，
 * 不发 /api/bff/* 请求、不触发 post_* 域埋点。
 */
export interface FavoriteAdapter {
  setFavorite(favorited: boolean): Promise<boolean>;
}

export interface CommentAdapter {
  fetchComments(page?: number, size?: number): Promise<PageData<CommentDto>>;
  fetchReplies(parentId: string, page?: number, size?: number): Promise<PageData<CommentDto>>;
  postComment(content: string, parentCommentId?: string | null): Promise<CommentDto>;
  deleteComment(id: string): Promise<void>;
}

export const DEFAULT_PAGE_SIZE = 20;

const isSide = (v: unknown): v is VoteSide => v === "up" || v === "down";

/** 计数下限钳在 0：详情里的 upCount 可能是 60 秒前的缓存值，撤票不该露出负数（S11.4）。 */
const floored = (n: number): number => (n < 0 ? 0 : n);

/** 详情的两个计数（缓存读）＋ engagement 的 myVote（实时读）合成一份状态。 */
export function tallyFrom(counts: { upCount: number; downCount: number }, engagement: Engagement | null): Tally {
  return { myVote: engagement?.myVote ?? null, upCount: counts.upCount, downCount: counts.downCount };
}

/** 同侧再点是撤票、其余一律一次 upsert——切换**不**拆成 DELETE+PUT（后端 D3 同一行覆盖）。 */
export function voteAction(myVote: MyVote, target: VoteSide): "cast" | "withdraw" {
  return myVote === target ? "withdraw" : "cast";
}

export interface VoteTx {
  previous: Tally;
  pending: Tally;
  action: "cast" | "withdraw";
}

export function beginVote(previous: Tally, target: VoteSide): VoteTx {
  const action = voteAction(previous.myVote, target);
  const mine = previous.myVote;
  let pending: Tally;
  if (action === "withdraw" && mine !== null) {
    // 撤票：自己那一票本来就已计在该侧计数里，所以是 -1。
    pending =
      mine === "up"
        ? { myVote: null, upCount: floored(previous.upCount - 1), downCount: previous.downCount }
        : { myVote: null, upCount: previous.upCount, downCount: floored(previous.downCount - 1) };
  } else if (mine === null) {
    pending =
      target === "up"
        ? { myVote: "up", upCount: previous.upCount + 1, downCount: previous.downCount }
        : { myVote: "down", upCount: previous.upCount, downCount: previous.downCount + 1 };
  } else {
    // 赞↔踩互斥切换：原侧减一、目标侧加一，总票数不变。
    pending =
      target === "up"
        ? { myVote: "up", upCount: previous.upCount + 1, downCount: floored(previous.downCount - 1) }
        : { myVote: "down", upCount: floored(previous.upCount - 1), downCount: previous.downCount + 1 };
  }
  return { previous, pending, action };
}

/** 服务端裁定：一致就保留本地算术；不一致以点击前为底按服务端 value 重算（协议不符则抛）。 */
export function commitVote(tx: VoteTx, serverValue: string): Tally {
  if (!isSide(serverValue)) throw new Error(`unexpected vote value: ${String(serverValue)}`);
  if (serverValue === tx.pending.myVote) return tx.pending;
  return beginVote(tx.previous, serverValue).pending;
}

export function rejectVote(tx: VoteTx): Tally {
  return tx.previous;
}

/** 点一下该打哪个 HTTP 面：入参是**点击前**的状态（当前未收藏 → 这次是 favor）。 */
export function favoriteAction(current: boolean): "favor" | "unfavor" {
  return current ? "unfavor" : "favor";
}

export interface FavoriteTx {
  previous: boolean;
  pending: boolean;
}

export function beginFavorite(previous: boolean): FavoriteTx {
  return { previous, pending: !previous };
}

/** 服务端说是什么就是什么（201/200 同形，幂等命中也仍是"已收藏"，S11.6）。 */
export function commitFavorite(tx: FavoriteTx, serverFavorited: boolean): boolean {
  return serverFavorited;
}

export function rejectFavorite(tx: FavoriteTx): boolean {
  return tx.previous;
}

export function emptyFeed(): CommentFeed {
  return { list: [], total: 0, page: 0 };
}

/**
 * 分页追加：按 id 去重。后端排序是 `createdAt ASC, id ASC`，但**有人中途发评论会让偏移错位**，
 * 于是第 2 页可能重出第 1 页的最后一条——不去重就是同一条评论显示两遍。
 */
export function appendPage(feed: CommentFeed, data: PageData<CommentDto>): CommentFeed {
  const seen = new Set(feed.list.map((c) => c.id));
  return {
    list: [...feed.list, ...data.list.filter((c) => !seen.has(c.id))],
    total: data.total,
    page: data.page,
  };
}

/** 以"已加载条数 vs total"判定，而不是 page*size（total 会因别人删评而变小，S11.7）。 */
export function hasMore(feed: CommentFeed): boolean {
  return feed.list.length < feed.total;
}

export function removeComment(list: CommentDto[], id: string): CommentDto[] {
  return list.filter((c) => c.id !== id);
}

/** 只为"不给别人看一个注定失败的按钮"（design D9）；真打过去后端仍是裁决者（403 亦有文案）。 */
export function canDeleteComment(comment: CommentDto, meId: string | null): boolean {
  return meId !== null && comment.authorId === meId;
}

/** 只认 code 与 fieldErrors[].field，永不解析 message（A1）。未登记 code 回落通用文案。 */
export function engagementErrorKey(err: unknown): CopyKey {
  if (!(err instanceof ApiError)) return "engagement.error";
  switch (err.code) {
    case "RATE_LIMITED":
      return "engagement.err.rateLimited";
    case "FORBIDDEN":
      return "engagement.err.forbidden";
    case "POST_NOT_FOUND":
    case "COMMENT_NOT_FOUND":
      return "engagement.err.gone";
    case "AUTH_REQUIRED":
    case "TOKEN_INVALID":
    case "REFRESH_REUSED":
      return "engagement.err.auth";
    case "VALIDATION_FAILED": {
      const field = err.fieldErrors?.[0]?.field;
      if (field === "content") return "engagement.err.content";
      if (field === "parentCommentId") return "engagement.err.parentCommentId";
      return "engagement.error";
    }
    default:
      return "engagement.error";
  }
}

// —— 路径：BFF 相对路径（`apiFetch` 负责 `/api/bff` 前缀与写门头），逐段 encodeURIComponent ——
const enc = (v: string): string => encodeURIComponent(v);

export const engagementPath = (postId: string): string => `/posts/${enc(postId)}/engagement`;
export const votePath = (postId: string): string => `/posts/${enc(postId)}/vote`;
export const favoritePath = (postId: string): string => `/posts/${enc(postId)}/favorite`;
export const commentsPath = (postId: string, page = 1, size = DEFAULT_PAGE_SIZE): string =>
  `/posts/${enc(postId)}/comments?page=${page}&size=${size}`;
export const createCommentPath = (postId: string): string => `/posts/${enc(postId)}/comments`;
export const repliesPath = (parentId: string, page = 1, size = DEFAULT_PAGE_SIZE): string =>
  `/comments/${enc(parentId)}/replies?page=${page}&size=${size}`;
export const commentPath = (id: string): string => `/comments/${enc(id)}`;

/** 游客点写入口的去向（design D7）；`next` 交由 /login 的 safeNext 裁决，本页不做判断。 */
export const loginHrefForPost = (postId: string): string =>
  `/login?next=${encodeURIComponent(postPath(postId))}`;

// —— I/O：封套拆解复用 posts.ts 的 parseResponse（收口一处，页面零散装 unwrap）——

export async function fetchEngagement(postId: string): Promise<Engagement> {
  const data = parseResponse<{ myVote?: unknown; favorited?: unknown }>(
    await apiFetch<unknown>(engagementPath(postId)),
  );
  if (data.myVote !== null && data.myVote !== undefined && !isSide(data.myVote)) {
    throw new Error(`unexpected myVote: ${String(data.myVote)}`);
  }
  return { myVote: data.myVote ?? null, favorited: data.favorited === true };
}

export async function castVote(postId: string, value: VoteSide): Promise<VoteSide> {
  const data = parseResponse<{ value?: unknown }>(
    await apiFetch<unknown>(votePath(postId), { method: "PUT", body: JSON.stringify({ value }) }),
  );
  if (!isSide(data.value)) throw new Error(`unexpected vote value: ${String(data.value)}`);
  return data.value;
}

export async function withdrawVote(postId: string): Promise<void> {
  await apiFetch<unknown>(votePath(postId), { method: "DELETE" });
}

/** 收藏两面都返回"最终态"：POST 恒 true（201 与 200 同形）、DELETE 恒 false（204 空体）。 */
export async function setFavorite(postId: string, favorited: boolean): Promise<boolean> {
  if (!favorited) {
    await apiFetch<unknown>(favoritePath(postId), { method: "DELETE" });
    return false;
  }
  parseResponse<{ alreadyFavorited?: unknown }>(
    await apiFetch<unknown>(favoritePath(postId), { method: "POST" }),
  );
  return true;
}

export async function fetchComments(postId: string, page = 1, size = DEFAULT_PAGE_SIZE): Promise<PageData<CommentDto>> {
  return parseResponse<PageData<CommentDto>>(await apiFetch<unknown>(commentsPath(postId, page, size)));
}

export async function fetchReplies(parentId: string, page = 1, size = DEFAULT_PAGE_SIZE): Promise<PageData<CommentDto>> {
  return parseResponse<PageData<CommentDto>>(await apiFetch<unknown>(repliesPath(parentId, page, size)));
}

/** 顶层评论不带 parentCommentId 键（后端白名单只收 content / parentCommentId 两个字段）。 */
export async function postComment(postId: string, content: string, parentCommentId?: string | null): Promise<CommentDto> {
  const body = parentCommentId ? { content, parentCommentId } : { content };
  return parseResponse<CommentDto>(
    await apiFetch<unknown>(createCommentPath(postId), {
      method: "POST",
      body: JSON.stringify(body),
    }),
  );
}

export async function deleteComment(id: string): Promise<void> {
  await apiFetch<unknown>(commentPath(id), { method: "DELETE" });
}
