// add-home-feed 3.1–3.3：首页数据契约与可见性/路由纯函数。
// 取数在页面 RSC 侧（fetch 属 server runtime），本文件零 I/O、可 vitest 直测。
// 字段形状与后端 HomeService 投影 1:1（A1：渲染只认已声明字段，未知字段不参与）。

export interface Block<T> {
  items: T[];
  generatedAt: string;
}

export type EditorPick =
  | { targetType: "guide"; attractionId: string; slug: string; nameEn: string; cityCode: string }
  | { targetType: "card"; cardId: string; slug: string; title: string };

export interface HotAttraction {
  attractionId: string;
  slug: string;
  nameEn: string;
  cityCode: string;
}

export interface HotPost {
  postId: string;
  title: string;
  excerpt: string;
  replyCount: number;
  publishedAt: string;
}

export interface SceneEntry {
  scenarioTag: string;
  slug: string;
  title: string;
}

export interface HomeSections {
  editorPicks: Block<EditorPick> | null;
  hotAttractions: Block<HotAttraction> | null;
  hotPosts: Block<HotPost> | null;
  sceneEntries: Block<SceneEntry> | null;
}

/** S1.2：区块 null 或 items 空 → null（前端整块隐藏，不渲染空态/空骨架）。 */
export function sectionItems<T>(block: Block<T> | null | undefined): T[] | null {
  if (!block || !Array.isArray(block.items) || block.items.length === 0) return null;
  return block.items;
}

/** S6.1 固定展示序（guides 枚举去掉 other）。 */
export const SCENE_TAG_ORDER = ["payment", "transit", "booking", "medical", "refund", "dining"] as const;

/** 固定序输出；缺 tag 跳过不占位；未知 tag（脏数据/other）丢弃；同 tag 取首个（后端已按 publishedAt 最新）。 */
export function orderedSceneTiles(items: SceneEntry[]): SceneEntry[] {
  const first = new Map<string, SceneEntry>();
  for (const it of items) if (!first.has(it.scenarioTag)) first.set(it.scenarioTag, it);
  return SCENE_TAG_ORDER.flatMap((tag) => (first.has(tag) ? [first.get(tag)!] : []));
}

/** S6.2/S4.3 路由契约唯一出口（页面/测试共用，防拼串漂移）。 */
export const ASK_PATH = "/ask";
export const cardPath = (slug: string): string => `/cards/${encodeURIComponent(slug)}`;
export const postPath = (id: string): string => `/posts/${encodeURIComponent(id)}`;
export const guidePath = (slug: string): string => `/attractions/${encodeURIComponent(slug)}`;

/** S6.2 hero 点击决策：登录直达 /ask；匿名先登录浮层、成功后进入。 */
export function heroClickPlan(signedIn: boolean): "navigate" | "login" {
  return signedIn ? "navigate" : "login";
}
