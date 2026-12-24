// 统一 fetch 封装 + 结构化错误（architecture.md §3.3/§3.4 骨架）。
// 上层只依赖 status 与 code，永不解析 message 文本（A1）。

export interface ApiErrorBody {
  code: string;
  message: string;
  fieldErrors?: Record<string, string>;
  traceId?: string;
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly fieldErrors?: Record<string, string>;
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

const API_BASE: string = import.meta.env.VITE_API_BASE ?? "/api/v1";

export async function apiFetch<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.body != null && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  // accessToken（仅存内存）的 Authorization 注入点：由后续 auth change 在此补充
  const res = await fetch(`${API_BASE}${path}`, { ...init, headers });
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
