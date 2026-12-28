// add-user-module R1–R4：前端 DTO、纯函数与 BFF 路径单源（A1：接口只给稳定 code/type，文案由 copy 映射）。
import type { Locale } from "./copy";
import { t } from "./copy";
import type { CopyKey } from "./copy/en";

export const PUBLIC_PROFILE_KEYS = ["nickname", "bio", "avatarUrl", "interestTags"] as const;
export const USER_SEARCH_ITEM_KEYS = ["id", "nickname", "avatarUrl"] as const;
export const NOTIFICATION_KEYS = ["id", "type", "actorId", "actorNickname", "actorAvatarUrl",
  "targetType", "targetId", "read", "createdAt"] as const;
export const CONVERSATION_KEYS = ["id", "peerId", "peerNickname", "peerAvatarUrl",
  "lastMessagePreview", "lastMessageAt", "unreadCount"] as const;
export const DM_MESSAGE_KEYS = ["id", "conversationId", "senderId", "body", "readAt", "createdAt"] as const;

export const NOTIFICATION_TYPES = [
  "POST_VOTE", "POST_COMMENT", "POST_FAVORITE",
  "ARTICLE_VOTE", "ARTICLE_COMMENT", "ARTICLE_FAVORITE",
  "ATTRACTION_COMMENT", "ATTRACTION_FAVORITE",
] as const;
export type NotificationType = (typeof NOTIFICATION_TYPES)[number];
export type TargetType = "post" | "article" | "attraction";

export interface PublicProfile {
  nickname: string | null;
  bio: string | null;
  avatarUrl: string | null;
  interestTags: string[];
}

export interface PublicProfilePatch {
  nickname?: string | null;
  bio?: string | null;
  avatarUrl?: string | null;
  interestTags?: string[];
}

export interface UserSearchItem {
  id: string;
  nickname: string | null;
  avatarUrl: string | null;
}

export interface NotificationItem {
  id: string;
  type: NotificationType;
  actorId: string;
  actorNickname: string | null;
  actorAvatarUrl: string | null;
  targetType: TargetType;
  targetId: string;
  read: boolean;
  createdAt: string;
}

export interface ConversationItem {
  id: string;
  peerId: string;
  peerNickname: string | null;
  peerAvatarUrl: string | null;
  lastMessagePreview: string | null;
  lastMessageAt: string | null;
  unreadCount: number;
}

export interface DirectMessageItem {
  id: string;
  conversationId: string;
  senderId: string;
  body: string;
  readAt: string | null;
  createdAt: string;
}

export interface Paged<T> {
  list: T[];
  total: number;
  page: number;
  size: number;
}

/** 固定兴趣标签目录与 V3 tags.slug 一致（A1：文案由 copy 映射，接口只传 slug）。 */
export const INTEREST_TAGS = [
  "landmarks", "temples", "palaces", "museums", "parks",
  "oldtown", "family", "art", "views", "shopping",
] as const;
export type InterestTag = (typeof INTEREST_TAGS)[number];

export const MAX_NICKNAME = 40;
export const MAX_BIO = 300;
export const MAX_AVATAR_URL = 500;
export const MAX_INTEREST_TAGS = 10;
export const MAX_DM_BODY = 2000;
export const MAX_PREVIEW = 200;

export const BFF_PATHS = {
  profile: "/users/me/profile",
  userSearch: "/users/search",
  notifications: "/notifications",
  unreadCount: "/notifications/unread-count",
  notificationRead: (id: string) => `/notifications/${encodeURIComponent(id)}/read`,
  readAll: "/notifications/read-all",
  conversations: "/dm/conversations",
  conversationMessages: (id: string) => `/dm/conversations/${encodeURIComponent(id)}/messages`,
  conversationRead: (id: string) => `/dm/conversations/${encodeURIComponent(id)}/read`,
} as const;

export const NOTIFICATION_TYPE_KEYS: Record<NotificationType, CopyKey> = {
  POST_VOTE: "notifications.type.POST_VOTE",
  POST_COMMENT: "notifications.type.POST_COMMENT",
  POST_FAVORITE: "notifications.type.POST_FAVORITE",
  ARTICLE_VOTE: "notifications.type.ARTICLE_VOTE",
  ARTICLE_COMMENT: "notifications.type.ARTICLE_COMMENT",
  ARTICLE_FAVORITE: "notifications.type.ARTICLE_FAVORITE",
  ATTRACTION_COMMENT: "notifications.type.ATTRACTION_COMMENT",
  ATTRACTION_FAVORITE: "notifications.type.ATTRACTION_FAVORITE",
};

export function notificationLabel(type: NotificationType, locale: Locale): string {
  return t(NOTIFICATION_TYPE_KEYS[type], undefined, locale);
}

/** 按 Unicode 码点截断预览，与后端 MAX_PREVIEW_CODEPOINTS 同口径。 */
export function previewOf(body: string, max = MAX_PREVIEW): string {
  const chars = [...body];
  return chars.length <= max ? body : chars.slice(0, max).join("");
}

export function codePointLength(value: string): number {
  return [...value].length;
}

export function isValidAvatarUrl(value: string): boolean {
  return value === "" || (value.startsWith("https://") && codePointLength(value) <= MAX_AVATAR_URL);
}

export function isValidNickname(value: string): boolean {
  const len = codePointLength(value.trim());
  return len >= 1 && len <= MAX_NICKNAME;
}

export function isValidBio(value: string): boolean {
  return codePointLength(value.trim()) <= MAX_BIO;
}

export function isValidDmBody(value: string): boolean {
  const len = codePointLength(value.trim());
  return len >= 1 && len <= MAX_DM_BODY;
}

/**
 * 个人资料表单的本地校验：一次提交算出所有失败字段 → 字段级 copy key（polish-profile-page-ux 2.3）。
 * 空必填说"请填写该字段"，超长/坏值说"请检查该字段"——两种事实不混成一句；后端仍是最终闸。
 */
export type PublicProfileField = "nickname" | "avatarUrl" | "bio" | "interestTags";

export function publicProfileFieldErrors(patch: {
  nickname: string;
  avatarUrl: string;
  bio: string;
  interestTags: readonly string[];
}): Partial<Record<PublicProfileField, CopyKey>> {
  const errors: Partial<Record<PublicProfileField, CopyKey>> = {};
  if (!isValidNickname(patch.nickname)) {
    errors.nickname = patch.nickname.trim() === "" ? "form.err.required" : "form.err.field";
  }
  if (!isValidAvatarUrl(patch.avatarUrl.trim())) errors.avatarUrl = "form.err.field";
  if (!isValidBio(patch.bio)) errors.bio = "form.err.field";
  if (patch.interestTags.length > MAX_INTEREST_TAGS) errors.interestTags = "form.err.field";
  return errors;
}

/** 后端 `fieldErrors[].code` → 字段级 copy key（A1：只认稳定 code，未登记一律通用那句，永不解析 message）。 */
export function fieldErrorCopyKey(code?: string): CopyKey {
  return code === "CITY_UNKNOWN" ? "form.err.CITY_UNKNOWN" : "form.err.field";
}

/** 通知目标跳转：回复/评论落到对应内容页，点赞/收藏同理（A1 只传稳定 id）。 */
export function notificationHref(item: NotificationItem): string {
  if (item.targetType === "attraction") return "/spots";
  if (item.targetType === "article") return "/articles";
  return `/posts/${encodeURIComponent(item.targetId)}`;
}

export function avatarInitial(nickname: string | null): string {
  return nickname?.trim().slice(0, 1) || "?";
}
