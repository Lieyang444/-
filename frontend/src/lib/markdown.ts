// 手写 Markdown 子集渲染（tasks 3.1）：next 骨架零依赖（package.json 只有 next/react），
// 且攻略正文是运营写入的半可信内容——转义优先于一切解析（XSS 红线），链接仅放行 https。
// 支持子集：#..###### 标题、段落、-/* 无序列表、``` 围栏代码、**粗体**、*斜体*、`行内码`、[文](https://…)。

const escapeHtml = (s: string): string =>
  s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");

/** 行内渲染：输入必须未转义；先整体转义，再按安全顺序回填标签。 */
function inline(raw: string): string {
  let s = escapeHtml(raw);
  // 行内码优先：其内容只转义、不再叠样式
  const codes: string[] = [];
  s = s.replace(/`([^`\n]+)`/g, (_m, c: string) => {
    codes.push(c);
    return `\u0000${codes.length - 1}\u0000`;
  });
  // 链接：url 已在转义文本上判定，仅 https:// 起头才成锚；其余保留转义后的纯文本
  s = s.replace(/\[([^\]]*)\]\(([^)\s]+)\)/g, (_m, text: string, url: string) => {
    const href = url.replace(/&amp;/g, "&"); // 还原实体以判断协议与写 href（引号实体仍在，属性封闭）
    if (!/^https:\/\//i.test(href)) return text;
    return `<a href="${href}" rel="noopener noreferrer" target="_blank">${text}</a>`;
  });
  s = s.replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>");
  s = s.replace(/\*([^*\n]+)\*/g, "<em>$1</em>");
  s = s.replace(/\u0000(\d+)\u0000/g, (_m, i: string) => `<code>${codes[Number(i)]}</code>`);
  return s;
}

export function mdToHtml(md: string): string {
  if (!md || !md.trim()) return "";
  const lines = md.replace(/\r\n?/g, "\n").split("\n");
  const out: string[] = [];
  let para: string[] = [];
  let list: string[] = [];
  let fence: string[] | null = null;
  const flushPara = () => {
    if (para.length) {
      out.push(`<p>${para.map(inline).join(" ")}</p>`);
      para = [];
    }
  };
  const flushList = () => {
    if (list.length) {
      out.push(`<ul>${list.map((li) => `<li>${inline(li)}</li>`).join("")}</ul>`);
      list = [];
    }
  };
  for (const line of lines) {
    if (line.trimStart().startsWith("```")) {
      flushPara();
      flushList();
      if (fence === null) fence = [];
      else {
        out.push(`<pre><code>${escapeHtml(fence.join("\n"))}</code></pre>`);
        fence = null;
      }
      continue;
    }
    if (fence !== null) {
      fence.push(line);
      continue;
    }
    const heading = /^(#{1,6}) +(.*\S) *$/.exec(line);
    const item = /^[-*] +(.*\S) *$/.exec(line);
    if (heading) {
      flushPara();
      flushList();
      out.push(`<h${heading[1].length}>${inline(heading[2])}</h${heading[1].length}>`);
    } else if (item) {
      flushPara();
      list.push(item[1]);
    } else if (line.trim() === "") {
      flushPara();
      flushList();
    } else {
      flushList();
      para.push(line);
    }
  }
  if (fence !== null) out.push(`<pre><code>${escapeHtml(fence.join("\n"))}</code></pre>`); // 未闭合围栏：按代码收口
  flushPara();
  flushList();
  return out.join("");
}
