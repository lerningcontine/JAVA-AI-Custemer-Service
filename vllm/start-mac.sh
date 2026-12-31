#!/bin/bash
# macOS Apple Silicon 本地 vLLM 部署脚本（vLLM-Metal / MLX 后端）
# 用法（需以后台任务方式常驻运行，例如 nohup ./start-mac.sh & 或受管后台任务）：
#   ./start-mac.sh                       # 默认仅部署 Gemma 4 12B 问答服务 (8000)
#   VLLM_SERVICES=chat  ./start-mac.sh   # 仅部署问答服务 (8000)
#   VLLM_SERVICES=embed ./start-mac.sh   # 仅部署 BGE-M3 向量服务 (8001)，仅在回退本地向量时使用
#   VLLM_SERVICES=both  ./start-mac.sh   # 两个服务一起部署
# 说明：向量（embedding/rerank）默认已切换为硅基流动远程接口（application-vllm.yaml 的 vllm.embed），
#       默认不再启动本地 8001 向量服务，避免占用 Metal 统一内存。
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
# 默认只起对话模型；向量模型默认走硅基流动远程接口（见 application-vllm.yaml vllm.embed）
SERVICES="${VLLM_SERVICES:-chat}"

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
  # 内存约束（24GB Apple Silicon 统一内存，问答模型与向量模型共享 Metal 显存）：
  #   --max-model-len 2048  单条最长 2048 token（当前最大整篇简历约 1.8k token，够用），
  #                         相比 8192 显著降低编码器批处理激活显存，避免 Metal OOM；
  #   --max-num-seqs 16     单轮最多并发 16 条序列（/v1/rerank 一次 50 篇会被调度器分批），
  #                         防止大批量重排时一次性分配过多显存导致
  #                         "Command buffer execution failed: Insufficient Memory"。
  # 另加守护循环：向量进程若仍异常退出（如 OOM / EngineDeadError），3 秒后自动重启，避免 8001 长时间不可用。
  : > "$LOG_DIR/embed.log"
  (
    trap 'kill "${child:-}" 2>/dev/null; exit 0' TERM INT
    while true; do
      VLLM_ENABLE_V1_MULTIPROCESSING=0 vllm serve "$EMBED_MODEL" \
        --runner pooling \
        --served-model-name bge-m3 \
        --host 127.0.0.1 --port 8001 \
        --max-model-len "${VLLM_EMBED_MAX_LEN:-2048}" \
        --max-num-seqs "${VLLM_EMBED_MAX_SEQS:-16}" \
        >> "$LOG_DIR/embed.log" 2>&1 &
      child=$!
      echo "$child" > "$LOG_DIR/embed.pid"
      code=0
      wait "$child" || code=$?
      echo "[embed] 进程退出（exit=${code}），3 秒后自动重启：$(date '+%F %T')" >> "$LOG_DIR/embed.log"
      sleep 3
    done
  ) &
  local supervisor=$!
  echo "$supervisor" > "$LOG_DIR/embed-supervisor.pid"
  wait_healthy embed 8001 "$supervisor" "$LOG_DIR/embed.log"
}

start_chat() {
  echo "== 启动 vLLM-Metal 问答服务 $CHAT_SERVED_NAME ($CHAT_MODEL) =="
  # 内存约束（24GB Apple Silicon 统一内存）：
  #   --max-model-len 4096    上下文 4096（简历约 1.8k token，够用），降低 KV Cache 预算；
  #   --max-num-seqs 4        限制并发序列数，避免 KV Cache 过度预留；
  #   --gpu-memory-utilization 0.3  按 25.8GB Metal 池计约 7.7GB，给系统留足余量。
  # 若切回 Gemma 4 12B（6.3 GB），需将 VLLM_CHAT_GPU_UTIL 适当提高、MAX_LEN 降到 3072 左右。
  nohup vllm serve "$CHAT_MODEL" \
    --served-model-name "$CHAT_SERVED_NAME" \
    --host 127.0.0.1 --port 8000 \
    --max-model-len "${VLLM_CHAT_MAX_LEN:-4096}" \
    --max-num-seqs "${VLLM_CHAT_MAX_SEQS:-4}" \
    --max-num-batched-tokens 2048 \
    --gpu-memory-utilization "${VLLM_CHAT_GPU_UTIL:-0.3}" \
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
if [ "$SERVICES" != "chat" ]; then
  echo "embed: http://127.0.0.1:8001/v1/embeddings        (本地回退模式 model=bge-m3, 1024维)"
fi
echo "chat : http://127.0.0.1:8000/v1/chat/completions  (model=$CHAT_SERVED_NAME)"
echo "向量默认接入硅基流动（https://api.siliconflow.cn，model=BAAI/bge-m3 / rerank=BAAI/bge-reranker-v2-m3）"

# 保持脚本前台存活，防止受管任务退出时回收子进程
wait
