// BFF 核心（architecture §4.2 全量落地；route 文件只做 1:1 路径登记，零业务逻辑）：
//  1) 写门：写请求必须带 `x-bff-client: 1`（跨站简单请求无法携带自定义头 → CSRF 双保险）。
//  2) 凭据：读 `at`/`rt` HttpOnly Cookie → `Authorization: Bearer` 转发；浏览器 JS 全程无 token。
//  3) 单飞刷新：`at` 失效（或仅存 `rt`）→ 用 `rt` 调 refresh（同 rt 并发恰一次）→ 轮换双 Cookie → 重放。
//  4) token 剥离：register/login/refresh 上游 JSON 中的 accessToken/refreshToken 一律不出 BFF。
//  5) SSE 透传：不缓冲、no-transform、X-Accel-Buffering: no、断链信号传播 + 总时长预算。
import { parseCookieHeader, serializeCookie } from "../lib/cookies";
import { backendUrl, IS_PROD } from "./backend";

export interface ForwardOpts {
  /** 后端路径，如 "/api/v1/auth/login"（与 BFF 路径 1:1，无业务逻辑） */
  path: string;
  /** 需登录：at/rt 皆缺 → 401 AUTH_REQUIRED（不打后端） */
  auth?: boolean;
  /** 写操作：强制 x-bff-client: 1 */
  write?: boolean;
  /** 上游为 SSE：流式透传 */
  sse?: boolean;
  /** 上游 JSON 含 accessToken/refreshToken：写 Cookie 并从响应体剥离 */
  tokenIssue?: boolean;
  /** 客户端显式 refresh：rt Cookie 换发双 Cookie，成功 204 */
  refreshRotate?: boolean;
  /** logout 特例：无论上游结果，清双 Cookie 返回 204 */
  logout?: boolean;
  /**
   * 会话在成功那一刻终结（R11 改密：后端 204 时已吊销全部 refresh 族）：
   * 2xx → 清双 Cookie 并原样返回状态；401 则视为业务性拒绝（旧密码不符 = INVALID_CREDENTIALS），
   * SHALL NOT 触发静默刷新重放——否则"打错一次旧密码"会白烧一次 rt 轮换、还让失败响应挂着新 Cookie。
   */
  sessionEndOnSuccess?: boolean;
}

const AT_MAX_AGE = 900; // 15min
const RT_MAX_AGE = 2592000; // 30d
const SSE_TOTAL_BUDGET_MS = 300_000; // BFF 侧流总预算（后端自身有 15s 冲刷口径）

const atCookie = (v: string, maxAge = AT_MAX_AGE) =>
  serializeCookie("at", v, { maxAge, path: "/api/bff", httpOnly: true, sameSite: "Lax", secure: IS_PROD() });
const rtCookie = (v: string, maxAge = RT_MAX_AGE) =>
  serializeCookie("rt", v, { maxAge, path: "/api/bff/auth", httpOnly: true, sameSite: "Lax", secure: IS_PROD() });
const CLEAR_COOKIES = [atCookie("", 0), rtCookie("", 0)];

function envelope(status: number, code: string, message: string): Response {
  const h = new Headers({ "content-type": "application/json; charset=utf-8" });
  // 401 一律附带清 Cookie（rt 已被后端判死时不让浏览器继续带尸体）；其余状态不清。
  if (status === 401) for (const c of CLEAR_COOKIES) h.append("set-cookie", c);
  return new Response(JSON.stringify({ code, message }), { status, headers: h });
}

type RefreshResult =
  | { ok: true; at: string; rt: string }
  | { ok: false; status: number; code: string; message?: string };

/** 401 沿用既有统一文案；423/403 等状态闸门拒绝原样透传后端消息（不触发静默刷新循环）。 */
const refreshDenied = (r: { status: number; code: string; message?: string }) =>
  envelope(
    r.status,
    r.code,
    r.status === 401 ? "Session expired. Please sign in again." : (r.message ?? "Session expired. Please sign in again."),
  );

// 单飞锁：同一 rt 并发刷新恰一成功（另一路直接拿同一结果或被后端判重放）。
const flights = new Map<string, Promise<RefreshResult>>();
function refreshOnce(rt: string): Promise<RefreshResult> {
  let f = flights.get(rt);
  if (!f) {
    f = (async (): Promise<RefreshResult> => {
      const res = await fetch(backendUrl("/api/v1/auth/refresh"), {
        method: "POST",
        headers: { authorization: `Bearer ${rt}` },
        cache: "no-store",
      });
      if (!res.ok) {
        const body = (await res.json().catch(() => ({}))) as { code?: string; message?: string };
        return { ok: false, status: res.status, code: body.code ?? "TOKEN_INVALID", message: body.message };
      }
      const body = (await res.json()) as { accessToken?: string; refreshToken?: string };
      if (!body.accessToken || !body.refreshToken) return { ok: false, status: 401, code: "TOKEN_INVALID" };
      return { ok: true, at: body.accessToken, rt: body.refreshToken };
    })().finally(() => flights.delete(rt));
    flights.set(rt, f);
  }
  return f;
}

function relayHeaders(upstream: Response): Headers {
  const h = new Headers();
  const ct = upstream.headers.get("content-type");
  if (ct) h.set("content-type", ct);
  const trace = upstream.headers.get("x-trace-id");
  if (trace) h.set("x-trace-id", trace);
  const retry = upstream.headers.get("retry-after"); // 429 语义必须穿透 BFF（tasks 3.3）
  if (retry) h.set("retry-after", retry);
  return h;
}

export async function forward(req: Request, opts: ForwardOpts): Promise<Response> {
  // —— 写门 ——
  if (opts.write && req.headers.get("x-bff-client") !== "1") {
    return new Response(
      JSON.stringify({ code: "BFF_CLIENT_REQUIRED", message: "This request needs the app client header." }),
      { status: 403, headers: { "content-type": "application/json; charset=utf-8" } },
    );
  }

  const cookies = parseCookieHeader(req.headers.get("cookie"));
  let at = cookies.at ?? null;
  let rt = cookies.rt ?? null;
  const rotated: string[] = [];

  // —— 客户端显式 refresh（/api/bff/auth/refresh）——
  if (opts.refreshRotate) {
    if (!rt) return envelope(401, "AUTH_REQUIRED", "Authentication is required.");
    const r = await refreshOnce(rt);
    if (!r.ok) return refreshDenied(r);
    const h = new Headers();
    h.append("set-cookie", atCookie(r.at));
    h.append("set-cookie", rtCookie(r.rt));
    return new Response(null, { status: 204, headers: h });
  }

  // —— 需登录且缺 at：有 rt 先静默刷新（非 auth 路由不预转，防公开请求空转 refresh）——
  if (opts.auth && !at && rt) {
    const r = await refreshOnce(rt);
    if (!r.ok) return refreshDenied(r);
    at = r.at;
    rt = r.rt;
    rotated.push(atCookie(r.at), rtCookie(r.rt));
  }
  if (opts.auth && !at) return envelope(401, "AUTH_REQUIRED", "Authentication is required.");

  // —— 转发 ——
  const url = new URL(req.url);
  const method = req.method;
  const bodyBuf = method === "GET" || method === "HEAD" ? undefined : await req.arrayBuffer();
  // 断链清理：客户端断开（req.signal abort）传播到上游；SSE 另加总时长预算。
  const clientSignal: AbortSignal | undefined = req.signal;
  const signal = opts.sse
    ? AbortSignal.any(
        [clientSignal, AbortSignal.timeout(SSE_TOTAL_BUDGET_MS)].filter(
          (s): s is AbortSignal => Boolean(s),
        ),
      )
    : clientSignal;

  const call = (bearer: string | null) => {
    const headers = new Headers();
    // BFF→后端身份戳（tasks 3.6 配套）：后端 require-bff-client 开关开启时凭此放行写请求；
    // 注意这是 BFF 自己打的，不是转发浏览器头（浏览器的同名头只用于 BFF 侧写门）。
    headers.set("x-bff-client", "1");
    // 16C 登记：后端 register 按 IP 限流，须透传真实客户端 IP（前端反代层设置 XFF 时原样转发）。
    // Next 的 Request 不暴露 socket peer；无代理层时后端只见 BFF 主机地址（灰带：外网部署须配前置 nginx X-Forwarded-For）。
    const xff = req.headers.get("x-forwarded-for");
    if (xff) headers.set("x-forwarded-for", xff);
    const ct = req.headers.get("content-type");
    if (ct) headers.set("content-type", ct);
    if (bearer) headers.set("authorization", `Bearer ${bearer}`);
    return fetch(backendUrl(opts.path) + url.search, {
      method,
      headers,
      body: bodyBuf && bodyBuf.byteLength > 0 ? bodyBuf : undefined,
      cache: "no-store",
      redirect: "manual",
      signal,
    });
  };

  let upstream: Response;
  try {
    upstream = await call(at);
  } catch {
    return new Response(
      JSON.stringify({ code: "UPSTREAM_UNREACHABLE", message: "Backend is not reachable right now." }),
      { status: 502, headers: { "content-type": "application/json; charset=utf-8" } },
    );
  }

  // —— at 被上游拒（过期/吊销）——
  if (upstream.status === 401 && rt && !opts.sessionEndOnSuccess) {
    if (opts.logout) {
      // logout 的 at 已死而 rt 存活：换 Bearer 重试（后端 S4.1 接受任一有效凭据）
      upstream = await call(rt);
    } else {
      const r = await refreshOnce(rt);
      if (!r.ok) return refreshDenied(r);
      rt = r.rt;
      rotated.length = 0;
      rotated.push(atCookie(r.at), rtCookie(r.rt));
      upstream = await call(r.at);
    }
  }

  // —— logout：无论结果，清双 Cookie，204 ——
  if (opts.logout) {
    await upstream.body?.cancel().catch(() => {});
    const h = new Headers();
    h.append("set-cookie", CLEAR_COOKIES[0]);
    h.append("set-cookie", CLEAR_COOKIES[1]);
    return new Response(null, { status: 204, headers: h });
  }

  // —— 会话在成功即终结（R11 改密）：后端已吊销全族，浏览器侧 Cookie 不留尸体；状态原样回（204）——
  if (opts.sessionEndOnSuccess && upstream.status >= 200 && upstream.status < 300) {
    await upstream.body?.cancel().catch(() => {});
    const h = new Headers();
    h.append("set-cookie", CLEAR_COOKIES[0]);
    h.append("set-cookie", CLEAR_COOKIES[1]);
    return new Response(null, { status: upstream.status, headers: h });
  }

  // —— SSE 透传（不聚合、不缓存）——
  if (opts.sse) {
    const h = relayHeaders(upstream);
    h.set("cache-control", "no-cache, no-transform");
    h.set("x-accel-buffering", "no");
    if (!h.get("content-type")) h.set("content-type", "text/event-stream; charset=utf-8");
    for (const c of rotated) h.append("set-cookie", c);
    return new Response(upstream.body, { status: upstream.status, headers: h });
  }

  // —— 常规 JSON：透传状态与封套；tokenIssue 剥离双 token 并写 Cookie ——
  const buf = await upstream.arrayBuffer();
  const h = relayHeaders(upstream);
  for (const c of rotated) h.append("set-cookie", c);
  // 死 at 无 rt 兜底：401 relay 时主动清 at（登录类除外，防误杀已有会话）
  if (upstream.status === 401 && !rt && !opts.tokenIssue) h.append("set-cookie", atCookie("", 0));
  if (opts.tokenIssue && buf.byteLength > 0) {
    const json = JSON.parse(new TextDecoder().decode(buf)) as Record<string, unknown>;
    const atToken = json.accessToken;
    const rtToken = json.refreshToken;
    if (typeof atToken === "string" && typeof rtToken === "string") {
      h.append("set-cookie", atCookie(atToken));
      h.append("set-cookie", rtCookie(rtToken));
    }
    delete json.accessToken;
    delete json.refreshToken;
    return new Response(JSON.stringify(json), { status: upstream.status, headers: h });
  }
  return new Response(buf.byteLength > 0 ? buf : null, { status: upstream.status, headers: h });
}
