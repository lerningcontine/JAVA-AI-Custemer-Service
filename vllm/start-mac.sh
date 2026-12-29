#!/bin/bash
# macOS Apple Silicon 本地 vLLM 部署脚本（vLLM-Metal / MLX 后端）
# 用法（需以后台任务方式常驻运行，例如 nohup ./start-mac.sh & 或受管后台任务）：
#   VLLM_SERVICES=embed ./start-mac.sh   # 仅部署 BGE-M3 向量服务 (8001)
#   VLLM_SERVICES=chat  ./start-mac.sh   # 仅部署 Gemma 4 12B 问答服务 (8000)
#   ./start-mac.sh                       # 两个服务一起部署
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
VENV="${VLLM_METAL_VENV:-$HOME/.venv-vllm-metal}"
LOG_DIR="$ROOT/logs"
mkdir -p "$LOG_DIR"

# shellcheck disable=SC1090
source "$VENV/bin/activate"

# 优先使用 download-models.py 预下载的本地权重；未预下载时回退到 HF 仓库名
# 问答模型默认 Qwen3.5-4B MLX 4bit（24GB 内存可稳定加载）；可覆盖为 gemma-4-12B-it-4bit
LOCAL_ROOT="${VLLM_MODELS_DIR:-$HOME/vllm-models}"
CHAT_MODEL="${VLLM_CHAT_MODEL_PATH:-$LOCAL_ROOT/mlx-community/Qwen3.5-4B-MLX-4bit}"
CHAT_SERVED_NAME="${VLLM_CHAT_SERVED_NAME:-qwen3.5-4b}"
EMBED_MODEL="${VLLM_EMBED_MODEL_PATH:-$LOCAL_ROOT/BAAI/bge-m3}"
if [ ! -d "$CHAT_MODEL" ]; then
  CHAT_MODEL="$LOCAL_ROOT/mlx-community/gemma-4-12B-it-4bit"
  CHAT_SERVED_NAME="${VLLM_CHAT_SERVED_NAME:-gemma4:12b}"
fi
[ -d "$CHAT_MODEL" ] || CHAT_MODEL="mlx-community/Qwen3.5-4B-MLX-4bit"
[ -d "$EMBED_MODEL" ] || EMBED_MODEL="BAAI/bge-m3"

export HF_ENDPOINT="${HF_ENDPOINT:-https://hf-mirror.com}"
SERVICES="${VLLM_SERVICES:-both}"

wait_healthy() {
  local name="$1" port="$2" pid="$3" log="$4"
  for _ in $(seq 1 450); do
    if ! kill -0 "$pid" 2>/dev/null; then
      echo "[$name] 进程已退出，查看日志：$log"
      tail -30 "$log"
      exit 1
    fi
    if curl -fsS --max-time 2 "http://127.0.0.1:$port/health" >/dev/null 2>&1; then
      echo "[$name] ready on http://127.0.0.1:$port/v1"
      return 0
    fi
    sleep 2
  done
  echo "[$name] 启动超时，查看日志：$log"
  exit 1
}

start_embed() {
  echo "== 启动 vLLM-Metal 向量服务 bge-m3 ($EMBED_MODEL) =="
  VLLM_ENABLE_V1_MULTIPROCESSING=0 nohup vllm serve "$EMBED_MODEL" \
    --runner pooling \
    --served-model-name bge-m3 \
    --host 127.0.0.1 --port 8001 \
    --max-model-len 8192 \
    > "$LOG_DIR/embed.log" 2>&1 &
  local pid=$!
  echo "$pid" > "$LOG_DIR/embed.pid"
  wait_healthy embed 8001 "$pid" "$LOG_DIR/embed.log"
}

start_chat() {
  echo "== 启动 vLLM-Metal 问答服务 $CHAT_SERVED_NAME ($CHAT_MODEL) =="
  # Qwen3.5-4B 权重约 3 GB，8192 上下文 KV 需求小，24GB 内存可稳定加载；
  # 若切回 Gemma 4 12B（6.3 GB），需将 VLLM_CHAT_MAX_LEN 降到 3072 左右。
  nohup vllm serve "$CHAT_MODEL" \
    --served-model-name "$CHAT_SERVED_NAME" \
    --host 127.0.0.1 --port 8000 \
    --max-model-len "${VLLM_CHAT_MAX_LEN:-8192}" \
    --max-num-batched-tokens 2048 \
    --gpu-memory-utilization "${VLLM_CHAT_GPU_UTIL:-0.6}" \
    > "$LOG_DIR/chat.log" 2>&1 &
  local pid=$!
  echo "$pid" > "$LOG_DIR/chat.pid"
  wait_healthy chat 8000 "$pid" "$LOG_DIR/chat.log"
}

case "$SERVICES" in
  embed) start_embed ;;
  chat)  start_chat ;;
  both)  start_chat; start_embed ;;
  *) echo "VLLM_SERVICES 只能是 embed / chat / both"; exit 1 ;;
esac

echo "== 部署完成（${SERVICES}）=="
echo "embed: http://127.0.0.1:8001/v1/embeddings        (model=bge-m3, 1024维)"
echo "chat : http://127.0.0.1:8000/v1/chat/completions  (model=$CHAT_SERVED_NAME)"

# 保持脚本前台存活，防止受管任务退出时回收子进程
wait
