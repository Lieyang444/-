// 参与面（投票/收藏/评论）逻辑层测试（add-post-engagement-ui design D2）。
// 本仓库 vitest 跑在 node 环境（无 jsdom/@testing-library），所以组件里**唯一会算错的东西**——
// 计数加减、赞踩互斥、撤票、乐观回滚、分页追加——全部抽进 src/lib/engagement.ts 纯函数，
// 在这里钉死；JSX 层由 typecheck + 浏览器活体取证覆盖（proposal 已声明此 no-test 理由）。
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "../src/lib/api";
import {
  appendPage,
  beginFavorite,
  beginVote,
  canDeleteComment,
  castVote,
  commentPath,
  commentsPath,
  commitFavorite,
  commitVote,
  deleteComment,
  emptyFeed,
  engagementErrorKey,
  engagementPath,
  favoriteAction,
  favoritePath,
  fetchComments,
  fetchEngagement,
  hasMore,
  loginHrefForPost,
  postComment,
  rejectFavorite,
  rejectVote,
  removeComment,
  repliesPath,
  setFavorite,
  tallyFrom,
  voteAction,
  votePath,
  type CommentDto,
  type PageData,
  type Tally,
} from "../src/lib/engagement";

const TALLY = { myVote: null, upCount: 3, downCount: 1 } as const;

function comment(id: string, over: Partial<CommentDto> = {}): CommentDto {
  return {
    id,
    postId: "p1",
    parentCommentId: null,
    content: `c-${id}`,
    authorId: "u1",
    createdAt: "2026-12-25T00:00:00.000Z",
    updatedAt: "2026-12-25T00:00:00.000Z",
    ...over,
  };
}

function page(list: CommentDto[], total: number, pageNo: number): PageData<CommentDto> {
  return { list, total, page: pageNo, size: 20 };
}

describe("投票：乐观更新的状态机（R11 S11.1–S11.4）", () => {
  it("未投 → 投 up：up 计数 +1 且 myVote=up（S11.1）", () => {
    const tx = beginVote(TALLY, "up");
    expect(tx.action).toBe("cast");
    expect(tx.pending).toEqual({ myVote: "up", upCount: 4, downCount: 1 });
  });

  it("未投 → 投 down：只有 down +1", () => {
    expect(beginVote(TALLY, "down").pending).toEqual({ myVote: "down", upCount: 3, downCount: 2 });
  });

  it("赞↔踩互斥切换：原侧 -1、目标侧 +1，且不发 DELETE（S11.2）", () => {
    const votedUp: Tally = { myVote: "up", upCount: 4, downCount: 1 };
    const tx = beginVote(votedUp, "down");
    expect(tx.action).toBe("cast"); // 切换是同一次 upsert，撤票才走 DELETE
    expect(tx.pending).toEqual({ myVote: "down", upCount: 3, downCount: 2 });
  });

  it("同侧再点 = 撤票：该侧 -1、myVote 归 null（S11.3）", () => {
    const votedUp: Tally = { myVote: "up", upCount: 4, downCount: 1 };
    const tx = beginVote(votedUp, "up");
    expect(tx.action).toBe("withdraw");
    expect(tx.pending).toEqual({ myVote: null, upCount: 3, downCount: 1 });
  });

  it("缓存里计数为 0 时撤票不露负数（design D4 钳位）", () => {
    const stale: Tally = { myVote: "down", upCount: 0, downCount: 0 };
    expect(beginVote(stale, "down").pending.downCount).toBe(0);
  });

  it("服务端 value 与本地一致 → 保留本地算术（不重取详情，design D4）", () => {
    const tx = beginVote(TALLY, "up");
    expect(commitVote(tx, "up")).toEqual(tx.pending);
  });

  it("服务端 value 与本地不符 → 以点击前为底按服务端裁定重算", () => {
    const tx = beginVote(TALLY, "up");
    expect(commitVote(tx, "down")).toEqual({ myVote: "down", upCount: 3, downCount: 2 });
  });

  it("服务端 value 不是 up/down：协议违规直接抛，不演成成功", () => {
    const tx = beginVote(TALLY, "up");
    expect(() => commitVote(tx, "bogus")).toThrow();
    expect(() => commitVote(tx, null as unknown as string)).toThrow();
  });

  it("失败回滚 = 点击前那份状态（不是「再 ±1 抵消」，S11.4）", () => {
    const tx = beginVote(TALLY, "down");
    expect(rejectVote(tx)).toEqual(TALLY);
    expect(rejectVote(tx)).not.toBe(tx.pending);
  });

  it("voteAction 只按「当前是否已投这一侧」裁定 HTTP 语义", () => {
    expect(voteAction(null, "up")).toBe("cast");
    expect(voteAction("down", "up")).toBe("cast");
    expect(voteAction("up", "up")).toBe("withdraw");
    expect(voteAction("down", "down")).toBe("withdraw");
  });

  it("tallyFrom：详情的两个计数 + engagement 的 myVote 合成一份状态（S11.1 初值）", () => {
    expect(tallyFrom({ upCount: 3, downCount: 1 }, null)).toEqual({ myVote: null, upCount: 3, downCount: 1 });
    expect(tallyFrom({ upCount: 3, downCount: 1 }, { myVote: "up", favorited: false })).toEqual({
      myVote: "up",
      upCount: 3,
      downCount: 1,
    });
  });
});

describe("收藏：图标切换与幂等（S11.6）", () => {
  it("点击即翻转，且知道该打哪个方法", () => {
    const tx = beginFavorite(false);
    expect(tx.pending).toBe(true);
    expect(favoriteAction(false)).toBe("favor");
    expect(favoriteAction(true)).toBe("unfavor");
  });

  it("服务端裁定：POST 落定恒为已收藏、DELETE 恒为未收藏", () => {
    expect(commitFavorite(beginFavorite(false), true)).toBe(true);
    expect(commitFavorite(beginFavorite(true), false)).toBe(false);
  });

  it("服务端与本地不符时以服务端为准（不硬撑乐观态）", () => {
    expect(commitFavorite(beginFavorite(false), false)).toBe(false);
  });

  it("失败回滚到点击前", () => {
    expect(rejectFavorite(beginFavorite(true))).toBe(true);
    expect(rejectFavorite(beginFavorite(false))).toBe(false);
  });
});

describe("评论分页与删除判据（S11.7–S11.10）", () => {
  it("首页填充：list/total/page 取服务端值", () => {
    const feed = appendPage(emptyFeed(), page([comment("a"), comment("b")], 25, 1));
    expect(feed.list.map((c) => c.id)).toEqual(["a", "b"]);
    expect(feed.total).toBe(25);
    expect(hasMore(feed)).toBe(true);
  });

  it("下一页追加不重排（后端 createdAt ASC）", () => {
    const first = appendPage(emptyFeed(), page([comment("a")], 3, 1));
    const second = appendPage(first, page([comment("b"), comment("c")], 3, 2));
    expect(second.list.map((c) => c.id)).toEqual(["a", "b", "c"]);
    expect(second.page).toBe(2);
    expect(hasMore(second)).toBe(false);
  });

  it("服务端返回重叠条目（新评论挤动偏移）时按 id 去重，不出双份", () => {
    const first = appendPage(emptyFeed(), page([comment("a"), comment("b")], 3, 1));
    const overlap = appendPage(first, page([comment("b"), comment("c")], 3, 2));
    expect(overlap.list.map((c) => c.id)).toEqual(["a", "b", "c"]);
  });

  it("total 变小（有人删了评论）时 hasMore 收敛，不给点不完的按钮", () => {
    const feed = appendPage(emptyFeed(), page([comment("a")], 5, 1));
    expect(hasMore(feed)).toBe(true);
    expect(hasMore({ ...feed, total: 1 })).toBe(false);
  });

  it("删除只从列表摘掉这一条，其余顺序不动", () => {
    const list = [comment("a"), comment("b"), comment("c")];
    expect(removeComment(list, "b").map((c) => c.id)).toEqual(["a", "c"]);
    expect(removeComment(list, "nope")).toEqual(list);
  });

  it("删除入口只对作者可见；匿名（meId=null）一律不可见（D9）", () => {
    expect(canDeleteComment(comment("a", { authorId: "u1" }), "u1")).toBe(true);
    expect(canDeleteComment(comment("a", { authorId: "u1" }), "u2")).toBe(false);
    expect(canDeleteComment(comment("a", { authorId: "u1" }), null)).toBe(false);
  });
});

describe("错误映射：只认 code，永不解析 message（A1 / design D8）", () => {
  const err = (status: number, code: string, fieldErrors?: { field: string; message: string }[]) =>
    new ApiError(status, { code, message: "raw upstream text never rendered", fieldErrors });

  it("限流与越权各有自己的话；429 不显示秒数（S11.11）", () => {
    expect(engagementErrorKey(err(429, "RATE_LIMITED"))).toBe("engagement.err.rateLimited");
    expect(engagementErrorKey(err(403, "FORBIDDEN"))).toBe("engagement.err.forbidden");
  });

  it("三态「不在了」归一句；未登录归登录引导", () => {
    expect(engagementErrorKey(err(404, "POST_NOT_FOUND"))).toBe("engagement.err.gone");
    expect(engagementErrorKey(err(404, "COMMENT_NOT_FOUND"))).toBe("engagement.err.gone");
    for (const code of ["AUTH_REQUIRED", "TOKEN_INVALID", "REFRESH_REUSED"]) {
      expect(engagementErrorKey(err(401, code))).toBe("engagement.err.auth");
    }
  });

  it("VALIDATION_FAILED 按 fieldErrors[].field 分流（前端不复制 2000 码点上限）", () => {
    expect(engagementErrorKey(err(400, "VALIDATION_FAILED", [{ field: "content", message: "x" }]))).toBe(
      "engagement.err.content",
    );
    expect(
      engagementErrorKey(err(400, "VALIDATION_FAILED", [{ field: "parentCommentId", message: "x" }])),
    ).toBe("engagement.err.parentCommentId");
    expect(engagementErrorKey(err(400, "VALIDATION_FAILED"))).toBe("engagement.error");
  });

  it("未登记 code 与网络层异常回落通用文案", () => {
    expect(engagementErrorKey(err(500, "INTERNAL"))).toBe("engagement.error");
    expect(engagementErrorKey(new Error("network down"))).toBe("engagement.error");
    expect(engagementErrorKey(undefined)).toBe("engagement.error");
  });
});

describe("路径构造（BFF 相对路径；apiFetch 负责 /api/bff 前缀）", () => {
  it("六个面的路径逐字符钉住，防拼串漂移", () => {
    expect(engagementPath("p1")).toBe("/posts/p1/engagement");
    expect(votePath("p1")).toBe("/posts/p1/vote");
    expect(favoritePath("p1")).toBe("/posts/p1/favorite");
    expect(commentsPath("p1")).toBe("/posts/p1/comments?page=1&size=20");
    expect(commentsPath("p1", 3)).toBe("/posts/p1/comments?page=3&size=20");
    expect(repliesPath("c1", 2)).toBe("/comments/c1/replies?page=2&size=20");
    expect(commentPath("c1")).toBe("/comments/c1");
  });

  it("id 一律 encodeURIComponent（`..`/查询符不得逃逸成别的路径）", () => {
    expect(votePath("../x?y=1")).toBe("/posts/..%2Fx%3Fy%3D1/vote");
    expect(commentPath("a/b")).toBe("/comments/a%2Fb");
  });

  it("游客深链经 encodeURIComponent，交给 /login 的 safeNext 裁决", () => {
    expect(loginHrefForPost("p1")).toBe("/login?next=%2Fposts%2Fp1");
  });
});

describe("读写函数：经 apiFetch 打 BFF，封套拆解复用 parseResponse", () => {
  interface Call {
    url: string;
    init: RequestInit;
  }
  let calls: Call[] = [];

  function stub(res: (url: string, init: RequestInit) => Response) {
    calls = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string | URL | Request, init: RequestInit = {}) => {
        const url = String(input);
        calls.push({ url, init });
        return res(url, init);
      }),
    );
  }

  const json = (body: unknown, status = 200) =>
    new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

  beforeEach(() => {
    calls = [];
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("fetchEngagement：GET 不带写门头，封套内 {myVote,favorited} 出得来", async () => {
    stub(() => json({ code: "OK", message: "success", data: { myVote: "up", favorited: true } }));
    expect(await fetchEngagement("p1")).toEqual({ myVote: "up", favorited: true });
    expect(calls[0].url).toBe("/api/bff/posts/p1/engagement");
    expect(new Headers(calls[0].init.headers).get("x-bff-client")).toBeNull();
  });

  it("fetchEngagement：游客 401 原样上抛（调用方据此退回只读态，不吞）", async () => {
    stub(() => json({ code: "AUTH_REQUIRED", message: "Authentication is required." }, 401));
    await expect(fetchEngagement("p1")).rejects.toMatchObject({ status: 401, code: "AUTH_REQUIRED" });
  });

  it("castVote：PUT + 只含 value 的 body，返回服务端 value", async () => {
    stub(() => json({ code: "OK", message: "success", data: { value: "up" } }));
    expect(await castVote("p1", "up")).toBe("up");
    expect(calls[0].url).toBe("/api/bff/posts/p1/vote");
    const h = new Headers(calls[0].init.headers);
    expect(calls[0].init.method).toBe("PUT");
    expect(h.get("x-bff-client")).toBe("1");
    expect(JSON.parse(String(calls[0].init.body))).toEqual({ value: "up" });
  });

  it("castVote：非 up/down 的 value 视为协议违规抛错", async () => {
    stub(() => json({ code: "OK", message: "success", data: { value: "maybe" } }));
    await expect(castVote("p1", "up")).rejects.toThrow();
  });

  it("setFavorite：收藏走 POST 并返回最终「已收藏」，取消走 DELETE 且 204 空体不炸", async () => {
    stub((url, init) =>
      (init.method ?? "GET") === "POST"
        ? json({ code: "OK", message: "success", data: { alreadyFavorited: true } }, 201)
        : new Response(null, { status: 204 }),
    );
    expect(await setFavorite("p1", true)).toBe(true);
    expect(calls[0].url).toBe("/api/bff/posts/p1/favorite");
    expect(await setFavorite("p1", false)).toBe(false);
    expect(calls[1].init.method).toBe("DELETE");
    expect(new Headers(calls[1].init.headers).get("x-bff-client")).toBe("1");
  });

  it("fetchComments：分页参数进 query，list 原样出（匿名读不经 auth 也一样）", async () => {
    stub(() => json({ code: "OK", message: "success", data: page([comment("a")], 25, 2) }));
    const out = await fetchComments("p1", 2);
    expect(calls[0].url).toBe("/api/bff/posts/p1/comments?page=2&size=20");
    expect(out.total).toBe(25);
    expect(out.list[0].id).toBe("a");
  });

  it("postComment：201 回单条，回复带 parentCommentId、顶层不带该键", async () => {
    stub(() => json({ code: "OK", message: "success", data: comment("c9") }, 201));
    await postComment("p1", "hi");
    expect(JSON.parse(String(calls[0].init.body))).toEqual({ content: "hi" });
    await postComment("p1", "re", "c1");
    expect(JSON.parse(String(calls[1].init.body))).toEqual({ content: "re", parentCommentId: "c1" });
    expect(calls[1].url).toBe("/api/bff/posts/p1/comments");
  });

  it("deleteComment：DELETE /comments/{id}，204 空体解析为 null 不抛", async () => {
    stub(() => new Response(null, { status: 204 }));
    await expect(deleteComment("c1")).resolves.toBeUndefined();
    expect(calls[0].url).toBe("/api/bff/comments/c1");
    expect(calls[0].init.method).toBe("DELETE");
  });

  it("429 的 status/code 一路透传到调用方（回滚决策靠它，不靠文案）", async () => {
    stub(() => json({ code: "RATE_LIMITED", message: "Too many requests." }, 429));
    await expect(postComment("p1", "hi")).rejects.toMatchObject({ status: 429, code: "RATE_LIMITED" });
  });
});
