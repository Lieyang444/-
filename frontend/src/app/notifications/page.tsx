// 消息通知页（add-user-module 7.2）：RSC 壳 + 客户端交互岛，会话数据经 BFF。
import { NotificationsPanel } from "../../components/NotificationsPanel";

export const dynamic = "force-dynamic";
export const metadata = { title: "Notifications · WanderChina" };

export default function NotificationsPage() {
  return <NotificationsPanel />;
}
