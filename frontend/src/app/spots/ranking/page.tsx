// 景点排行榜页（add-spot-ranking-page-and-api tasks 3.2）：RSC 按 URL ?type= 直连后端公开端点。
// Tab 切换走 Next 客户端导航 → RSC 重新取数，不引 CORS、不经 BFF；上游抖动降级为空态提示不白屏。
import { serverFetch } from "../../../server/backend";
import {
  DEFAULT_RANKING_TOP,
  parseRankingType,
  rankingTop,
  type RankingType,
  type SpotRankingDto,
} from "../../../lib/spotRanking";
import { SpotRankingTabs } from "../../../components/SpotRankingTabs";
import styles from "./ranking.module.css";

export const dynamic = "force-dynamic";
export const metadata = { title: "Rankings · WanderChina" };

interface RankingSearchParams {
  type?: string | string[];
  top?: string | string[];
}

export default async function SpotRankingPage({ searchParams }: { searchParams: Promise<RankingSearchParams> }) {
  const params = await searchParams;
  const requested = parseRankingType(params.type);
  const type: RankingType = requested ?? "heat";
  const top = rankingTop(params.top);
  const invalidQuery = params.type !== undefined && requested === null;
  const invalidTop = params.top !== undefined && rankingTop(params.top) === DEFAULT_RANKING_TOP
    && String(params.top) !== String(DEFAULT_RANKING_TOP);

  try {
    const dto = await serverFetch<SpotRankingDto>(`/api/spots/ranking?type=${type}&top=${top}`);
    return (
      <main className={styles.page}>
        <SpotRankingTabs dto={dto} unavailable={invalidQuery || invalidTop} />
      </main>
    );
  } catch {
    const fallback: SpotRankingDto = { type, top, items: [] };
    return (
      <main className={styles.page}>
        <SpotRankingTabs dto={fallback} unavailable />
      </main>
    );
  }
}
