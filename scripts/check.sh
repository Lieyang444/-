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
  # api-contract R6 S6.2：成功体统一封套化必须先改 spec，禁止只改实现的夹带。
  if [ -f "$d/proposal.md" ] && grep -q '封套' "$d/proposal.md" && grep -q '成功体' "$d/proposal.md"; then
    has_scenario_ref=0
    grep -Eq 'S[0-9]+(\.[0-9]+)?' "$d/proposal.md" && has_scenario_ref=1
    has_delta=0
    for cap in $(grep -oE 'specs/[a-z][a-z-]+' "$d/proposal.md" | sort -u); do
      delta="$d/$cap/spec.md"
      if [ -f "$delta" ] && grep -Eq '^(#### Scenario:|- \*\*S[0-9])' "$delta"; then
        has_delta=1
      fi
    done
    if [ "$has_scenario_ref" -eq 1 ] && [ "$has_delta" -eq 1 ]; then
      ok "change $name: 封套化提案列明受影响 spec/Scenario 并含整块 delta（R6 S6.2）"
    else
      bad "change $name: 成功体封套化未先列受影响能力 spec + Scenario 编号并整块修订（api-contract R6 S6.2 驳回）"
    fi
  fi
done
[ "$found" -eq 0 ] && echo "  (无进行中 change)"

echo "== 4. 渐进构建校验（对应包存在才执行，骨架阶段不阻塞） =="
if [ -f backend/pom.xml ]; then
  if (cd backend && mvn -q -B test) >/dev/null 2>&1; then
    ok "backend: mvn test"
  else
    bad "backend: mvn test 失败（cd backend && mvn -B test 看详情）"
  fi
fi
if [ -d frontend/node_modules ]; then
  export PATH="/c/Program Files/nodejs:$PATH"
  if (cd frontend && npm run --silent typecheck) >/dev/null 2>&1; then
    ok "frontend: tsc --noEmit"
  else
    bad "frontend: typecheck 失败（cd frontend && npm run typecheck 看详情）"
  fi
  if (cd frontend && npm test --silent) >/dev/null 2>&1; then
    ok "frontend: vitest"
  else
    bad "frontend: vitest 失败（cd frontend && npm test 看详情）"
  fi
elif [ -f frontend/package.json ]; then
  echo "  [skip] frontend 依赖未安装：npm install 后本节将自动纳入 typecheck/test"
fi

if [ "$FAIL" -eq 0 ]; then echo "RESULT: PASS"; exit 0; else echo "RESULT: FAIL"; exit 1; fi
