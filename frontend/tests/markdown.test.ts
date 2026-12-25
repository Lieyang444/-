import { describe, expect, it } from "vitest";
import { applyTool, mdToHtml } from "../src/lib/markdown";

describe("mdToHtml (tasks 3.1 渲染子集 + 转义红线)", () => {
  it("renders the guide subset", () => {
    const md = [
      "# Getting in",
      "",
      "Take **Line 2** to *Temple Station*. Use `TicketApp` to pay.",
      "",
      "- Bring your passport",
      "- Buy tickets [online](https://tickets.test)",
      "",
      "```",
      "queue < 10min on weekdays",
      "```",
    ].join("\n");
    expect(mdToHtml(md)).toMatchInlineSnapshot(
      `"<h1>Getting in</h1><p>Take <strong>Line 2</strong> to <em>Temple Station</em>. Use <code>TicketApp</code> to pay.</p><ul><li>Bring your passport</li><li>Buy tickets <a href="https://tickets.test" rel="noopener noreferrer" target="_blank">online</a></li></ul><pre><code>queue &lt; 10min on weekdays</code></pre>"`,
    );
  });

  it("escapes raw HTML (no live script tags)", () => {
    const html = mdToHtml('<script>alert("xss")</script> hello');
    expect(html).not.toContain("<script");
    expect(html).toContain("&lt;script&gt;");
  });

  it("rejects non-https link targets", () => {
    const html = mdToHtml("[x](javascript:alert(1)) [y](http://insecure.test)");
    expect(html).not.toContain("href");
    expect(html).toContain("x");
  });

  it("keeps attribute context closed inside hrefs", () => {
    const html = mdToHtml('[x](https://a.test/"onmouseover="alert(1))');
    expect(html).not.toContain('"onmouseover="'); // 引号以实体形态留在属性值内
    expect(html).toContain("&quot;onmouseover=&quot;");
  });

  it("escapes code spans and fence bodies", () => {
    expect(mdToHtml("`<b>`")).toBe("<p><code>&lt;b&gt;</code></p>");
    expect(mdToHtml("```\n<b>\n```")).toBe("<pre><code>&lt;b&gt;</code></pre>");
  });

  it("blank input yields empty html", () => {
    expect(mdToHtml("")).toBe("");
    expect(mdToHtml("  \n\n ")).toBe("");
  });

  it("closes an unterminated fence as code", () => {
    expect(mdToHtml("```\n<b>")).toBe("<pre><code>&lt;b&gt;</code></pre>");
  });
});

// 编辑器工具栏的选区变换纯函数（组件层只留 textarea 接线，语义全在这里钉）。
describe("applyTool（工具栏选区变换，输出 mdToHtml 可渲染的渲染子集语法）", () => {
  it("bold 包裹选区并保持选区覆盖正文", () => {
    expect(applyTool("hello world", 0, 5, "bold")).toEqual({ text: "**hello** world", start: 2, end: 7 });
  });

  it("空选区落位标记之间（italic/code 同形状）", () => {
    expect(applyTool("", 0, 0, "bold")).toEqual({ text: "****", start: 2, end: 2 });
    expect(applyTool("ab", 1, 1, "italic")).toEqual({ text: "a**b", start: 2, end: 2 });
    expect(applyTool("", 0, 0, "code")).toEqual({ text: "``", start: 1, end: 1 });
  });

  it("link：选区成锚文本，光标落在 url 内", () => {
    expect(applyTool("docs", 0, 4, "link")).toEqual({ text: "[docs](https://)", start: 15, end: 15 });
  });

  it("heading 在锚点行加前缀，光标随位移；已有 # 前缀则摘除（toggle）", () => {
    expect(applyTool("title", 3, 3, "heading")).toEqual({ text: "# title", start: 5, end: 5 });
    expect(applyTool("# title", 3, 3, "heading")).toEqual({ text: "title", start: 1, end: 1 });
  });

  it("list 对选区覆盖的每一行独立 toggle", () => {
    expect(applyTool("a\nb", 0, 3, "list")).toEqual({ text: "- a\n- b", start: 2, end: 7 });
    expect(applyTool("- a\nb", 0, 5, "list")).toEqual({ text: "a\n- b", start: 0, end: 5 });
  });

  it("fence 以整行围栏包住选区块", () => {
    expect(applyTool("code me", 0, 7, "fence")).toEqual({ text: "```\ncode me\n```", start: 4, end: 11 });
  });

  it("产物可被 mdToHtml 渲染", () => {
    const { text } = applyTool("hello", 0, 5, "bold");
    expect(mdToHtml(text)).toBe("<p><strong>hello</strong></p>");
  });
});
