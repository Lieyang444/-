# .codebuddy/skills/ — 技能注册入口（非正文）

IDE 的技能扫描器只认本目录（项目级技能目录），所以 `skills/` 里的 8 个工作方法在这里各有一个**注册入口**。

每个 `SKILL.md` 只写两样东西：

1. frontmatter 的 `name`（须与目录名、与 `skills/<name>/` 一致）与 `description`（触发条件，决定何时被加载）
2. 一句指回 `skills/<name>/SKILL.md` 的强制读取指令

**流程正文的唯一事实源仍是 `skills/<name>/SKILL.md`**——改流程只改那一处，本目录不复制正文，避免两份漂移。

## 维护

- 新增技能：先建 `skills/<name>/SKILL.md`，再在这里建同名目录 + 入口（`description` 直接抄正文的）。
- 触发不灵：只改本目录入口的 `description`（正文里的 description 仅作文档）。
- 技能列表在**会话启动时**扫描（日志里的 `Loaded N skills: builtin=…, project=…`）；改完入口要重新加载窗口或新开会话才生效。
- 若重新加载后技能列表仍无这些技能，说明当前构建扫描的是别的项目目录：把本目录整体改名/复制为 `.workbuddy/skills/` 再重载一次即可（入口内容不用改）。
