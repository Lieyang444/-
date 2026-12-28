#!/usr/bin/env node
/**
 * 提取轨（add-attraction-fact-collection tasks 3.4 / design D2·D10）。
 *
 * 输入：docs/collect/runs/<runId>/manifest.jsonl + docs/collect/snapshots/**（run.mjs 的产出）
 * 输出：docs/collect/out/<runId>/candidates.json —— **只给 admin 端点消费**（见 import.mjs）。
 *
 * 两条硬边界（不是风格）：
 *   1. 本文件 SHALL NOT 出现任何数据库客户端或写库语句。候选唯一的上库路径是
 *      `POST /api/v1/admin/attractions/facts/import`；直连库等于绕过 R13 的证据门。
 *   2. LLM 只允许"从已落盘的证据里选"，不允许"回忆"。所以下面把模型给的每条 evidence
 *      先在本地按码点做一次快照子串核验，核验不过的字段**直接丢掉并记账**——
 *      不指望服务端替我们兜住幻觉，也不让一条脏字段拖垮整批 400。
 *
 * 缺凭据 ⇒ 如实登记待执行，不造数（D10）：没有 AI_CHAT_* 就什么都不编，
 * 只留一个空产出目录 + 一条明确的 awaiting-credentials 结论。
 *
 * 用法：node docs/collect/extract.mjs --run-id <runId> [--max-facts 20]
 */
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = resolve(HERE, '..', '..');
const RUNS = join(ROOT, 'docs', 'collect', 'runs');
const SNAP = join(ROOT, 'docs', 'collect', 'snapshots');
const OUT = join(ROOT, 'docs', 'collect', 'out');

const MAX_EVIDENCE_CODEPOINTS = 200;              // R13 S13.2
const MAX_FACTS = 50;                             // R13 S13.1 批量上限
/** 与后端 ImportValidator.FIELD_WHITELIST 同口径（rating 只到候选为止，S14.8 未准用）。 */
const FIELD_KEYS = ['nameEn', 'nameZh', 'description', 'ticketPriceNote', 'addressEn',
  'openHours', 'sourceLinks', 'rating'];
/** apply 白名单：candidates.json 里顺手带上"建议采纳哪些"，人工在 accept 时仍可减。 */
const APPLY_KEYS = ['nameEn', 'nameZh', 'description', 'ticketPriceNote', 'addressEn',
  'openHours', 'sourceLinks'];

const args = process.argv.slice(2);
const opt = (n, d) => { const i = args.indexOf(n); return i < 0 ? d : args[i + 1]; };
const RUN_ID = opt('--run-id', null);
if (!RUN_ID) { console.error('缺 --run-id（run.mjs 的产出目录名）'); process.exit(2); }

const MANIFEST = join(RUNS, RUN_ID, 'manifest.jsonl');
if (!existsSync(MANIFEST)) { console.error(`manifest 不存在：${MANIFEST}`); process.exit(2); }
const OUT_DIR = join(OUT, RUN_ID);
mkdirSync(OUT_DIR, { recursive: true });
const OUT_FILE = join(OUT_DIR, 'candidates.json');

const lines = readFileSync(MANIFEST, 'utf8').split(/\r?\n/).filter(Boolean).map((l) => JSON.parse(l));
const produced = lines.filter((r) => r.snapshotSha);
const cp = (s) => Array.from(s).length;

// ===== 凭据门（D10：缺就如实说缺）=====
const BASE = (process.env.AI_CHAT_BASE_URL || '').replace(/\/+$/, '');
const MODEL = process.env.AI_CHAT_MODEL || '';
const KEY = process.env.AI_CHAT_API_KEY || '';
if (!BASE || !MODEL || !KEY) {
  const note = {
    runId: RUN_ID,
    status: 'awaiting-credentials',
    reason: 'AI_CHAT_MODEL / AI_CHAT_BASE_URL / AI_CHAT_API_KEY 任一未配置 ⇒ 提取轨待执行（design D10：不造数）',
    snapshotSources: produced.length,
    zeroOutputSources: lines.filter((r) => r.skipped).map((r) => `${r.host}:${r.skipped}`),
    candidates: 0,
  };
  writeFileSync(OUT_FILE, JSON.stringify({ facts: [] }, null, 2) + '\n', 'utf8');
  console.log(JSON.stringify(note, null, 2));
  process.exit(0);
}

/** 只要 JSON，别的都不要：模型爱加解释文字，取第一个 { ... } 平衡体。 */
function firstJson(text) {
  const start = text.indexOf('{');
  if (start < 0) throw new Error('no-json');
  let depth = 0, inStr = false, esc = false;
  for (let i = start; i < text.length; i += 1) {
    const ch = text[i];
    if (inStr) {
      if (esc) esc = false;
      else if (ch === '\\') esc = true;
      else if (ch === '"') inStr = false;
      continue;
    }
    if (ch === '"') inStr = true;
    else if (ch === '{') depth += 1;
    else if (ch === '}') { depth -= 1; if (depth === 0) return JSON.parse(text.slice(start, i + 1)); }
  }
  throw new Error('unbalanced-json');
}

async function extractOne(snapText, row) {
  const sys = '你是字段抽取器，不是作者。只能引用我给你的【快照正文】里逐字出现的片段作为 evidence'
    + `（每条 ≤${MAX_EVIDENCE_CODEPOINTS} 个码点），快照里找不到就省略该字段。`
    + '禁止翻译、禁止推算、禁止用常识补全（尤其禁止给英文名译文、禁止给评分）。'
    + `字段键只能是：${FIELD_KEYS.join(', ')}。`
    + 'openHours 的形状是 [{"day":"Mon","open":"08:30","close":"17:00"}] 且 ≤7 项；'
    + '淡旺季差异不要塞进 openHours（形状不支持），省略即可。'
    + 'sourceLinks 形状是 [{"title":"≤80字","url":"https://..."}] 且 ≤5 条。'
    + '只输出一个 JSON 对象：{"fields":{"<键>":{"value":...,"evidence":"..."}}}。';
  const res = await fetch(`${BASE}/chat/completions`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', authorization: `Bearer ${KEY}` },
    body: JSON.stringify({
      model: MODEL,
      temperature: 0,
      messages: [
        { role: 'system', content: sys },
        { role: 'user', content: `【来源】${row.url}\n【快照正文】\n${snapText}` },
      ],
    }),
  });
  if (!res.ok) throw new Error(`chat-http-${res.status}`);
  const body = await res.json();
  const text = body?.choices?.[0]?.message?.content ?? '';
  return firstJson(typeof text === 'string' ? text : JSON.stringify(text));
}

const facts = [];
const dropped = [];
for (const row of produced.slice(0, Number(opt('--max-facts', 20)))) {
  const snapText = readFileSync(join(SNAP, row.snapshotPath), 'utf8');
  let parsed;
  try {
    parsed = await extractOne(snapText, row);
  } catch (e) {
    dropped.push({ url: row.url, dropped: '*', reason: `extract-error:${e.message}` });
    continue;
  }
  const fields = {};
  for (const [k, v] of Object.entries(parsed?.fields ?? {})) {
    if (!FIELD_KEYS.includes(k)) { dropped.push({ url: row.url, dropped: k, reason: 'key-out-of-whitelist' }); continue; }
    const ev = typeof v?.evidence === 'string' ? v.evidence : '';
    if (!ev) { dropped.push({ url: row.url, dropped: k, reason: 'evidence-missing' }); continue; }
    if (cp(ev) > MAX_EVIDENCE_CODEPOINTS) { dropped.push({ url: row.url, dropped: k, reason: 'evidence-over-200' }); continue; }
    if (!snapText.includes(ev)) { dropped.push({ url: row.url, dropped: k, reason: 'evidence-not-substring' }); continue; }
    if (v?.value === undefined || v?.value === null) { dropped.push({ url: row.url, dropped: k, reason: 'value-missing' }); continue; }
    fields[k] = { value: v.value, evidence: ev };
  }
  if (!Object.keys(fields).length) { dropped.push({ url: row.url, dropped: 'all', reason: 'no-verified-field' }); continue; }
  facts.push({
    attractionId: row.attractionId ?? null,        // 实体对齐由人工在 accept 时给（D8）
    sourceKind: row.sourceKind,
    sourceUrl: row.url,
    sourceTitle: row.sourceTitle ?? null,
    capturedAt: row.capturedAt,
    snapshotPath: row.snapshotPath,
    snapshotSha: row.snapshotSha,
    extractor: `extract.mjs@${MODEL}`,
    fields,
  });
}

writeFileSync(OUT_FILE, JSON.stringify({ facts }, null, 2) + '\n', 'utf8');
const bytes = Buffer.byteLength(readFileSync(OUT_FILE));
console.log(JSON.stringify({
  runId: RUN_ID, model: MODEL, candidates: facts.length,
  suggestedApply: facts.map((f) => Object.keys(f.fields).filter((k) => APPLY_KEYS.includes(k))),
  dropped, bytes,
  note: bytes > 65536 ? '整批 >64KB：admin body 闸会 413，按来源分批导入' : 'ok',
  out: 'docs/collect/out/' + RUN_ID + '/candidates.json',
}, null, 2));
