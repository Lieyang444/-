// 社区 P1 占位层（community spec R1/R2）：/community 页唯一的写动作 = 留一个邮箱。
// 与 articles 同一封套族（{code,message,data}），拆解复用 posts.ts 的 parseResponse（收口一处，
// 页面/表单零散装 unwrap）；A1 纪律照旧：只认 code 与 data，永不解析 message。
import { apiFetch } from "./api";
import { parseResponse } from "./posts";
import type { CopyKey } from "./copy/en";

export interface WaitlistResult {
  alreadyOnList: boolean;
}

/** 路由契约唯一出口（BFF 登记与浏览器侧共用，防拼串漂移；posts.ts 同法）。 */
export const WAITLIST_PATH = "/community/waitlist";

/**
 * 去空白——**不转小写**：规范化（trim→lowercase→NFC）是后端 EmailNormalizer 的既有实现，
 * 前端复制一份只会造出"两边规则不同步"的第二事实源；这里只去掉用户手滑的空格。
 */
export function trimWaitlistEmail(raw: string): string {
  return raw.trim();
}

/**
 * 提交前的即时反馈，返回词典键（null=可提交）。只判形状：
 * 判据与后端同一条正则（缺 @ / 缺域名点 / 内含空格），长度与大小写一律留给后端，
 * 前端不复制长度上限——那是后端 `EmailNormalizer.isValid` 的职权。
 */
const EMAIL_SHAPE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function waitlistEmailError(raw: string): CopyKey | null {
  return EMAIL_SHAPE.test(trimWaitlistEmail(raw)) ? null : "community.err.email";
}

/**
 * 匿名提交（不依赖会话；apiFetch 按方法自动挂 `x-bff-client: 1`）。
 * 首次 201 / 重复 200 是同一形状，故这里不按状态码分支——幂等性由 data.alreadyOnList 表达。
 */
export async function joinWaitlist(email: string): Promise<WaitlistResult> {
  const body = JSON.stringify({ email: trimWaitlistEmail(email) });
  const json = await apiFetch<unknown>(WAITLIST_PATH, { method: "POST", body });
  return parseResponse<WaitlistResult>(json);
}
