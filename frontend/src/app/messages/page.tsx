// 站内信页（add-user-module 7.3）：RSC 壳 + 客户端交互岛，会话数据经 BFF。
import { MessagesPanel } from "../../components/MessagesPanel";

export const dynamic = "force-dynamic";
export const metadata = { title: "Messages · WanderChina" };

export default function MessagesPage() {
  return <MessagesPanel />;
}
