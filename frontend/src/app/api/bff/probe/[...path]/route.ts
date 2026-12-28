// /api/bff/probe/** → 公开读探测面（qa spec S3.3 裁决登记，tasks 3.2）：
// 引用卡渲染时前端只能打同源 BFF（零 CORS 拓扑 §4.1），以此判定来源是否已下线（404→灰卡）。
// 白名单收窄到三条公开详情端点的两段式路径（/api/v1/attractions/{slug}、/api/v1/scene-cards/{slug}、
// /api/v1/articles/{id}），不做 guides 全域通配——探测面不得成为后端公开 API 的任意透传口。
// articles 是 expand-rag-knowledge-base S3.3 补的第三类：引用面新增来源时探测面必须同步，
// 否则文章下架时前端拿 200 之外的错误码，灰卡永不出现。
import { forward } from "../../../../../server/bff";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ path: string[] }> };

const PUBLIC_KINDS = new Set(["attractions", "scene-cards", "articles"]);

export async function GET(req: Request, ctx: Ctx) {
  const { path } = await ctx.params;
  const seg = path ?? [];
  if (seg.length !== 2 || !PUBLIC_KINDS.has(seg[0])) {
    return new Response(
      JSON.stringify({ code: "NOT_FOUND", message: "That item no longer exists." }),
      { status: 404, headers: { "content-type": "application/json; charset=utf-8" } },
    );
  }
  return forward(req, {
    path: "/api/v1/" + seg.map(encodeURIComponent).join("/"),
  });
}
