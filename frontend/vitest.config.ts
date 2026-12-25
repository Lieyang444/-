// vitest 与 Playwright 分层：单测收 tests/**/*.test.ts；tests/e2e/** 属 @playwright/test
// （由 npx playwright test 驱动），若被 vitest 收集会因缺少浏览器 fixture 直接失败。
import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["tests/**/*.test.ts"],
    exclude: ["tests/e2e/**", "node_modules/**", ".next/**"],
  },
});
