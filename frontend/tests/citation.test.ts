// 引用卡来源分派（qa S3.2/S3.3，expand-rag-knowledge-base 5.2）。
// 为什么把 KIND 查表从组件挪进 lib/chat.ts：来源值域由 2 扩到 4 时，漏一类的症状是
// 「卡片标签退化成裸 sourceType + 探测请求根本不发」——内联在 .tsx 里 vitest 看不见，
// 静默通过。查表在 lib 里，四类齐全才钉得住。
import { afterEach, describe, expect, it, vi } from "vitest";
import { citationKind } from "../src/lib/chat";
import { GET } from "../src/app/api/bff/probe/[...path]/route";

process.env.BACKEND_API_BASE = "http://backend.test";

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("citationKind（S3.2 四类来源齐全）", () => {
  it("guide / card 口径零位移（既有两类的探测面与 href 不许被新来源挤动）", () => {
    expect(citationKind("guide")).toMatchObject({ probe: "attractions", label: "ask.source.guide" });
    expect(citationKind("card")).toMatchObject({ probe: "scene-cards", label: "ask.source.card" });
    expect(citationKind("guide")?.href("west-lake")).toBe("/attractions/west-lake");
    expect(citationKind("card")?.href("pay-alipay")).toBe("/cards/pay-alipay");
  });

  it("attraction 复用景点探测面，href 用景点 slug", () => {
    const k = citationKind("attraction");
    expect(k).toMatchObject({ probe: "attractions", label: "ask.source.attraction" });
    expect(k?.href("gong-ye-museum")).toBe("/attractions/gong-ye-museum");
  });

  it("article 走 articles 探测面，href 的定位符就是 articles.id", () => {
    const k = citationKind("article");
    expect(k).toMatchObject({ probe: "articles", label: "ask.source.article" });
    // articles 无 slug 列（specs/articles §1），后端在 slug 位给的是 id ⇒ 拼进 /articles/{id}
    expect(k?.href("0198e1c0-0000-7000-8000-000000000001")).toBe(
      "/articles/0198e1c0-0000-7000-8000-000000000001",
    );
  });

  it("值域外来源返回 undefined：不发探测、不编 href（灰卡兜底由组件负责）", () => {
    expect(citationKind("post")).toBeUndefined();
    expect(citationKind("")).toBeUndefined();
  });
});

describe("GET /api/bff/probe/[...path]（S3.3 新来源探测面）", () => {
  function stubFetch(status: number) {
    const spy = vi.fn(async (_input: string | URL | Request) =>
      new Response(JSON.stringify({ code: "ARTICLE_NOT_FOUND" }), { status }),
    );
    vi.stubGlobal("fetch", spy);
    return spy;
  }

  function req(path: string[]): Request {
    return new Request("http://3002.test/api/bff/probe/" + path.join("/"));
  }

  const ctx = (path: string[]) => ({ params: Promise.resolve({ path }) });

  it("articles 已入白名单：两段式路径透传到 /api/v1/articles/{id}，404 原样回给前端", async () => {
    const spy = stubFetch(404);
    const res = await GET(req(["articles", "art-1"]), ctx(["articles", "art-1"]));
    expect(res.status).toBe(404);
    expect(spy).toHaveBeenCalledTimes(1);
    expect(String(spy.mock.calls[0][0])).toContain("/api/v1/articles/art-1");
  });

  it("白名单不收窄成任意透传口：值域外 kind 直接 404 且不打后端", async () => {
    const spy = stubFetch(200);
    const res = await GET(req(["users", "u1"]), ctx(["users", "u1"]));
    expect(res.status).toBe(404);
    expect(((await res.json()) as { code: string }).code).toBe("NOT_FOUND");
    expect(spy).not.toHaveBeenCalled();
  });
});
