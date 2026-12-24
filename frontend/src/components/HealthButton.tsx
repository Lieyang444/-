"use client";

import { useState } from "react";
import { apiFetch, ApiError } from "../lib/api";
import { t } from "../lib/copy";
import { track } from "../lib/track";

export function HealthButton() {
  const [state, setState] = useState<{ kind: "idle" } | { kind: "ok" } | { kind: "err"; code: string }>({
    kind: "idle",
  });

  async function onClick() {
    track("health_probe");
    try {
      await apiFetch<{ status: string }>("/health");
      setState({ kind: "ok" });
    } catch (e) {
      setState({ kind: "err", code: e instanceof ApiError ? e.code : "NETWORK" });
    }
  }

  return (
    <div>
      <button onClick={onClick}>{t("health.button")}</button>
      {state.kind === "ok" && <p>{t("health.ok")}</p>}
      {state.kind === "err" && <p>{t("health.error", { code: state.code })}</p>}
    </div>
  );
}
