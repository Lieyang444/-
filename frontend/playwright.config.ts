// E2E 配置（首页 hero 契约）：对应 tests/e2e/homepage-hero.spec.ts。
// 公约来源：openspec/specs/home/spec.md（R1/R2/R6）、specs/auth + specs/bff-credentials（登录浮层走 BFF）。
//
// 取数现实（写用例前必读）：首页四区块由 RSC/ISR 服务端直读 BACKEND_API_BASE，
// 浏览器侧 page.route() 拦不到这条服务端请求。因此：
//   · 默认复用已在 :3000 上跑的 dev server（reuseExistingServer），区块数据是"真实后端"还是
//     ".next/cache/fetch-cache 的 60s 陈旧副本"由环境决定 → 依赖具体区块显隐的用例在运行时
//     按实际状态 gate（state 不符即 testInfo.skip），不做假断言。
//   · E2E_DEGRADED=1 让 Playwright 自持 :3000 并把 BACKEND_API_BASE 指向不可达端口，
//     稳定复现 S1.2「上游不可达 → 只剩 hero 封面」降级形态（需 :3000 空闲）。
import { defineConfig, devices } from "@playwright/test";

const BASE_URL = process.env.E2E_BASE_URL ?? "http://localhost:3000";
const DEGRADED = process.env.E2E_DEGRADED === "1";

export default defineConfig({
  testDir: "./tests/e2e",
  outputDir: "./test-results/e2e",
  timeout: 30_000, // 单个测试 30s（硬约束）
  expect: { timeout: 10_000 },
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 1 : 0,
  reporter: [["list"], ["html", { outputFolder: "playwright-report", open: "never" }]],
  use: {
    baseURL: BASE_URL,
    // 需求 6：失败自动留证（截图 + trace + video，随 test-results 目录保留）
    screenshot: "only-on-failure",
    trace: "retain-on-failure",
    video: "retain-on-failure",
    actionTimeout: 10_000,
    navigationTimeout: 20_000,
    locale: "en-US", // 首页正文恒为 en（page.tsx 硬编码）；CTA/浮层随 locale 取字典
    timezoneId: "UTC",
    ignoreHTTPSErrors: true,
  },
  projects: [
    {
      name: "desktop",
      use: { ...devices["Desktop Chrome"], viewport: { width: 1280, height: 720 } },
    },
    {
      name: "mobile",
      use: {
        ...devices["Desktop Chrome"],
        viewport: { width: 375, height: 667 },
        deviceScaleFactor: 2,
        isMobile: true,
        hasTouch: true,
      },
    },
  ],
  // 默认复用用户已经在跑的 dev server；E2E_DEGRADED=1 时自持实例并注入不可达上游。
  webServer: DEGRADED
    ? {
        command: "npm run dev",
        url: BASE_URL,
        reuseExistingServer: false,
        timeout: 120_000,
        env: { BACKEND_API_BASE: "http://127.0.0.1:1" },
      }
    : {
        command: "npm run dev",
        url: BASE_URL,
        reuseExistingServer: true,
        timeout: 120_000,
      },
});
