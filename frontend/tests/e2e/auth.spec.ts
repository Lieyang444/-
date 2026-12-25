// add-auth-pages 9.1：Auth 主链路浏览器回归（场景来源 openspec/specs/auth/spec.md R10 · S10.1–S10.6）。
//
// 与 homepage-hero.spec.ts 的关键差别：本文件**不打 page.route 桩**。它要证明的正是
// 「页面 → 同源 /api/bff/* → BFF（Cookie/token 内核）→ 后端」这条活链路，桩会把结论变成自证。
// 因此上游不可达时整组 skip（沿用 homepage 规格登记的"不做假断言"纪律）。
//
// 前置：先起 scripts/dev.sh（本机 MySQL 须在跑），再 `npm run test:e2e`。
// 项目纪律：本文件不入 scripts/check.sh —— 浏览器/E2E 验证交用户手动执行。
//
// 写用例前必读的三条现实（都是实测换来的，别改回去）：
//  1. 会话跨用例延续，而 context 在 beforeAll 里自建、只对**当前 worker** 可见。config 里
//     fullyParallel 会把同一文件的用例分发到不同 worker → 每条用例看到的是自己的匿名 context
//     （实测：注册已成功，后面的 /profile 却仍是匿名）。故整文件必须 serial 单 worker。
//  2. 交互前必须过 gateHydration()：水合前点提交走浏览器原生提交，POST 不会发出。
//  3. dev 下 Next 的调试徽标自带 role="alert"（在 main 之外），全页 getByRole("alert") 会假通过。
//  4. 登出必须用**真实鼠标点击**，别为了"稳定"改成 dispatchEvent —— 正是真实点击抓到了
//     刊名 h1（line-height 0.92 的行内盒向上溢出）吞掉 mastRow 命中的死区：宽屏上点
//     "退出登录"POST 根本不发出，窄屏字号小不复现，故只有 desktop 项目红。已修（.wordmark
//     pointer-events: none）；改走合成事件只会把这个真实缺陷永久盖住。
import { expect, test } from "@playwright/test";
import type { BrowserContext, Page } from "@playwright/test";
import { en } from "../../src/lib/copy/en";

const PASSWORD = "E2e-passw0rd";
let EMAIL = "";

let live = false;
const NOT_LIVE = "上游不可达：本用例走真实 BFF + 后端（需 scripts/dev.sh 与本机 MySQL），不做假断言";

// 同一条会话要跨用例延续（注册 → 档案 → 登出 → 深链重登），见文件头现实 1。
let context: BrowserContext;
let page: Page;

test.describe.configure({ mode: "serial" });

test.beforeAll(async ({ browser, request }, testInfo) => {
  const health = await request.get("/api/bff/health").catch(() => null);
  live = health?.status() === 200;
  if (!live) return;
  // 邮箱带 workerIndex：万一将来被拆开并行，也不会两条用例抢同一邮箱（第二个撞 EMAIL_TAKEN）。
  EMAIL = `e2e-${Date.now()}-${testInfo.workerIndex}@example.com`;
  // 自建 context 不继承 config 的 use.*（locale/timezone 会退回系统语言）。
  // 语言必须钉住：下面的断言按英文字典文案取节点（"Sign in" / "Trip profile"）。
  const { locale, timezoneId } = test.info().project.use;
  context = await browser.newContext({ locale, timezoneId });
  page = await context.newPage();
});

test.afterAll(async () => {
  if (live) await context?.close();
});

const emailBox = () => page.locator("#auth-email");
const passwordBox = () => page.locator("#auth-password");
const submit = () => page.locator('form button[type="submit"]');
/** 表单内的错误行：必须限定作用域，见文件头现实 3。 */
const formAlert = () => page.locator('form [role="alert"]');
/** 只认 path：/login?next=/profile 也能匹配上 /\/profile$/，用正则判跳转会被骗。 */
const pathname = () => new URL(page.url()).pathname;
const nextParam = () => new URL(page.url()).searchParams.get("next");

/** A1 纪律的可断言形：alert 只能是字典里登记过的 auth.err.* 文案，永不是后端 message。 */
const ERR_COPY: Set<string> = new Set(
  Object.entries(en)
    .filter(([key]) => key.startsWith("auth.err."))
    .map(([, value]) => value),
);

/**
 * 等 React 完成水合（DOM 节点上出现 __reactProps$ 内部键，实测 React 19 水合时挂上）。
 * 为什么必须等：水合前点提交走的是浏览器原生表单提交 —— form 无 method、输入框无 name，
 * 于是发出 `GET /login?`，把 next 冲成一空 query，POST /api/bff/auth/login 根本没发出。
 * 填值同理：水合前 fill 会被受控组件的初始 state 覆盖掉。
 */
async function gateHydration() {
  await page.waitForFunction(() => {
    const f = document.querySelector("form");
    return !!f && Object.keys(f).some((k) => k.startsWith("__reactProps$"));
  });
}

async function signIn(email: string, password: string) {
  await gateHydration();
  await emailBox().fill(email);
  await passwordBox().fill(password);
  await submit().click();
}

/** 会话现状直接问 BFF（与页面同一 cookie jar），不靠页面文案猜。 */
const sessionStatus = async () => (await context.request.get("/api/bff/auth/me")).status();

async function ensureAnonymous() {
  if ((await sessionStatus()) !== 401) {
    await page.goto("/", { waitUntil: "domcontentloaded" });
    // 挂件未 loaded 时返回 null，click() 自己会等到节点出现，不需要水合门（首页没有 form）。
    await page.getByRole("button", { name: /sign out/i }).click();
    await expect(page.getByRole("link", { name: /sign in/i })).toBeVisible();
  }
}

/** 会话前置：不依赖"上一条用例刚好注册过"。首次走注册，注册撞车则走登录。 */
async function ensureSession() {
  if ((await sessionStatus()) === 200) return;
  await page.goto("/register", { waitUntil: "domcontentloaded" });
  await signIn(EMAIL, PASSWORD);
  // 先等注册落点再决定要不要补登录：click() 只保证事件派发过，POST 与跳转都还没落地，
  // 立刻读 pathname 必然还是 "/register" → 每次白跑一遍登录（trace 里 1 register + 1 login）。
  const landed = await page
    .waitForFunction(
      () => new URL(location.href).pathname === "/" || !!document.querySelector('form [role="alert"]'),
      undefined,
      { timeout: 15_000 },
    )
    .then(() => pathname() === "/")
    .catch(() => false);
  if (!landed) {
    await page.goto("/login", { waitUntil: "domcontentloaded" });
    await signIn(EMAIL, PASSWORD);
  }
  await expect.poll(pathname).toBe("/");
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
  await ensureAnonymous();
  // 跳转由 ProfileForm 挂载后经 BFF 结算发起（凭据不到达页面路由，服务端无从判定）：
  // 因此这里等的是 URL 变化，而不是响应状态码。
  await page.goto("/profile", { waitUntil: "domcontentloaded" });
  await expect.poll(pathname).toBe("/login");
  expect(nextParam()).toBe("/profile");
});

test("WT-AUTH-03 凭据错误停在表单、按 code 出文案且 next 不丢（S10.5）", async () => {
  test.skip(!live, NOT_LIVE);
  await ensureAnonymous();
  await page.goto("/login?next=/profile", { waitUntil: "domcontentloaded" });
  await signIn(EMAIL, "wrong-password-here");
  await expect(formAlert()).toBeVisible();
  const text = (await formAlert().textContent())?.trim() ?? "";
  expect(ERR_COPY.has(text), `alert 文案应取自字典 auth.err.*，实得：${text}`).toBeTruthy();
  await expect.poll(pathname).toBe("/login");
  expect(nextParam(), "登录上下文不丢").toBe("/profile");
  // 回跳上下文还得活着：互跳链接（真实 URL，可后退）也带上同一个 next。
  await expect(page.locator('form a[href*="register"]')).toHaveAttribute("href", /next=%2Fprofile/);
});

test("WT-AUTH-04 注册新账户成功后落在站内根（S10.1/S10.6）", async () => {
  test.skip(!live, NOT_LIVE);
  await page.goto("/register", { waitUntil: "domcontentloaded" });
  await signIn(EMAIL, PASSWORD);
  await expect.poll(pathname).toBe("/");
  await expect(page.getByText(EMAIL)).toBeVisible(); // 挂件经 BFF 现查会话成功
});

test("WT-AUTH-05 /profile 已登录可开（S10.3 反向）", async () => {
  test.skip(!live, NOT_LIVE);
  await ensureSession();
  await page.goto("/profile", { waitUntil: "domcontentloaded" });
  await expect.poll(pathname).toBe("/profile");
  // 断言已登录分支才渲染的控件：needAuth 分支同样出 <h1>Trip profile</h1>，拿标题当凭据是假断言。
  await expect(page.locator("#pf-city")).toBeVisible();
});

test("WT-AUTH-06 已登录访问 /login 结算后回跳 next（S10.2）", async () => {
  test.skip(!live, NOT_LIVE);
  await ensureSession();
  // 允许观察到"表单先出帧、随后被跳走"：凭据不到达页面路由，服务端无法提前判定（S10.2 AND 行）。
  await page.goto("/login?next=/profile", { waitUntil: "domcontentloaded" });
  await expect.poll(pathname).toBe("/profile");
});

test("WT-AUTH-07 非法 next 一律回落站内根，绝不跳外部主机（S10.4）", async ({ request }) => {
  test.skip(!live, NOT_LIVE);
  await ensureSession();
  const BAD = ["//evil.example", "/\\evil.example", "https://evil.example/x", "javascript:alert(1)"];
  for (const raw of BAD) {
    // (1) 已登录 → 客户端结算出的跳转目标必须是 "/"，绝不落到外部主机。
    await page.goto(`/login?next=${encodeURIComponent(raw)}`, { waitUntil: "domcontentloaded" });
    await expect.poll(pathname, raw).toBe("/");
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
  await ensureSession();
  await page.goto("/", { waitUntil: "domcontentloaded" });
  await page.getByRole("button", { name: /sign out/i }).click();
  await expect(page.getByRole("link", { name: /sign in/i })).toBeVisible();
  // 挂件出匿名态之外，BFF 侧也得真是匿名（否则只是 UI 自己抹掉了 me）。
  await expect.poll(sessionStatus).toBe(401);
});

test("WT-AUTH-09 深链 /login?next=/profile 重登后跳回 /profile（S10.3）", async () => {
  test.skip(!live, NOT_LIVE);
  await ensureAnonymous();
  await page.goto("/login?next=/profile", { waitUntil: "domcontentloaded" });
  await signIn(EMAIL, PASSWORD);
  await expect.poll(pathname).toBe("/profile");
  await expect(page.locator("#pf-city")).toBeVisible();
});
