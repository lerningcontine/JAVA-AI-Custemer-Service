#!/bin/bash
# 构建两个 vLLM 推理镜像（linux/amd64 + NVIDIA GPU 使用；Apple Silicon 只能构建、不能运行）
#
# 用法：
#   ./build-images.sh              # 构建 chat + embed
#   ./build-images.sh chat         # 只构建问答镜像
#   ./build-images.sh embed        # 只构建向量镜像
#   VLLM_PUSH=1 ./build-images.sh  # 构建后用 docker push 推送（需先 docker login）
#   VLLM_PLATFORM=linux/amd64 VLLM_WEIGHTS_DIR=$HOME/vllm-models ./build-images.sh
#
# 权重目录（VLLM_WEIGHTS_DIR，默认 ~/vllm-models）需要已有：
#   Qwen/Qwen3.5-4B   （HF BF16 权重，约 9.3 GB；缺失时脚本会尝试自动下载）
#   BAAI/bge-m3       （约 2.1 GB；缺失时脚本会尝试自动下载）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
WEIGHTS_DIR="${VLLM_WEIGHTS_DIR:-$HOME/vllm-models}"
PLATFORM="${VLLM_PLATFORM:-linux/amd64}"
BASE_IMAGE="${VLLM_BASE_IMAGE:-docker.m.daocloud.io/vllm/vllm-openai:latest-x86_64-cu129}"
CHAT_REPO="Qwen/Qwen3.5-4B"
CHAT_DIR="$WEIGHTS_DIR/$CHAT_REPO"
CHAT_IMAGE="${VLLM_CHAT_IMAGE:-ai-customer-service/vllm-chat:qwen3.5-4b}"
EMBED_REPO="BAAI/bge-m3"
EMBED_DIR="$WEIGHTS_DIR/$EMBED_REPO"
EMBED_IMAGE="${VLLM_EMBED_IMAGE:-ai-customer-service/vllm-embed:bge-m3}"

ensure_weights() {
  local repo="$1" dir="$2"
  # 以主干 safetensors/config 作为完整性哨兵，缺失则调用下载脚本补齐（跳过已存在文件）
  if [ -f "$dir/config.json" ] && ls "$dir"/*.safetensors >/dev/null 2>&1; then
    echo "[weights] $repo 已就绪：$dir"
    return 0
  fi
  echo "[weights] $repo 缺失，开始下载到 $dir ..."
  VLLM_MODELS_DIR="$WEIGHTS_DIR" python3 "$ROOT/download-models.py" "$repo"
}

build_one() {
  local name="$1" dockerfile="$2" weights_dir="$3" image="$4"
  echo "== 构建 ${name} 镜像：${image}（${PLATFORM}）=="
  local args=(
    buildx build
    --platform "$PLATFORM"
    -f "$ROOT/$dockerfile"
    --build-context "weights=$weights_dir"
    --build-arg "BASE_IMAGE=$BASE_IMAGE"
    -t "$image"
  )
  if [ "${VLLM_PUSH:-0}" = "1" ]; then
    args+=(--push)
  else
    args+=(--load)
  fi
  docker "${args[@]}" "$ROOT"
  echo "[ok] $image"
}

SELECT="${1:-all}"
case "$SELECT" in
  chat)  ensure_weights "$CHAT_REPO" "$CHAT_DIR";  build_one chat  Dockerfile.chat  "$CHAT_DIR"  "$CHAT_IMAGE" ;;
  embed) ensure_weights "$EMBED_REPO" "$EMBED_DIR"; build_one embed Dockerfile.embed "$EMBED_DIR" "$EMBED_IMAGE" ;;
  all|both)
    ensure_weights "$CHAT_REPO" "$CHAT_DIR"
    ensure_weights "$EMBED_REPO" "$EMBED_DIR"
    build_one chat  Dockerfile.chat  "$CHAT_DIR"  "$CHAT_IMAGE"
    build_one embed Dockerfile.embed "$EMBED_DIR" "$EMBED_IMAGE" ;;
  *) echo "用法：$0 [chat|embed|all]" >&2; exit 2 ;;
esac

echo
echo "== 构建完成 =="
docker images --format '{{.Repository}}:{{.Tag}}  {{.Size}}' | grep 'ai-customer-service/vllm-' || true
echo
echo "下一步（NVIDIA GPU 服务器）：docker compose up -d"
