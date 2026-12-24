import { useState } from "react";
import { ApiError, apiFetch } from "../api/client";
import { t } from "../lib/copy";
import { track } from "../track";

interface HealthResponse {
  status: string;
}

export default function App() {
  const [result, setResult] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function probeHealth(): Promise<void> {
    setBusy(true);
    setResult(null);
    track("health_probe");
    try {
      await apiFetch<HealthResponse>("/health");
      setResult(t("health.ok"));
    } catch (err) {
      // 只按 code 呈现，不解析 message 文本（A1）
      const code = err instanceof ApiError ? err.code : "NETWORK_ERROR";
      setResult(t("health.error", { code }));
    } finally {
      setBusy(false);
    }
  }

  return (
    <main style={{ fontFamily: "system-ui, sans-serif", padding: "2rem", maxWidth: "36rem" }}>
      <h1>{t("app.title")}</h1>
      <p>
        <button onClick={probeHealth} disabled={busy}>
          {t("health.button")}
        </button>
      </p>
      {result != null && <p role="status">{result}</p>}
    </main>
  );
}
