#!/usr/bin/env sh
# check.sh — 本仓库唯一的"绿"的标准。骨架阶段校验三层结构完整性；
# 技术栈确定后，在此追加 lint / test / build（保持单一入口不变）。
# 语义：全部通过退出码 0；任何一项失败非 0 并打印可定位原因。
set -u
cd "$(dirname "$0")/.."

FAIL=0
ok()   { printf '  [ok]   %s\n' "$1"; }
bad()  { printf '  [FAIL] %s\n' "$1"; FAIL=1; }

echo "== 1. harness/openspec/skills 关键文件存在 =="
for f in \
  AGENTS.md README.md \
  openspec/project.md openspec/AGENTS.md openspec/specs/README.md \
  openspec/changes/README.md openspec/changes/templates/proposal.md \
  openspec/changes/templates/tasks.md openspec/changes/templates/design.md \
  openspec/changes/templates/spec-delta.md \
  skills/README.md harness/README.md harness/env.md harness/commands.md \
  harness/feedback.md harness/guardrails.md scripts/check.sh docs/workflow.md \
  docs/architecture.md
do
  [ -f "$f" ] && ok "$f" || bad "缺失: $f"
done

echo "== 2. 每个技能目录含 SKILL.md 且有 frontmatter name =="
for d in skills/*/; do
  s="$d/SKILL.md"
  if [ -f "$s" ]; then
    if head -n 5 "$s" | grep -q '^name: '; then ok "$s"
    else bad "$s 缺少 frontmatter name:"; fi
  else
    bad "$d 缺 SKILL.md"
  fi
done

echo "== 3. 进行中 change 结构合规（有 tasks.md 才算合法目录） =="
found=0
for d in openspec/changes/*/; do
  name=$(basename "$d")
  case "$name" in templates|archive) continue ;; esac
  found=1
  [ -f "$d/proposal.md" ] && ok "change $name: proposal.md" || bad "change $name 缺 proposal.md"
  [ -f "$d/tasks.md" ]    && ok "change $name: tasks.md"    || bad "change $name 缺 tasks.md"
done
[ "$found" -eq 0 ] && echo "  (无进行中 change)"

# ---- 技术栈定稿后在此追加：lint / unit test / build ----
# 例：npm run lint && npm test && npm run build

if [ "$FAIL" -eq 0 ]; then echo "RESULT: PASS"; exit 0; else echo "RESULT: FAIL"; exit 1; fi
