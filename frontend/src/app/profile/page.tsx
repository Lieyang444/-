// 档案页（add-user-module 7.1）：个人中心 = 既有行程档案 + 个人资料表单（会话数据在客户端经 BFF）。
import { ProfileForm } from "../../components/ProfileForm";
import { PublicProfileForm } from "../../components/PublicProfileForm";

export const dynamic = "force-dynamic";

export default function ProfilePage() {
  return (
    <>
      <ProfileForm />
      <PublicProfileForm />
    </>
  );
}
