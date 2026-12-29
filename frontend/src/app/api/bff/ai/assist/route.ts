// POST /api/bff/ai/assist → 发帖 AI 写作辅助（auth+write；1:1 登记零业务）。
// 只登记 POST：三种 kind 都走同一个请求体（`{kind,title,content}`），拆成三条路由等于
// 把后端的 kind 白名单在前端再抄一遍。GET/PUT/DELETE 不导出 ⇒ Next 直接 405，不触达上游。
// 建议不落库（specs/articles S9.7），所以本路由与普通 JSON 面同径：不 sse、不 tokenIssue。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

export function POST(req: Request) {
  return forward(req, { path: "/api/v1/ai/assist", auth: true, write: true });
}
