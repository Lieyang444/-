#!/usr/bin/env node
/**
 * 导入轨（add-attraction-fact-collection tasks 3.4 / design D1·D10）。
 *
 * 把 docs/collect/out/<runId>/candidates.json 交给 **admin 端点**，不碰数据库。
 * 这不是"图方便"：R13 的证据子串门、整批零写入、幂等（重复 snapshotSha → 200 inserted:0）
 * 全在端点里。脚本直连库＝把这三道门拆掉，所以本文件里不得出现任何数据库驱动名、
 * 连接串或写库语句的字面量（tasks 3.4 的 grep 断言就是查这三个词，注释里也不能留）。
 *
 * 会话从哪来：operator 身份＝`app.admin.user-ids`（ADMIN_USER_IDS）白名单里的账号。
 * 三种给法，优先级从高到低：ADMIN_TOKEN（已有会话）> ADMIN_EMAIL+ADMIN_PASSWORD（现登录）。
 * 端点返回体**原样打印**——runs/<runId>.md 要贴的就是这个，不转述、不改写。
 *
 * 用法：
 *   ADMIN_TOKEN=... node docs/collect/import.mjs --run-id <runId>
 *   ADMIN_BASE=http://localhost:8080 ADMIN_EMAIL=op@x.com ADMIN_PASSWORD=... \
 *     node docs/collect/import.mjs --run-id <runId> --dry-run
 */
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = resolve(HERE, '..', '..');
const MAX_BATCH = 50;          // R13 S13.1
const MAX_BODY_BYTES = 65536;  // R6 admin body 闸同口径（超即 413，别怪服务端）

const args = process.argv.slice(2);
const opt = (n, d) => { const i = args.indexOf(n); return i < 0 ? d : args[i + 1]; };
const RUN_ID = opt('--run-id', null);
const BASE = (opt('--base', process.env.ADMIN_BASE || 'http://localhost:8080')).replace(/\/+$/, '');
const DRY = args.includes('--dry-run');
if (!RUN_ID) { console.error('缺 --run-id'); process.exit(2); }

const FILE = join(ROOT, 'docs', 'collect', 'out', RUN_ID, 'candidates.json');
if (!existsSync(FILE)) {
  console.error(`候选不存在：${FILE}（先跑 run.mjs 与 extract.mjs；缺凭据时它就是空的）`);
  process.exit(2);
}
const facts = JSON.parse(readFileSync(FILE, 'utf8')).facts ?? [];
if (!facts.length) {
  console.log(JSON.stringify({ runId: RUN_ID, posted: 0, note: 'candidates.json 为空 ⇒ 无可导入（待执行状态如实保留）' }, null, 2));
  process.exit(0);
}

/** ≤50 条/批；单批还须整批 ≤64KB，否则按条切，宁可多跑几批也不撞 413。 */
function batchify(list) {
  const out = [];
  let cur = [];
  for (const f of list) {
    const next = [...cur, f];
    const tooBig = Buffer.byteLength(JSON.stringify({ facts: next })) > MAX_BODY_BYTES;
    if (cur.length && (cur.length >= MAX_BATCH || tooBig)) { out.push(cur); cur = [f]; }
    else cur = next;
  }
  if (cur.length) out.push(cur);
  return out;
}

async function token() {
  if (process.env.ADMIN_TOKEN) return process.env.ADMIN_TOKEN;
  const email = process.env.ADMIN_EMAIL, password = process.env.ADMIN_PASSWORD;
  if (!email || !password) throw new Error('需要 ADMIN_TOKEN，或 ADMIN_EMAIL + ADMIN_PASSWORD');
  const res = await fetch(`${BASE}/api/v1/auth/login`, {
    method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ email, password }),
  });
  if (!res.ok) throw new Error(`login-http-${res.status}`);
  const t = (await res.json()).accessToken;
  if (!t) throw new Error('login 未返回 accessToken');
  return t;
}

const batches = batchify(facts);
if (DRY) {
  console.log(JSON.stringify({
    runId: RUN_ID, dryRun: true, batches: batches.length,
    perBatch: batches.map((b) => ({ facts: b.length, bytes: Buffer.byteLength(JSON.stringify({ facts: b })) })),
  }, null, 2));
  process.exit(0);
}

const bearer = await token();
const results = [];
for (const [i, b] of batches.entries()) {
  const body = JSON.stringify({ facts: b });
  const res = await fetch(`${BASE}/api/v1/admin/attractions/facts/import`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', authorization: `Bearer ${bearer}` },
    body,
  });
  results.push({ batch: i + 1, facts: b.length, status: res.status, response: await res.text() });
}
console.log(JSON.stringify({ runId: RUN_ID, base: BASE, batches: results }, null, 2));
