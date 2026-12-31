#!/bin/bash
# 停止 macOS 本地 vLLM-Metal 服务
set -uo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
LOG_DIR="$ROOT/logs"

stop_by_pid() {
  local name="$1" pid_file="$2"
  if [ -f "$pid_file" ]; then
    local pid
    pid="$(cat "$pid_file")"
    if kill -0 "$pid" 2>/dev/null; then
      kill "$pid" && echo "[$name] stopped (pid=$pid)"
    else
      echo "[$name] not running (pid file stale)"
    fi
    rm -f "$pid_file"
    return 0
  fi
  return 1
}

# 先停 embed 守护进程（否则杀掉子进程后 3 秒会被守护循环重新拉起），再按 pid / 端口停服务
stop_by_pid supervisor "$LOG_DIR/embed-supervisor.pid" || true
# 先按 pid 文件停；若服务由受管后台任务启动（pid 文件缺失/失效），再按端口兜底
stop_by_pid embed "$LOG_DIR/embed.pid" || {
  pids="$(lsof -nP -iTCP:8001 -sTCP:LISTEN -t 2>/dev/null || true)"
  if [ -n "$pids" ]; then kill $pids && echo "[embed] stopped by port 8001"; else echo "[embed] not running"; fi
}
stop_by_pid chat "$LOG_DIR/chat.pid" || {
  pids="$(lsof -nP -iTCP:8000 -sTCP:LISTEN -t 2>/dev/null || true)"
  if [ -n "$pids" ]; then kill $pids && echo "[chat] stopped by port 8000"; else echo "[chat] not running"; fi
}
