// 景点详情页纯函数与 mock 参与面适配（add-mock-spot-detail tasks 1.1，design D3/D4）。
// vitest 无 DOM 环境，只钉数据完整性、轮播索引与本地内存态；JSX 层由 tsc + 代码审查守。
import { describe, expect, it } from "vitest";
import { getSpotById, stepGalleryIndex } from "../src/lib/spots";
import { mockSpots } from "../src/lib/mockSpots";
import { mockSpotEngagementFor } from "../src/lib/mockSpotEngagement";

describe("Spot 图集与基础信息（S1.1 / S1.2 / S5.2）", () => {
  it("15 条每条至少 3 张互异离线 SVG 图、coverUrl 等于首图、基础信息非空", () => {
    expect(mockSpots).toHaveLength(15);
    const allUrls = new Set<string>();
    for (const s of mockSpots) {
      expect(s.images.length).toBeGreaterThanOrEqual(3);
      expect(s.coverUrl).toBe(s.images[0].url);
      for (const img of s.images) {
        expect(img.url.startsWith("data:image/svg+xml")).toBe(true);
        expect(img.url).not.toMatch(/https?:\/\//i);
        allUrls.add(img.url);
      }
      for (const field of ["summaryZh", "summaryEn", "openHours", "ticketPriceNote", "addressEn"] as const) {
        expect(typeof s[field]).toBe("string");
        expect(s[field].trim()).not.toBe("");
      }
    }
    expect(allUrls.size).toBeGreaterThanOrEqual(45);
  });

  it("getSpotById 命中返回同一对象，未知返回 undefined", () => {
    const first = mockSpots[0];
    expect(getSpotById(mockSpots, first.id)).toBe(first);
    expect(getSpotById(mockSpots, "does-not-exist")).toBeUndefined();
  });
});

describe("stepGalleryIndex（S6.1 / S6.2）", () => {
  it("首尾循环", () => {
    expect(stepGalleryIndex(0, 3, -1)).toBe(2);
    expect(stepGalleryIndex(2, 3, 1)).toBe(0);
    expect(stepGalleryIndex(1, 3, 1)).toBe(2);
  });

  it("空图集返回 -1，单图恒 0", () => {
    expect(stepGalleryIndex(0, 0, 1)).toBe(-1);
    expect(stepGalleryIndex(0, 0, -1)).toBe(-1);
    expect(stepGalleryIndex(0, 1, 1)).toBe(0);
    expect(stepGalleryIndex(0, 1, -1)).toBe(0);
  });
});

describe("mockSpotEngagementFor 内存适配（S7.1）", () => {
  it("收藏切换与按 spot id 隔离", async () => {
    const a = mockSpotEngagementFor("test-spot-a");
    const b = mockSpotEngagementFor("test-spot-b");
    expect(await a.favorite.setFavorite(true)).toBe(true);
    expect(await a.favorite.setFavorite(false)).toBe(false);
    expect(await b.favorite.setFavorite(true)).toBe(true);
    expect(await a.favorite.setFavorite(true)).toBe(true);
  });

  it("种子评论可分页；顶层评论、回复、删除均在本地生效", async () => {
    const { comments } = mockSpotEngagementFor("test-spot-thread");
    const p1 = await comments.fetchComments(1, 1);
    const p2 = await comments.fetchComments(2, 1);
    expect(p1.page).toBe(1);
    expect(p1.list).toHaveLength(1);
    expect(p2.list[0]?.id).not.toBe(p1.list[0]?.id);
    expect(p1.total).toBeGreaterThanOrEqual(2);

    const created = await comments.postComment("A lovely place");
    expect(created.postId).toBe("test-spot-thread");
    expect(created.parentCommentId).toBeNull();
    expect(created.authorId).toBe("mock-spot-viewer");

    const reply = await comments.postComment("Agree!", created.id);
    expect(reply.parentCommentId).toBe(created.id);
    const thread = await comments.fetchReplies(created.id);
    expect(thread.list.some((r) => r.id === reply.id)).toBe(true);

    await comments.deleteComment(created.id);
    const after = await comments.fetchComments();
    expect(after.list.some((c) => c.id === created.id)).toBe(false);
    expect(after.total).toBe(p1.total);
  });
});
