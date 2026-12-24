// 浏览器侧会话只读视图（3.2）：token 永不进浏览器（HttpOnly Cookie 归 BFF），
// 401→refresh→重放与单飞锁全部在 server/bff.ts（refreshOnce），客户端零 refresh 调用。
import { apiFetch, ApiError } from "./api";
import type { CopyKey } from "./copy/en";
import { en } from "./copy/en";

export interface Me {
  id: string;
  email: string;
  createdAt: string;
}

/** 401 全家（AUTH_REQUIRED/TOKEN_INVALID/REFRESH_REUSED）→ null 匿名语义；其余错误上抛。 */
export async function fetchMe(): Promise<Me | null> {
  try {
    return await apiFetch<Me>("/auth/me");
  } catch (e) {
    if (e instanceof ApiError && e.status === 401) return null;
    throw e;
  }
}

/** A1：错误 code → copy key（auth.err.<code>）；未登记 code 回落 generic，永不解析 message。 */
export function errCopyKey(code: string): CopyKey {
  const key = `auth.err.${code}`;
  return key in en ? (key as CopyKey) : "auth.err.generic";
}
