// 攻略列表（tasks 3.2）：RSC 取首页（含筛选校验失败→空态降级），加载更多/筛选埋点在客户端件。
// 列表不做 ISR（游标+新鲜排序语义，spec 只给详情定了 60s）。
import { serverFetch } from "../../server/backend";
import { t } from "../../lib/copy";
import { FilterBar } from "../../components/FilterBar";
import { GuideList, type GuideListItem } from "../../components/GuideList";

export const dynamic = "force-dynamic";

interface ListDto {
  items: GuideListItem[];
  nextCursor: string | null;
}

async function loadFirst(city: string, tag: string): Promise<ListDto> {
  const q = new URLSearchParams();
  if (city) q.set("city", city);
  if (tag) q.set("tag", tag);
  try {
    return await serverFetch<ListDto>(`/api/v1/attractions?${q.toString()}`);
  } catch {
    return { items: [], nextCursor: null }; // 未知筛选 400 / 上游抖动 → 空态引导（不白屏）
  }
}

async function loadTags(): Promise<{ name: string; slug: string }[]> {
  try {
    const r = await serverFetch<{ items: { name: string; slug: string }[] }>("/api/v1/tags");
    return r.items;
  } catch {
    return [];
  }
}

export default async function AttractionsPage({
  searchParams,
}: {
  searchParams: Promise<{ city?: string | string[]; tag?: string | string[] }>;
}) {
  const sp = await searchParams;
  const city = typeof sp.city === "string" ? sp.city : "";
  const tag = typeof sp.tag === "string" ? sp.tag : "";
  const [first, tags] = await Promise.all([loadFirst(city, tag), loadTags()]);
  return (
    <main>
      <h1>{t("guides.listTitle", undefined, "en")}</h1>
      <FilterBar tags={tags} city={city} tag={tag} />
      <GuideList
        initialItems={first.items}
        initialNextCursor={first.nextCursor}
        city={city}
        tag={tag}
      />
    </main>
  );
}
