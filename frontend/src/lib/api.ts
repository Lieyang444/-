// 浏览器侧唯一 fetch 封装：只打同源 `/api/bff/*`（architecture §4.1 零 CORS 拓扑）。
// 写请求自动带 `x-bff-client: 1`（BFF 写门，§4.2 CSRF 双保险）；token 永不进浏览器。
// 上层只依赖 status 与 code，永不解析 message 文本（A1）。

/** 后端封套 §3.3：fieldErrors 为数组形 [{field,message,code?}]（code 如 CITY_UNKNOWN）。 */
export interface FieldError {
  field: string;
  message: string;
  code?: string;
}

export interface ApiErrorBody {
  code: string;
  message: string;
  fieldErrors?: FieldError[];
  traceId?: string;
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly fieldErrors?: FieldError[];
  readonly traceId?: string;

  constructor(status: number, body: ApiErrorBody) {
    super(body.message);
    this.name = "ApiError";
    this.status = status;
    this.code = body.code;
    this.fieldErrors = body.fieldErrors;
    this.traceId = body.traceId;
  }
}

export async function apiFetch<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.body != null) {
    // FormData 必须让 fetch 自设 multipart boundary（手设 JSON content-type 会毁掉上传体）
    if (!(init.body instanceof FormData) && !headers.has("Content-Type")) {
      headers.set("Content-Type", "application/json");
    }
  }
  // 写门按**方法**判定，不按有没有 body：logout 是无 body 的 POST，按 body 挂头会漏 →
  // BFF 直接 403 BFF_CLIENT_REQUIRED、不调后端、不清 Cookie（WT-AUTH-08 活体实测：
  // 点"退出登录"后 /auth/me 仍 200，凭据与后端会话都活着，UI 却已显示未登录）。
  const method = (init.method ?? "GET").toUpperCase();
  if (method !== "GET" && method !== "HEAD" && method !== "OPTIONS") {
    headers.set("x-bff-client", "1");
  }
  const res = await fetch(`/api/bff${path}`, { ...init, headers });
  const text = await res.text();
  const data: unknown = text ? JSON.parse(text) : null;
  if (!res.ok) {
    const body = (data ?? {}) as Partial<ApiErrorBody>;
    throw new ApiError(res.status, {
      code: body.code ?? "INTERNAL",
      message: body.message ?? "Something went wrong on our side. Please try again later.",
      fieldErrors: body.fieldErrors,
      traceId: body.traceId,
    });
  }
  return data as T;
}
