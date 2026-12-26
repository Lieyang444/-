// /todos 页面（add-todo-list tasks 4.3）：薄壳。数据全在客户端岛（私有面没有可 SSR 的公共初值，
// 且 RSC 拿不到 HttpOnly 会话——PostEngagement"客户端岛"裁决同法），这里只保证路由存在与不缓存。
import { TodoBoard } from "../../components/TodoBoard";

export const dynamic = "force-dynamic";

export default function TodosPage() {
  return <TodoBoard />;
}
