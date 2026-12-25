// DELETE /api/bff/comments/[id] → 软删除评论（community spec R6；1:1 登记零业务）。
// 只有 DELETE：后端没给评论编辑面，BFF 就不凭空登记 PUT/PATCH。
// 谁是作者由后端裁决（非作者 403），前端那个删除按钮只是把 403 提前藏起来（design D9），
// 所以这里绝不复制一份"看 authorId 再决定转不转"的判断。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ id: string }> };

const upstream = async (ctx: Ctx) => `/api/v1/comments/${encodeURIComponent((await ctx.params).id)}`;

export async function DELETE(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}
