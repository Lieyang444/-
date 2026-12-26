// GET/PATCH/DELETE /api/bff/todos/[id] → 单查读面 + 更新/删除写面（add-todo-list tasks 4.2）。
// 1:1 登记零业务：所有权、乐观锁、软删与否全部由后端裁决（comments/[id] 同法——BFF 绝不
// 复制一份"先看一眼再转不转"的判断）。id 逐段 encodeURIComponent 后原样进上游路径。
// 写侧两面（PATCH/DELETE）挂 write:true；GET 不挂。DELETE 的 204 空体原样透传，不合成 body。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ id: string }> };

const upstream = async (ctx: Ctx) => `/api/v1/todos/${encodeURIComponent((await ctx.params).id)}`;

export async function GET(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true });
}

export async function PATCH(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}

export async function DELETE(req: Request, ctx: Ctx) {
  return forward(req, { path: await upstream(ctx), auth: true, write: true });
}
