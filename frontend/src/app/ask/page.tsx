// /ask 对话页壳（tasks 3.1）：RSC 零取数，会话/流全部在客户端 AskPanel（判例 profile/page.tsx）。
// upgrade-ai-chat-window 3.5：?session=<id> 由 AskPanel 客户端读取（深链载入 + router.replace 同步），
// Suspense 边界是 useSearchParams 的构建要求——本页 force-dynamic 本不预渲染，边界只为将来留余地。
import { Suspense } from "react";
import { AskPanel } from "../../components/AskPanel";

export const dynamic = "force-dynamic";

export default function AskPage() {
  return (
    <Suspense fallback={null}>
      <AskPanel />
    </Suspense>
  );
}
