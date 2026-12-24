#!/usr/bin/env sh
# dev.sh — 同时拉起后端(:8090)与前端(:3000, Next.js)开发服务器；Ctrl+C 时 trap 保证两个进程一起退出。
# 浏览器只面对 :3000（页面 + /api/bff/* 同源，BFF 服务端转直连 :8090），全零 CORS（architecture.md §4）。
set -u
cd "$(dirname "$0")/.."

# harness/env.md：Node 不在 Git Bash PATH 上，需显式导出
export PATH="/c/Program Files/nodejs:$PATH"

BACKEND_PID=""
FRONTEND_PID=""
cleanup() {
  echo ""
  echo "[dev] stopping ..."
  [ -n "$FRONTEND_PID" ] && kill "$FRONTEND_PID" 2>/dev/null
  [ -n "$BACKEND_PID" ] && kill "$BACKEND_PID" 2>/dev/null
  wait 2>/dev/null
}
trap cleanup EXIT INT TERM

echo "[dev] backend  -> http://localhost:8090 (/api/v1/health)"
(cd backend && mvn -q spring-boot:run) &
BACKEND_PID=$!

echo "[dev] frontend -> http://localhost:3000 (SSR + /api/bff/*)"
(cd frontend && npm run dev) &
FRONTEND_PID=$!

wait
