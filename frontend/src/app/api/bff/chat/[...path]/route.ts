// /api/bff/chat/** → 后端 /api/v1/chat/**（1:1 登记零业务；qa tasks 2.5 R8 历史/改名/反馈 + 2.3 图片上传）。
// images 上传为 multipart：forward 原样透传 content-type + body（apiFetch 对 FormData 不设 JSON 头）。
// 路径段逐段 encodeURIComponent（admin/[...path] 判例）：防 %2e%2e/查询符注入上游 URL。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ path: string[] }> };

async function upstreamPath(ctx: Ctx): Promise<string> {
  const { path } = await ctx.params;
  return "/api/v1/chat/" + (path ?? []).map(encodeURIComponent).join("/");
}

export async function GET(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstreamPath(ctx), auth: true });
}

export async function POST(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstreamPath(ctx), auth: true, write: true });
}

export async function PATCH(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstreamPath(ctx), auth: true, write: true });
}

// upgrade-ai-chat-window 3.3（qa S2.7）：删整条会话。与 PATCH 同权（登录 + 写门），
// 上游 204 无体 / 404 SESSION_NOT_FOUND 原样透传，BFF 零业务。
export async function DELETE(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstreamPath(ctx), auth: true, write: true });
}
