// /verify-email?token=…（add-account-security R12 / tasks 4.2）。
// 服务端只做一件有判别力的事：形态闸门。不合形就地出文案、连请求都不发——省掉一次匿名端点的额度，
// 也不把任意外部字符串交给下游状态或 DOM。（token 本身不校验真伪：库里只有它的单向摘要，
// 服务端无从判断，能判断的只有 verify 端点。）
import { verificationToken } from "../../lib/account";
import { t } from "../../lib/copy";
import { VerifyPanel } from "../../components/VerifyPanel";

export const dynamic = "force-dynamic";

export default async function VerifyEmailPage({
  searchParams,
}: {
  searchParams: Promise<{ token?: string | string[] }>;
}) {
  const { token } = await searchParams;
  const valid = verificationToken(token);
  return (
    <main style={{ maxWidth: 380, margin: "48px auto", padding: "0 16px" }}>
      <h1 style={{ marginTop: 0 }}>{t("verify.title", undefined, "en")}</h1>
      {valid ? <VerifyPanel token={valid} /> : <p role="status">{t("verify.invalid", undefined, "en")}</p>}
    </main>
  );
}
