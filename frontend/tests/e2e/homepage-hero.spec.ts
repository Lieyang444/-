// 首页 hero / 区块显隐 E2E（Playwright）。
// 场景来源：openspec/specs/home/spec.md（R1/R2/R6）＋ specs/auth ＋ specs/bff-credentials（登录浮层经 BFF）。
// home spec 以 S 编号条款表述行为（无字面 WHEN/THEN），本文件按"每个 WHEN/THEN 一个 test()"落块，
// 块首注释逐条给出 WHEN/THEN 原文与其条款号，便于回溯。
//
// 确定性边界（重要）：
//  · 浏览器侧 page.route() 只能拦浏览器发起的请求（BFF `/api/bff/*`、点击导航），
//    拦不到首页 RSC/ISR 对 BACKEND_API_BASE 的服务端取数 → 四区块的数据面由环境决定。
//    因此：只断言"状态无关的契约"（WT-01/02/03/04/05/06/07/08/10/12/14）；
//    依赖具体区块是否渲染的用例（WT-09/11/13）先探测实际状态，状态不符即 testInfo.skip，
//    绝不为凑绿而放宽断言。降级态可用 `E2E_DEGRADED=1 npx playwright test` 稳定复现。
//  · 埋点是 A5 骨架实现（lib/track.ts = console.debug），故曝光/点击断言走 console 通道，
//    而非网络请求。
import { test, expect, type ElementHandle, type Locator, type Page } from "@playwright/test";

const WORDMARK = "WanderChina";
const HERO_CTA_EN = "Stuck in China? Ask now"; // copy/en "home.hero.cta"
const HERO_CTA_ZH = "在中国遇到难题？立即提问"; // copy/zh 同键
const DECK = "Guides, live answers and scenario cards for travellers touching down in China";

/** home spec R1 四区块（前端固定 h2 文案，恒 en）。 */
const SECTION_TITLES = {
  editorPicks: "Editor\u2019s picks",
  hotAttractions: "Popular attractions",
  hotPosts: "Popular questions",
  sceneEntries: "Popular scenarios",
} as const;

/** S6.1 固定展示序（guides 枚举去掉 other）→ 字典 en 值。 */
const SCENE_TAG_LABELS = ["Payment", "Transit", "Booking", "Medical", "Refund", "Dining"] as const;

const wordmark = (page: Page): Locator =>
  page.getByRole("heading", { level: 1, name: WORDMARK, exact: true });
const heroCta = (page: Page): Locator => page.getByRole("button", { name: HERO_CTA_EN, exact: true });
const heroCtaZh = (page: Page): Locator => page.getByRole("button", { name: HERO_CTA_ZH, exact: true });
const sectionHeading = (page: Page, title: string): Locator =>
  page.getByRole("heading", { level: 2, name: title, exact: true });
const sectionBox = (page: Page, title: string): Locator =>
  page.locator("main > section").filter({ has: sectionHeading(page, title) });

async function renderedSections(page: Page): Promise<string[]> {
  const hit: string[] = [];
  for (const [key, title] of Object.entries(SECTION_TITLES)) {
    if ((await sectionHeading(page, title).count()) > 0) hit.push(key);
  }
  return hit;
}

/** 会话现查（HeroCta 点击时 / AccountWidget 挂载时都走这条同源 BFF）。 */
function stubMe(page: Page, me: { id: string; email: string; createdAt: string } | null): void {
  void page.route("**/api/bff/auth/me", (route) =>
    route.fulfill(
      me
        ? { status: 200, contentType: "application/json", body: JSON.stringify(me) }
        : {
            status: 401,
            contentType: "application/json",
            body: JSON.stringify({ code: "AUTH_REQUIRED", message: "Sign in to continue." }),
          },
    ),
  );
}

function stubLoginOk(page: Page): void {
  void page.route("**/api/bff/auth/login", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({ user: { id: "u_e2e", email: "e2e@example.com", createdAt: "2026-01-01T00:00:00Z" } }),
    }),
  );
}

const signedInMe = { id: "u_e2e", email: "e2e@example.com", createdAt: "2026-01-01T00:00:00Z" };

let trackLogs: string[] = [];

test.beforeEach(async ({ page }) => {
  // 统一导航入口：所有用例都从首页 ready 态起步（刊头出现即 SSR 出帧 + 首屏可交互）。
  trackLogs = [];
  page.on("console", (msg) => trackLogs.push(msg.text()));
  await page.goto("/", { waitUntil: "domcontentloaded" });
  await expect(wordmark(page)).toBeVisible();
});

test("WT-HOME-01 hero 封面常驻", async ({ page }) => {
  // WHEN 打开首页（上游可达 / 故障隔离 / ISR 陈旧副本三种状态皆适用）
  // THEN S6.2+S1.2：封面与 hero CTA 恒渲染且可点——刊头、Issue 行、双行 Didone 大字、deck、
  //      城市跑马灯、CTA 全部就位（"后端不可达 → hero 封面常驻可点"）
  await expect(page.getByText("Issue 01 \u2014 Field Edition", { exact: true })).toBeVisible();
  await expect(page.getByText("China,", { exact: true })).toBeVisible();
  await expect(page.getByText("decoded.", { exact: true })).toBeVisible();
  await expect(page.getByText(DECK)).toBeVisible();
  await expect(page.getByText(/Beijing \u2014 Shanghai \u2014 Xi/).first()).toBeVisible();
  await expect(heroCta(page)).toBeVisible();
  await expect(heroCta(page)).toBeEnabled();
});

test("WT-HOME-02 hero 文案取 en 字典", async ({ page }) => {
  // WHEN locale=en-US 打开首页
  // THEN S6.2：hero CTA 文案逐字等于 copy/en "home.hero.cta"（草案 F4 原文），不做任何拼接改写
  await expect(heroCta(page)).toHaveText(HERO_CTA_EN);
});

test.describe("locale=zh-CN", () => {
  test.use({ locale: "zh-CN" });

  test("WT-HOME-03 hero 文案 zh/en 同键", async ({ page }) => {
    // WHEN locale=zh-CN 打开首页（SSR 无 navigator 先出 en，水合后按 navigator.language 换 zh）
    // THEN S6.2：同一字典键输出 copy/zh "home.hero.cta"，键集不缺失（web-first 断言覆盖水合竞态）
    await expect(heroCtaZh(page)).toBeVisible();
    await expect(heroCtaZh(page)).toHaveText(HERO_CTA_ZH);
  });
});

test("WT-HOME-04 hero 点击埋点", async ({ page }) => {
  // WHEN 游客在首页点击 hero CTA
  // THEN S6.3：上报 home_cta_click 且 props 含 {ctaType:"hero"}（A5 白名单事件名逐字）
  stubMe(page, null);
  await heroCta(page).click();
  await expect
    .poll(() => trackLogs.filter((l) => l.includes("home_cta_click") && l.includes("hero")).length, {
      timeout: 5_000,
    })
    .toBeGreaterThanOrEqual(1);
});

test("WT-HOME-05 匿名点击先拉登录浮层", async ({ page }) => {
  // WHEN 未登录（BFF /auth/me → 401 AUTH_REQUIRED）点击 hero CTA
  // THEN S6.2：不跳 /ask，就地拉起登录浮层（role=dialog，初始 mode=login），URL 停在 "/"
  stubMe(page, null); // me 在点击时才现查，导航后装桩即生效
  await heroCta(page).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  await expect(dialog.getByLabel(/email/i)).toBeVisible();
  await expect(dialog.getByLabel(/password/i)).toBeVisible();
  await expect(page).toHaveURL(/\/$/);
  await expect(page).not.toHaveURL(/\/ask$/);
});

test("WT-HOME-06 登录态点击直达 /ask", async ({ page }) => {
  // WHEN 已登录（BFF /auth/me → 200 user）点击 hero CTA
  // THEN S6.2：heroClickPlan=navigate → 直接进 /ask，且不出现登录浮层
  stubMe(page, signedInMe);
  await page.reload({ waitUntil: "domcontentloaded" }); // me 在 AccountWidget 挂载即发，需装桩后再取帧
  await expect(wordmark(page)).toBeVisible();
  await heroCta(page).click();
  await page.waitForURL("**/ask");
  await expect(page).toHaveURL(/\/ask$/);
  await expect(page.getByRole("dialog")).toHaveCount(0);
});

test("WT-HOME-07 浮层登录成功后携带进入", async ({ page }) => {
  // WHEN 游客点击 hero CTA → 浮层内提交邮箱密码且 BFF 登录成功（token 只在 HttpOnly Cookie，响应体无 token）
  // THEN S6.2：onAuthed 关浮层并携带进入 /ask（服务端无状态，衔接收在前端）
  stubMe(page, null);
  stubLoginOk(page);
  await heroCta(page).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  await dialog.getByLabel(/email/i).fill("e2e@example.com");
  await dialog.getByLabel(/password/i).fill("hunter2hunter2");
  await dialog.getByRole("button", { name: /sign in/i }).click();
  await page.waitForURL("**/ask");
  await expect(page).toHaveURL(/\/ask$/);
});

test("WT-HOME-08 浮层可关且不落到 /ask", async ({ page }) => {
  // WHEN 游客从 hero CTA 打开的登录浮层点「关闭」（或点遮罩）
  // THEN account spec：浮层收起、会话不变，页面停在首页（hero 仍可继续点击）
  stubMe(page, null);
  await heroCta(page).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  await dialog.getByRole("button", { name: /close/i }).click();
  await expect(dialog).toHaveCount(0);
  await expect(page).toHaveURL(/\/$/);
  await expect(heroCta(page)).toBeEnabled();
});

test("WT-HOME-09 上游不可达只剩封面", async ({ page }, testInfo) => {
  // WHEN /api/v1/home/sections 不可达（RSC 取数抛错 → loadSections() 返回 null）
  // THEN S1.2：四区块零像素——不渲染标题、不渲染空骨架；hero 封面照常可点
  const rendered = await renderedSections(page);
  testInfo.skip(
    rendered.length > 0,
    `当前非 S1.2 降级态（已渲染 ${rendered.join("/")}）；用 E2E_DEGRADED=1 复现上游不可达`,
  );
  for (const title of Object.values(SECTION_TITLES)) {
    await expect(sectionHeading(page, title)).toHaveCount(0);
  }
  await expect(page.locator("main > section")).toHaveCount(1); // 仅封面 section
  await expect(heroCta(page)).toBeEnabled();
});

test("WT-HOME-10 区块出现即非空", async ({ page }) => {
  // WHEN 任一并列区块渲染出来（数据为 null 或 items:[] 时走 WT-09 的零像素路径）
  // THEN S1.2 前端规则：区块整体隐藏 ⇒ 渲染出的区块必含 ≥1 条可点条目，绝不出现空态/空骨架
  const rendered = await renderedSections(page);
  for (const key of rendered) {
    const title = SECTION_TITLES[key as keyof typeof SECTION_TITLES];
    const box = sectionBox(page, title);
    await expect(box).toHaveCount(1);
    await expect(box.locator("li").first()).toBeVisible();
    expect(await box.locator("a").count()).toBeGreaterThanOrEqual(1);
  }
  // 一个区块都没渲染时本用例同样成立（零像素即"不显示空态"的最强形态）
});

test("WT-HOME-11 场景卡固定 6 位序", async ({ page }, testInfo) => {
  // WHEN sceneEntries 区块渲染出来
  // THEN S6.1：tile 序为固定 [payment, transit, booking, medical, refund, dining] 的子序，
  //      同 tag 不重复占位、无 other/脏 tag（缺卡跳过不占空位）
  const rendered = await renderedSections(page);
  testInfo.skip(!rendered.includes("sceneEntries"), "sceneEntries 未渲染（无 published 卡或上游不可达）");
  const box = sectionBox(page, SECTION_TITLES.sceneEntries);
  const handles: Array<ElementHandle> = [];
  for (const label of SCENE_TAG_LABELS) {
    const tag = box.getByText(label, { exact: true });
    if ((await tag.count()) > 0) handles.push(await tag.first().elementHandle());
  }
  expect(handles.length).toBeGreaterThanOrEqual(1);
  expect(handles.length).toBeLessThanOrEqual(SCENE_TAG_LABELS.length);
  const ascending = await page.evaluate((els) => {
    for (let i = 0; i < els.length - 1; i += 1) {
      const rel = els[i].compareDocumentPosition(els[i + 1]);
      if (!(rel & Node.DOCUMENT_POSITION_FOLLOWING)) return false;
    }
    return true;
  }, handles);
  expect(ascending).toBe(true);
  await expect(box.getByText("other", { exact: true })).toHaveCount(0);
});

test("WT-HOME-12 卡片路由契约", async ({ page }) => {
  // WHEN 首页各区块的条目渲染完成
  // THEN S6.2/S2.1/S4.3：tile → /cards/{slug}、热帖 → /posts/{id}、攻略与推荐位 guide 目标
  //      → /attractions/{slug}；路径均经 lib/home 唯一出口拼串（encodeURIComponent 语义）
  const rendered = await renderedSections(page);
  const rules: Record<string, RegExp> = {
    editorPicks: /^\/(attractions|cards)\//,
    hotAttractions: /^\/attractions\//,
    hotPosts: /^\/posts\//,
    sceneEntries: /^\/cards\//,
  };
  for (const key of rendered) {
    const title = SECTION_TITLES[key as keyof typeof SECTION_TITLES];
    const hrefs = await sectionBox(page, title)
      .locator("a")
      .evaluateAll((els) => els.map((e) => e.getAttribute("href") ?? ""));
    expect(hrefs.length).toBeGreaterThanOrEqual(1);
    for (const href of hrefs) expect(href).toMatch(rules[key]);
  }
});

test("WT-HOME-13 区块曝光埋点每页 1 次", async ({ page }, testInfo) => {
  // WHEN 区块首次进入视口，随后滚开再滚回
  // THEN S6.3：home_section_view 每页每区块只上报 1 次（命中即 disconnect，曝光宁缺勿重）
  const rendered = await renderedSections(page);
  testInfo.skip(rendered.length === 0, "无区块可曝光（上游不可达，见 WT-09）");
  const key = rendered[0];
  const title = SECTION_TITLES[key as keyof typeof SECTION_TITLES];
  const box = sectionBox(page, title);
  await box.scrollIntoViewIfNeeded();
  const views = () => trackLogs.filter((l) => l.includes("home_section_view") && l.includes(key)).length;
  await expect
    .poll(views, { timeout: 5_000 })
    .toBeGreaterThanOrEqual(1);
  await page.evaluate(() => window.scrollTo(0, 0));
  await box.scrollIntoViewIfNeeded();
  await page.waitForTimeout(300);
  expect(views()).toBe(1);
});

test("WT-HOME-14 移动端 hero CTA 与浮层可用", async ({ page }) => {
  // WHEN 视口 375×667（移动端仿真）打开首页并点击 hero CTA
  // THEN S6.2＋account：CTA 可点（Playwright actionability：可见/稳定/能收事件），
  //      登录浮层的邮箱框在视口内可见可填（浮层不溢出、不需要横向滚动）
  const cta = heroCta(page);
  await expect(cta).toBeVisible();
  await cta.scrollIntoViewIfNeeded();
  stubMe(page, null);
  await cta.click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  const email = dialog.getByLabel(/email/i);
  await expect(email).toBeVisible();
  const box = await email.boundingBox();
  const viewport = page.viewportSize();
  expect(box).not.toBeNull();
  expect(viewport).not.toBeNull();
  expect(box!.x).toBeGreaterThanOrEqual(0);
  expect(box!.x + box!.width).toBeLessThanOrEqual(viewport!.width + 1);
  await email.fill("e2e@example.com");
  await expect(email).toHaveValue("e2e@example.com");
});
