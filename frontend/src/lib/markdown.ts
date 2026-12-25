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

// ---------- 编辑器工具栏（零依赖选型的一部分：语义收口在此，组件只接 textarea） ----------
// 只产 mdToHtml 已支持的语法（标题/列表/围栏/粗斜体/行内码/https 链接），编辑器不引入渲染子集之外的语法。

export type ToolAction = "bold" | "italic" | "code" | "link" | "heading" | "list" | "fence";

export interface ToolResult {
  text: string;
  start: number;
  end: number;
}

const WRAP = { bold: "**", italic: "*", code: "`" } as const;

const lineStartOf = (t: string, p: number): number => (p <= 0 ? 0 : t.lastIndexOf("\n", p - 1) + 1);
const lineEndOf = (t: string, p: number): number => {
  const i = t.indexOf("\n", p);
  return i === -1 ? t.length : i;
};
/** 行首前缀加/摘时的光标平移：行首之前的位置不动；摘除不越过行首。 */
const shiftPos = (p: number, ls: number, delta: number): number => (p <= ls ? p : Math.max(ls, p + delta));

/** 对 [start,end) 选区施加工具栏动作，返回新文本与新选区（光标由调用方回写 textarea）。 */
export function applyTool(text: string, start: number, end: number, action: ToolAction): ToolResult {
  if (action === "bold" || action === "italic" || action === "code") {
    const m = WRAP[action];
    return {
      text: text.slice(0, start) + m + text.slice(start, end) + m + text.slice(end),
      start: start + m.length,
      end: end + m.length,
    };
  }
  if (action === "link") {
    // 仅 https:// 起头——渲染端只放行 https 链接（XSS 红线），工具栏别把用户往死链上引。
    const ins = `[${text.slice(start, end)}](https://)`;
    const pos = start + ins.length - 1; // 光标落在 url 内（闭合括号之前），接着敲路径
    return { text: text.slice(0, start) + ins + text.slice(end), start: pos, end: pos };
  }
  if (action === "fence") {
    const ls = lineStartOf(text, start);
    const le = lineEndOf(text, end);
    return {
      text: `${text.slice(0, ls)}\`\`\`\n${text.slice(ls, le)}\n\`\`\`${text.slice(le)}`,
      start: start + 4,
      end: end + 4,
    };
  }
  if (action === "heading") {
    // 只作用锚点行；已有 #..###### 前缀则摘除（toggle）。
    const ls = lineStartOf(text, start);
    const le = lineEndOf(text, start);
    const line = text.slice(ls, le);
    const m = /^#{1,6} /.exec(line);
    if (m) {
      return {
        text: text.slice(0, ls) + line.slice(m[0].length) + text.slice(le),
        start: shiftPos(start, ls, -m[0].length),
        end: shiftPos(end, ls, -m[0].length),
      };
    }
    return { text: `${text.slice(0, ls)}# ${text.slice(ls)}`, start: shiftPos(start, ls, 2), end: shiftPos(end, ls, 2) };
  }
  // list：选区覆盖的每一行独立 toggle "- "，逐行位移不同 → 按行的新旧起点表映射光标。
  const ls = lineStartOf(text, start);
  const le = lineEndOf(text, end);
  const lines = text.slice(ls, le).split("\n");
  const out: string[] = [];
  const oldStarts: number[] = [0];
  const newStarts: number[] = [0];
  const deltas: number[] = [];
  for (const ln of lines) {
    const has = ln.startsWith("- ");
    const next = has ? ln.slice(2) : `- ${ln}`;
    deltas.push(next.length - ln.length);
    out.push(next);
    oldStarts.push(oldStarts[oldStarts.length - 1] + ln.length + 1);
    newStarts.push(newStarts[newStarts.length - 1] + next.length + 1);
  }
  const map = (p: number): number => {
    const local = Math.min(p - ls, oldStarts[oldStarts.length - 1]);
    let i = 0;
    while (i < lines.length - 1 && local > oldStarts[i + 1]) i++;
    const q = local - oldStarts[i];
    const d = deltas[i];
    return ls + newStarts[i] + (d > 0 ? q + d : Math.max(0, q + d));
  };
  return { text: text.slice(0, ls) + out.join("\n") + text.slice(le), start: map(start), end: map(end) };
}
