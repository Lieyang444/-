import { describe, expect, it } from "vitest";
import { en, type CopyKey } from "../src/lib/copy/en";
import { zh } from "../src/lib/copy/zh";
import { t } from "../src/lib/copy";

describe("copy dictionaries (A1)", () => {
  it("zh covers exactly the en key set", () => {
    expect(Object.keys(zh).sort()).toEqual((Object.keys(en) as CopyKey[]).sort());
  });

  it("t() interpolates {vars}", () => {
    expect(t("health.error", { code: "AUTH_REQUIRED" }, "zh")).toBe("后端请求失败（AUTH_REQUIRED）");
  });

  it("t() returns en templates verbatim", () => {
    expect(t("health.ok", undefined, "en")).toBe("Backend is UP");
  });
});
