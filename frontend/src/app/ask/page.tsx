// /ask 对话页壳（tasks 3.1）：RSC 零取数，会话/流全部在客户端 AskPanel（判例 profile/page.tsx）。
import { AskPanel } from "../../components/AskPanel";

export const dynamic = "force-dynamic";

export default function AskPage() {
  return <AskPanel />;
}
