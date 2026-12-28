// 档案页（add-user-module 7.1）：个人中心 = 既有行程档案 + 个人资料表单（会话数据在客户端经 BFF）。
// <main> 归页面所有：两个表单各出一个 <section aria-labelledby>，跳主区能一次到达半页之上的全部内容
// （polish-profile-page-ux 3.2：此前 <main> 只包住行程档案，个人资料 section 落在地标之外）。
import { ProfileForm } from "../../components/ProfileForm";
import { PublicProfileForm } from "../../components/PublicProfileForm";
import styles from "../../components/UserModule.module.css";

export const dynamic = "force-dynamic";

export default function ProfilePage() {
  return (
    <main className={styles.page}>
      <ProfileForm />
      <PublicProfileForm />
    </main>
  );
}
