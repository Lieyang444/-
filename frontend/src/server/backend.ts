// 服务端（RSC/ISR/BFF）→ 后端的唯一地址出口。
// 铁律（architecture §2）：地址只存在于 server runtime，禁止任何 NEXT_PUBLIC_* 注入。

export function backendUrl(path: string): string {
  const base = (process.env.BACKEND_API_BASE ?? "http://localhost:8090").replace(/\/+$/, "");
  return base + path;
}

export const IS_PROD = () => process.env.NODE_ENV === "production";

/** RSC/ISR 取数（公开 permitAll 端点；需登录数据一律走 BFF，不走这里）。 */
export async function serverFetch<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await fetch(backendUrl(path), { cache: "no-store", ...init });
  if (!res.ok) {
    throw new Error(`backend ${res.status} on ${path}`);
  }
  return (await res.json()) as T;
}
