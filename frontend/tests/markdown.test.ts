import { describe, expect, it } from "vitest";
import { mdToHtml } from "../src/lib/markdown";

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
