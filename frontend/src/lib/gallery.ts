// 景点图集纯函数（add-attraction-images tasks 4.1，design D8）：详情页横滑 strip 的渲染前置层。
// 后端 R9（guides spec）已在写面挡脏数据，这里只做读面兜底：上游形状漂移（null/非数组）
// 或非 https 行一律丢弃，保证页面拿到的每一行都能直接进 <img src>。
// alt 兜底 nameEn：V17 种子有 alt，但 admin 允许留空（列可空），空位用景点名补语义。

export interface GalleryImage {
  url: string;
  alt: string;
}

// 与封面同一判法（attractions/[slug] 的 /^https:\/\//i）：不引新口径，大小写放行。
const isHttps = (u: unknown): u is string => typeof u === "string" && /^https:\/\//i.test(u);

export function galleryImages(images: unknown, nameEn: string): GalleryImage[] {
  if (!Array.isArray(images)) return []; // S2.6 恒数组，但读面不信任声明
  const out: GalleryImage[] = [];
  for (const row of images) {
    if (typeof row !== "object" || row === null || Array.isArray(row)) continue;
    const { url, alt } = row as { url?: unknown; alt?: unknown };
    if (!isHttps(url)) continue;
    out.push({ url, alt: typeof alt === "string" && alt.trim() !== "" ? alt : nameEn });
  }
  return out; // 顺序即后端 sortOrder 升序：不重排、不去重（去重是写面 uk 的职责）
}
