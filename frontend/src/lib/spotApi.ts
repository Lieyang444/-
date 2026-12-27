// 景点参与面真实 BFF 数据源（connect-spots-to-backend tasks 4.3，design D5/D6）。
// 经 apiFetch 打同源 /api/bff/attractions/*（写门头与 Cookie→Bearer 由 BFF 统一裁决），
// 后端公开面为扁平 JSON（无 code/message/data 封套），故不经过 parseResponse。
import { apiFetch } from "./api";
import {
  DEFAULT_PAGE_SIZE,
  type CommentAdapter,
  type CommentDto,
  type FavoriteAdapter,
  type PageData,
} from "./engagement";

export interface SpotEngagementData {
  favorited: boolean;
  commentCount: number;
  favoriteCount: number;
}

const enc = (v: string): string => encodeURIComponent(v);
const base = (slug: string) => `/attractions/${enc(slug)}`;

export async function fetchSpotEngagement(slug: string): Promise<SpotEngagementData> {
  return apiFetch<SpotEngagementData>(`${base(slug)}/engagement`);
}

export function spotFavoriteAdapter(slug: string): FavoriteAdapter {
  return {
    async setFavorite(favorited: boolean): Promise<boolean> {
      if (!favorited) {
        await apiFetch<unknown>(`${base(slug)}/favorite`, { method: "DELETE" });
        return false;
      }
      await apiFetch<{ alreadyFavorited: boolean }>(`${base(slug)}/favorite`, { method: "POST" });
      return true; // 201 首次与 200 幂等命中同为"已收藏"
    },
  };
}

export function spotCommentAdapter(slug: string): CommentAdapter {
  return {
    fetchComments(page = 1, size = DEFAULT_PAGE_SIZE): Promise<PageData<CommentDto>> {
      return apiFetch<PageData<CommentDto>>(`${base(slug)}/comments?page=${page}&size=${size}`);
    },
    fetchReplies(parentId: string, page = 1, size = DEFAULT_PAGE_SIZE): Promise<PageData<CommentDto>> {
      return apiFetch<PageData<CommentDto>>(
        `${base(slug)}/comments/${enc(parentId)}/replies?page=${page}&size=${size}`,
      );
    },
    postComment(content: string, parentCommentId?: string | null): Promise<CommentDto> {
      const body = parentCommentId ? { content, parentCommentId } : { content };
      return apiFetch<CommentDto>(`${base(slug)}/comments`, {
        method: "POST",
        body: JSON.stringify(body),
      });
    },
    async deleteComment(id: string): Promise<void> {
      await apiFetch<unknown>(`/attraction-comments/${enc(id)}`, { method: "DELETE" });
    },
  };
}
