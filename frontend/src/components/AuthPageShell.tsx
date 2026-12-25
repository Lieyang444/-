// Auth 页壳（add-auth-pages 3.1/3.2）：RSC，服务端出标题与副标题（服务端主语言 en，
// 客户端按 locale 水合成 zh）；表单是 AuthForm —— 与浮层同一份实现（S10.6）。
// 关键：这里的 <form>/<input> 由服务端渲染进首屏 HTML，不靠客户端挂载（S10.1）。
import { t } from "../lib/copy";
import { AuthForm, type AuthMode } from "./AuthForm";

interface Props {
  mode: AuthMode;
  /** 合法回跳目标（服务端已 safeNext 收敛，恒为非空站内路径） */
  target: string;
  /**
   * 服务端渲染的一条状态说明（add-account-security 4.1：改密成功后被送回这里时说明为什么）。
   * 只接受调用方算好的固定文案，绝不把 query 参数原样渲染进 DOM。
   */
  notice?: string;
}

export function AuthPageShell({ mode, target, notice }: Props) {
  return (
    <main style={{ maxWidth: 380, margin: "48px auto", padding: "0 16px" }}>
      <h1 style={{ marginTop: 0 }}>{t(mode === "login" ? "auth.signIn" : "auth.signUp", undefined, "en")}</h1>
      <p>{t(mode === "login" ? "auth.loginSubtitle" : "auth.registerSubtitle", undefined, "en")}</p>
      {notice ? <p role="status">{notice}</p> : null}
      {/* target 一处收敛、三处使用：成功后跳它、挂载时若已有会话也跳它、互跳链接带上它。
          "已有会话"只能由客户端经 BFF 结算得知（凭据不到达页面路由，见 change 的 design.md）。 */}
      <AuthForm initialMode={mode} links redirectTo={target} resumeTo={target} nextForSwitch={target} />
    </main>
  );
}
