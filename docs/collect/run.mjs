#!/usr/bin/env node
/**
 * 离线人工触发的采集作业（add-attraction-fact-collection R13 / design D4·D7）。
 *
 * 依赖面（这是硬约束，不是风格）：只用 **已存在** 的 `@playwright/test` 里的 chromium
 * （`frontend/package.json` 的 devDependency，从那里 createRequire 解析）+ node 内置
 * `fs`/`path`/`crypto`/`url`。`frontend/package.json` 与 `backend/pom.xml` 零改；
 * 本文件也不得出现任何数据库客户端或写库语句——候选唯一的上库路径是 admin 端点（见 import.mjs）。
 *
 * 顺序即合规（D7.1）：robots 先重取并 **落盘**，再决定是否访问目标 URL。
 * 反过来（先访问再看 robots）等于把"没查"变成"来不及查"。
 *
 * 用法：
 *   node docs/collect/run.mjs --offline --plan docs/collect/plan.example.json
 *   node docs/collect/run.mjs --plan docs/collect/plan.json --ua "wanderchina-collect/1.0"
 *
 * 产出：
 *   docs/collect/snapshots/<runId>/<host>__<slug>.txt   证据文本（喂提取器的那一份，非整页 HTML）
 *   docs/collect/robots/<host>-<YYYYMMDD>.txt           本次作业重取的 robots 原文
 *   docs/collect/runs/<runId>/manifest.jsonl            每源一行，0 产出的源也占一行
 */
import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync, existsSync, readdirSync, appendFileSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = resolve(HERE, '..', '..');            // 仓库根（docs/collect 的上两级）
const SNAP_ROOT = join(ROOT, 'docs', 'collect', 'snapshots');
const ROBOTS_ROOT = join(ROOT, 'docs', 'collect', 'robots');
const RUNS_ROOT = join(ROOT, 'docs', 'collect', 'runs');
const MIN_INTERVAL_MS = 5000;                       // D7.3：限速 ≥5 s/请求
const MAX_REQUESTS = 60;                            // D7.3：单次作业 ≤60 请求
const MAX_SNAPSHOT_BYTES = 65536;                   // 64 KB：与 admin body 闸同量级，超即截断并记账
/** 关键字段判据（D7.2 / 失败模式表）：一个都没命中 ⇒ 该来源 0 产出，绝不"由模型补齐"。 */
const FIELD_MARKERS = ['开放时间', '营业时间', '开馆', '地址', '门票', '票价', '预约'];
const TIME_RE = /\d{1,2}:\d{2}/;

const args = process.argv.slice(2);
const flag = (n) => args.includes(n);
const opt = (n, d) => { const i = args.indexOf(n); return i < 0 ? d : args[i + 1]; };
const OFFLINE = flag('--offline');
const PLAN = resolve(ROOT, opt('--plan', join('docs', 'collect', 'plan.example.json')));
const UA = opt('--ua', 'wanderchina-collect/1.0 (offline operator job)');
const now = new Date();
const RUN_ID = opt('--run-id', now.toISOString().replace(/[-:]|\.\d{3}/g, '').replace('T', 'T').slice(0, 15) + 'Z');
const DAY = RUN_ID.slice(0, 8);
const MANIFEST = join(RUNS_ROOT, RUN_ID, 'manifest.jsonl');

if (!existsSync(PLAN)) {
  console.error(`plan 不存在：${PLAN}`);
  process.exit(2);
}
const plan = JSON.parse(readFileSync(PLAN, 'utf8'));
mkdirSync(join(SNAP_ROOT, RUN_ID), { recursive: true });
mkdirSync(ROBOTS_ROOT, { recursive: true });
mkdirSync(RUNS_ROOT, { recursive: true });
mkdirSync(dirname(MANIFEST), { recursive: true });

// chromium 从 frontend/node_modules 解析：docs/ 下没有 node_modules，直接 import 找不到。
// 刻意不 npm install——依赖面零增长是 proposal 的批准条件之一。
const requireFromFrontend = createRequire(join(ROOT, 'frontend', 'collect-resolver.cjs'));
const { chromium } = requireFromFrontend('@playwright/test');

let requests = 0;
let lastAt = 0;

const sha256 = (buf) => createHash('sha256').update(buf).digest('hex');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
/** manifest 要进 git：路径一律仓库相对 + 正斜杠，否则每次作业的 diff 全是机器差异。 */
const relPosix = (p) => relative(ROOT, resolve(ROOT, p)).replaceAll('\\', '/');

// ===== robots =====

/** RFC 9309 子集 + Google 语义：前缀匹配、`*` 通配、结尾 `$` 锚点；`Disallow:` 空值＝全放。 */
function parseRobots(text) {
  const groups = [];
  let cur = null;
  for (const raw of String(text).split(/\r?\n/)) {
    const line = raw.split('#')[0].trim();
    if (!line) continue;
    const i = line.indexOf(':');
    if (i < 0) continue;
    const key = line.slice(0, i).trim().toLowerCase();
    const val = line.slice(i + 1).trim();
    if (key === 'user-agent') {
      cur = { ua: val.toLowerCase(), rules: [] };
      groups.push(cur);
    } else if (cur && (key === 'disallow' || key === 'allow')) {
      cur.rules.push({ op: key, val });
    }
  }
  return groups;
}

function rulesFor(groups, ua) {
  const u = ua.toLowerCase();
  const exact = groups.find((g) => g.ua === u);
  return (exact || groups.find((g) => g.ua === '*') || { rules: [] }).rules;
}

function patternRe(val) {
  const anchored = val.endsWith('$');
  const body = (anchored ? val.slice(0, -1) : val)
    .split('*')
    .map((s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
    .join('.*');
  return new RegExp('^' + body + (anchored ? '$' : ''));
}

/** 最长匹配胜（Google 口径）；平手取 allow；整站无 Disallow ⇒ 允许。 */
function robotsAllows(pathname, rules) {
  let best = null;
  for (const r of rules) {
    if (!r.val) continue;                        // 空 Disallow＝全放，不参与匹配
    if (patternRe(r.val).test(pathname)) {
      if (!best || r.val.length > best.val.length) best = r;
    }
  }
  return !best || best.op === 'allow';
}

async function loadRobots(host, browser) {
  const archived = join(ROBOTS_ROOT, `${host}-${DAY}.txt`);
  if (OFFLINE) {
    if (!existsSync(archived)) {
      const prior = readdirSync(ROBOTS_ROOT).filter((f) => f.startsWith(`${host}-`)).sort();
      if (!prior.length) return { rules: null, path: null, status: 'not-archived' };
      return { rules: parseRobots(readFileSync(join(ROBOTS_ROOT, prior[prior.length - 1]), 'utf8')),
        path: relPosix(join('docs', 'collect', 'robots', prior[prior.length - 1])), status: 'archived' };
    }
    return { rules: parseRobots(readFileSync(archived, 'utf8')),
      path: relPosix(join('docs', 'collect', 'robots', `${host}-${DAY}.txt`)), status: 'archived' };
  }
  await throttle();
  let text = '';
  let status = 'ok';
  try {
    const res = await fetch(`https://${host}/robots.txt`, { headers: { 'user-agent': UA } });
    status = String(res.status);
    text = await res.text();
    if (!res.ok) text = '';                       // 404/403 的 HTML 残体不冒充 robots 正文
  } catch (e) {
    status = `error:${e.name}`;
    text = '';
  }
  // 先落盘再决定访问（D7.1）。取不到也要留下"取不到"这件事本身。
  writeFileSync(archived, text, 'utf8');
  return { rules: status === 'ok' ? parseRobots(text) : [], path: archived, status };
}

async function throttle() {
  if (OFFLINE) return;
  requests += 1;
  if (requests > MAX_REQUESTS) throw new Error(`request-budget-exhausted(${MAX_REQUESTS})`);
  const wait = lastAt + MIN_INTERVAL_MS - Date.now();
  if (wait > 0) await sleep(wait);
  lastAt = Date.now();
}

// ===== 渲染与快照 =====

/** UTF-8 字节闸内截断，且不切开代理对——截出来的必须仍是可解析文本。 */
function truncate(text) {
  const bytes = Buffer.from(text, 'utf8');
  if (bytes.length <= MAX_SNAPSHOT_BYTES) return { text, truncated: false };
  let end = MAX_SNAPSHOT_BYTES;
  while (end > 0 && (bytes[end] & 0xc0) === 0x80) end -= 1;
  return { text: bytes.subarray(0, end).toString('utf8'), truncated: true };
}

async function innerText(page, entry) {
  if (OFFLINE) {
    const html = readFileSync(resolve(ROOT, entry.fixture), 'utf8');
    await page.setContent(html, { waitUntil: 'domcontentloaded' });
  } else {
    await throttle();
    await page.goto(entry.url, { waitUntil: 'domcontentloaded', timeout: 30000 });
  }
  return page.evaluate(() => document.body.innerText);
}

const planLine = (o) => appendFileSync(MANIFEST, JSON.stringify(o) + '\n', 'utf8');

const browser = await chromium.launch();
const ctx = await browser.newContext({ userAgent: UA, javaScriptEnabled: true });
const page = await ctx.newPage();
const rows = [];
try {
  for (const entry of plan) {
    const host = new URL(entry.url).host;
    const base = { runId: RUN_ID, sourceKind: entry.sourceKind, sourceTitle: entry.sourceTitle ?? null,
      listDate: entry.listDate ?? null, attractionId: entry.attractionId ?? null,
      url: entry.url, host, slug: entry.slug, userAgentNote: UA, capturedAt: now.toISOString() };
    const robots = await loadRobots(host, browser);
    base.robotsPath = robots.path;
    base.robotsStatus = robots.status;
    if (robots.rules === null) {
      base.skipped = 'robots-not-archived';
      rows.push(base); planLine(base); continue;
    }
    if (!robotsAllows(new URL(entry.url).pathname, rulesFor(robots.rules, UA))) {
      base.skipped = 'robots-disallowed';
      rows.push(base); planLine(base); continue;
    }
    // 离线分支要有夹具才能渲染。缺夹具就明写原因，别让 readFileSync 的 ENOENT
    // 冒充成 render-error——账本上"没夹具"和"页面渲染失败"是两件不同的事。
    if (OFFLINE && !entry.fixture) {
      base.skipped = 'fixture-missing';
      rows.push(base); planLine(base); continue;
    }
    let text;
    try {
      text = await innerText(page, entry);
    } catch (e) {
      base.skipped = `render-error:${e.name}`;
      rows.push(base); planLine(base); continue;
    }
    base.innerTextCodePoints = Array.from(text).length;
    const markers = FIELD_MARKERS.filter((m) => text.includes(m));
    if (!markers.length && !TIME_RE.test(text)) {
      base.skipped = 'no-fields';                 // 0 产出：不写快照、不进候选，只留这条账
      rows.push(base); planLine(base); continue;
    }
    base.fieldMarkers = markers;
    const cut = truncate(text.endsWith('\n') ? text : text + '\n');
    const file = join(SNAP_ROOT, RUN_ID, `${host}__${entry.slug}.txt`);
    writeFileSync(file, cut.text, 'utf8');
    const raw = readFileSync(file);
    base.snapshotPath = join(RUN_ID, `${host}__${entry.slug}.txt`).replaceAll('\\', '/');
    base.snapshotRoot = 'docs/collect/snapshots';   // 候选里的 snapshotPath 就是相对这个根的路径
    base.snapshotSha = sha256(raw);               // ＝后端 SnapshotStore 对同一份文件算出的 sha
    base.htmlSha256 = OFFLINE ? sha256(Buffer.from(readFileSync(resolve(ROOT, entry.fixture), 'utf8'))) : null;
    base.truncated = cut.truncated;
    rows.push(base); planLine(base);
  }
} finally {
  await browser.close();
}

const produced = rows.filter((r) => r.snapshotSha).length;
console.log(JSON.stringify({
  runId: RUN_ID, offline: OFFLINE, sources: rows.length, produced, requests,
  skipped: rows.filter((r) => r.skipped).map((r) => `${r.host}:${r.skipped}`),
  manifest: relPosix(MANIFEST),
}, null, 2));
