// add-auth-pages 9.1：Auth 主链路浏览器回归（场景来源 openspec/specs/auth/spec.md R10 · S10.1–S10.6）。
//
// 与 homepage-hero.spec.ts 的关键差别：本文件**不打 page.route 桩**。它要证明的正是
// 「页面 → 同源 /api/bff/* → BFF（Cookie/token 内核）→ 后端」这条活链路，桩会把结论变成自证。
// 因此上游不可达时整组 skip（沿用 homepage 规格登记的"不做假断言"纪律）。
//
// 前置：先起 scripts/dev.sh（本机 MySQL 须在跑），再 `npm run test:e2e`。
// 项目纪律：本文件不入 scripts/check.sh —— 浏览器/E2E 验证交用户手动执行。
import { expect, test } from "@playwright/test";
import type { BrowserContext, Page } from "@playwright/test";

const EMAIL = `e2e-${Date.now()}@example.com`;
const PASSWORD = "E2e-passw0rd";

let live = false;
const NOT_LIVE = "上游不可达：本用例走真实 BFF + 后端（需 scripts/dev.sh 与本机 MySQL），不做假断言";

// 同一条会话要跨用例延续（注册 → 档案 → 登出 → 深链重登），故自建 context 而非每例新建。
let context: BrowserContext;
let page: Page;

test.beforeAll(async ({ browser, request }) => {
  const health = await request.get("/api/bff/health").catch(() => null);
  live = health?.status() === 200;
  if (!live) return;
  context = await browser.newContext();
  page = await context.newPage();
});

test.afterAll(async () => {
  if (live) await context?.close();
});

const emailBox = () => page.locator("#auth-email");
const passwordBox = () => page.locator("#auth-password");
const submit = () => page.locator('form button[type="submit"]');

async function signIn(email: string, password: string) {
  await emailBox().fill(email);
  await passwordBox().fill(password);
  await submit().click();
}

test("WT-AUTH-01 /login 与 /register 首屏 HTML 即含表单（S10.1）", async ({ request }) => {
  test.skip(!live, NOT_LIVE);
  for (const path of ["/login?next=/profile", "/register"]) {
    const res = await request.get(path);
    expect(res.ok(), path).toBeTruthy();
    const html = await res.text();
    // 未执行任何 JS 的响应体里就得有表单节点：SSR 出帧，不是客户端挂载产物。
    expect(html, path).toContain('id="auth-email"');
    expect(html, path).toContain('id="auth-password"');
    expect(html, path).not.toMatch(/accessToken|refreshToken/); // token 永不进页面
  }
});

test("WT-AUTH-02 未登录访问 /profile 由客户端结算跳登录并带回跳（S10.3）", async () => {
  test.skip(!live, NOT_LIVE);
  // 跳转由 ProfileForm 挂载后经 BFF 结算发起（凭据不到达页面路由，服务端无从判定）：
  // 因此这里等的是 URL 变化，而不是响应状态码。
  await page.goto("/profile", { waitUntil: "domcontentloaded" });
  await expect(page).toHaveURL(/\/login\?next=/);
  await expect(page).toHaveURL(/profile/);
});

test("WT-AUTH-03 凭据错误停在表单、按 code 出文案且 next 不丢（S10.5）", async () => {
  test.skip(!live, NOT_LIVE);
  await page.goto("/login?next=/profile", { waitUntil: "domcontentloaded" });
  const urlBefore = new URL(page.url()).search;
  await signIn(EMAIL, "wrong-password-here");
  await expect(page.getByRole("alert")).toBeVisible();
  await expect(page).toHaveURL(/\/login/);
  expect(new URL(page.url()).search).toBe(urlBefore); // 登录上下文不丢
});

test("WT-AUTH-04 注册新账户成功后落在站内根（S10.1/S10.6）", async () => {
  test.skip(!live, NOT_LIVE);
  await page.goto("/register", { waitUntil: "domcontentloaded" });
  await signIn(EMAIL, PASSWORD);
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByText(EMAIL)).toBeVisible(); // 挂件经 BFF 现查会话成功
});

test("WT-AUTH-05 /profile 已登录可开（S10.3 反向）", async () => {
  test.skip(!live, NOT_LIVE);
  await page.goto("/profile", { waitUntil: "domcontentloaded" });
  await expect(page).toHaveURL(/\/profile$/);
  await expect(page.getByRole("heading", { name: /trip profile/i })).toBeVisible();
});

test("WT-AUTH-06 已登录访问 /login 结算后回跳 next（S10.2）", async () => {
  test.skip(!live, NOT_LIVE);
  // 允许观察到"表单先出帧、随后被跳走"：凭据不到达页面路由，服务端无法提前判定（S10.2 AND 行）。
  await page.goto("/login?next=/profile", { waitUntil: "domcontentloaded" });
  await expect(page).toHaveURL(/\/profile$/);
});

test("WT-AUTH-07 非法 next 一律回落站内根，绝不跳外部主机（S10.4）", async ({ request }) => {
  test.skip(!live, NOT_LIVE);
  // 依赖 WT-AUTH-04/06 的已登录态：只有持会话时"回落 /"才是可观测的跳转。
  const BAD = ["//evil.example", "/\\evil.example", "https://evil.example/x", "javascript:alert(1)"];
  for (const raw of BAD) {
    // (1) 已登录 → 客户端结算出的跳转目标必须是 "/"，绝不落到外部主机。
    await page.goto(`/login?next=${encodeURIComponent(raw)}`, { waitUntil: "domcontentloaded" });
    await expect(page, raw).toHaveURL(/\/$/);
    expect(page.url(), raw).not.toContain("evil.example");

    // (2) 匿名 → 页面留在表单上（无服务端跳转），但 DOM 里可见的跳转载荷已被收敛为 "/"。
    // 原始 query 会被 RSC payload 回显，所以断言只看真实链接的 next 参数，不看整页 HTML。
    const res = await request.get(`/login?next=${encodeURIComponent(raw)}`);
    expect(res.status(), raw).toBe(200);
    expect(res.headers().location ?? "", raw).toBe("");
    const href = await res.text().then((h) => /href="(\/register\?next=[^"]*)"/.exec(h)?.[1] ?? "");
    expect(href, raw).toContain("next=");
    expect(new URL(href, "http://x").searchParams.get("next"), raw).toBe("/");
  }
});

test("WT-AUTH-08 登出后回落匿名（S10.6 埋点/会话一致）", async () => {
  test.skip(!live, NOT_LIVE);
  await page.goto("/", { waitUntil: "domcontentloaded" });
  await page.getByRole("button", { name: /sign out/i }).click();
  await expect(page.getByRole("link", { name: /sign in/i })).toBeVisible();
});

test("WT-AUTH-09 深链 /login?next=/profile 重登后跳回 /profile（S10.3）", async () => {
  test.skip(!live, NOT_LIVE);
  await page.goto("/login?next=/profile", { waitUntil: "domcontentloaded" });
  await signIn(EMAIL, PASSWORD);
  await expect(page).toHaveURL(/\/profile$/);
  await expect(page.getByRole("heading", { name: /trip profile/i })).toBeVisible();
});
