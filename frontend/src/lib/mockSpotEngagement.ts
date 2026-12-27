// 景点详情页的本地内存参与面适配（add-mock-spot-detail tasks 1.4，design D1/D6）。
// 仅供 /spots/[id] 使用：不发 /api/bff/*、不触认证、不持久化；复用 lib/engagement.ts 的
// 纯函数状态机（removeComment）与 CommentDto/PageData 形状，刷新页面即回到种子态。
import {
  DEFAULT_PAGE_SIZE,
  removeComment,
  type CommentAdapter,
  type CommentDto,
  type FavoriteAdapter,
  type PageData,
} from "./engagement";

export const MOCK_SPOT_VIEWER_ID = "mock-spot-viewer";
const BASE_TIME = Date.parse("2026-12-27T09:00:00.000Z");

interface State {
  favorited: boolean;
  comments: CommentDto[];
  seq: number;
}

const stores = new Map<string, State>();

function seed(spotId: string): State {
  const at = (minute: number) => new Date(BASE_TIME + minute * 60_000).toISOString();
  const c1: CommentDto = {
    id: `${spotId}-seed-1`, postId: spotId, parentCommentId: null,
    content: "The light here is unforgettable — go early to beat the crowds.",
    authorId: "mock-traveler-1", createdAt: at(1), updatedAt: at(1),
  };
  const c2: CommentDto = {
    id: `${spotId}-seed-2`, postId: spotId, parentCommentId: null,
    content: "Pair this stop with a slow afternoon nearby.",
    authorId: "mock-traveler-2", createdAt: at(2), updatedAt: at(2),
  };
  const r1: CommentDto = {
    id: `${spotId}-seed-3`, postId: spotId, parentCommentId: c1.id,
    content: "Agreed, sunrise is worth the early start.",
    authorId: "mock-traveler-3", createdAt: at(3), updatedAt: at(3),
  };
  return { favorited: false, comments: [c1, c2, r1], seq: 4 };
}

function stateFor(spotId: string): State {
  let state = stores.get(spotId);
  if (!state) {
    state = seed(spotId);
    stores.set(spotId, state);
  }
  return state;
}

function pageOf(list: CommentDto[], page: number, size: number): PageData<CommentDto> {
  const p = Math.max(1, Math.floor(page));
  const s = Math.max(1, Math.floor(size));
  return { list: list.slice((p - 1) * s, p * s), total: list.length, page: p, size: s };
}

export function mockSpotEngagementFor(spotId: string): {
  favorite: FavoriteAdapter;
  comments: CommentAdapter;
} {
  const state = stateFor(spotId);
  return {
    favorite: {
      async setFavorite(favorited: boolean): Promise<boolean> {
        state.favorited = favorited;
        return state.favorited;
      },
    },
    comments: {
      async fetchComments(page = 1, size = DEFAULT_PAGE_SIZE): Promise<PageData<CommentDto>> {
        return pageOf(state.comments.filter((c) => c.parentCommentId === null), page, size);
      },
      async fetchReplies(parentId: string, page = 1, size = DEFAULT_PAGE_SIZE): Promise<PageData<CommentDto>> {
        return pageOf(state.comments.filter((c) => c.parentCommentId === parentId), page, size);
      },
      async postComment(content: string, parentCommentId?: string | null): Promise<CommentDto> {
        const seq = state.seq++;
        const at = new Date(BASE_TIME + (seq + 3) * 60_000).toISOString();
        const created: CommentDto = {
          id: `${spotId}-local-${seq}`,
          postId: spotId,
          parentCommentId: parentCommentId ?? null,
          content,
          authorId: MOCK_SPOT_VIEWER_ID,
          createdAt: at,
          updatedAt: at,
        };
        state.comments.push(created);
        return created;
      },
      async deleteComment(id: string): Promise<void> {
        const target = state.comments.find((c) => c.id === id);
        state.comments = removeComment(state.comments, id);
        if (target && target.parentCommentId === null) {
          // 与后端软删顶层评论同口径：顶层消失时其子回复一并从读面移除
          state.comments = state.comments.filter((c) => c.parentCommentId !== id);
        }
      },
    },
  };
}
