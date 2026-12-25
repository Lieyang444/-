// 发布页壳（force-dynamic：会话页永不缓存）。登录判定在客户端组件——
// at/rt 的 Cookie Path 只覆盖 /api/bff*，页面路由上服务端看不到会话（ProfileForm 同法）。
import { ArticleForm } from "../../../../components/ArticleForm";

export const dynamic = "force-dynamic";

export default function CreateArticlePage() {
  return <ArticleForm />;
}
