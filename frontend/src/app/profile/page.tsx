// 档案页（tasks 3.3）：壳走 RSC，取数在客户端组件（会话数据一律经 BFF，architecture §2）。
import { ProfileForm } from "../../components/ProfileForm";

export const dynamic = "force-dynamic";

export default function ProfilePage() {
  return <ProfileForm />;
}
