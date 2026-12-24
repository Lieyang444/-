import Link from "next/link";
import { serverFetch } from "../server/backend";
import { AccountWidget } from "../components/AccountWidget";
import { HealthButton } from "../components/HealthButton";
import { t } from "../lib/copy";

// SSR 首页（骨架件）：服务端直连后端 health 渲染一态；失败不崩页（降级文案）。
export const dynamic = "force-dynamic";

async function serverHealthUp(): Promise<boolean> {
  try {
    const health = await serverFetch<{ status: string }>("/api/v1/health");
    return health.status === "UP";
  } catch {
    return false;
  }
}

export default async function HomePage() {
  const up = await serverHealthUp();
  return (
    <main>
      <h1>{t("app.title", undefined, "en")}</h1>
      <p>{up ? t("health.serverUp", undefined, "en") : t("health.serverDown", undefined, "en")}</p>
      <p>
        <Link href="/attractions">{t("nav.guides", undefined, "en")}</Link>
      </p>
      <AccountWidget />
      <HealthButton />
    </main>
  );
}
