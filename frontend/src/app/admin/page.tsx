// 管理台壳（tasks 3.3）：会话判定在客户端（BFF Cookie 语义），壳只保证 force-dynamic 不缓存。
import { AdminConsole } from "../../components/AdminConsole";

export const dynamic = "force-dynamic";

export default function AdminPage() {
  return <AdminConsole />;
}
