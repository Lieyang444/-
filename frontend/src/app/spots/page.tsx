// 景点列表页（connect-spots-to-backend tasks 5.2）：真实后端公开读（RSC 翻完游标页）。
// 后端每页 20 条，前端按 SPOT_PAGE_SIZE=6 分批展示；上游抖动时降级为空态提示，不白屏。
import { serverFetch } from "../../server/backend";
import { spotFromListDto, type Spot, type SpotListDto } from "../../lib/spots";
import { SpotList } from "../../components/SpotList";
import styles from "./spots.module.css";

export const dynamic = "force-dynamic";
export const metadata = { title: "Spots · WanderChina" };

interface ListDto {
  items: SpotListDto[];
  nextCursor: string | null;
}

async function loadSpots(): Promise<Spot[]> {
  const all: Spot[] = [];
  let cursor: string | null = null;
  // 防御性上限：正常 34 条只需 2 页；即使后端游标循环也不会把 RSC 挂死
  for (let page = 0; page < 10; page++) {
    const q: string = cursor ? `?cursor=${encodeURIComponent(cursor)}` : "";
    const dto: ListDto = await serverFetch<ListDto>(`/api/v1/attractions${q}`);
    all.push(...dto.items.map(spotFromListDto));
    if (!dto.nextCursor) break;
    cursor = dto.nextCursor;
  }
  return all;
}

export default async function SpotsPage() {
  try {
    const spots = await loadSpots();
    return (
      <main className={styles.page}>
        <SpotList spots={spots} />
      </main>
    );
  } catch {
    return (
      <main className={styles.page}>
        <SpotList spots={[]} unavailable />
      </main>
    );
  }
}
