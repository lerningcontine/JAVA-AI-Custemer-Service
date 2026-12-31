#!/bin/bash
# vLLM-Metal 本机部署冒烟验证：检查健康、模型列表与向量维度
set -uo pipefail
EMBED_URL="${VLLM_EMBED_BASE_URL:-http://127.0.0.1:8001}"
SILICONFLOW_EMBED_URL="${VLLM_EMBED_REMOTE_URL:-https://api.siliconflow.cn（BAAI/bge-m3 + BAAI/bge-reranker-v2-m3）}"
CHAT_URL="${VLLM_CHAT_BASE_URL:-http://127.0.0.1:8000}"

echo "== [0] 本地 embed 探测（默认已切换为硅基流动远程向量，本地 8001 停用时可跳过）=="
EMBED_HEALTH="$(curl -s --max-time 3 -o /dev/null -w '%{http_code}' "$EMBED_URL/health")"
if [ "$EMBED_HEALTH" != "200" ]; then
  echo "本地向量服务 $EMBED_URL 未启动（HTTP ${EMBED_HEALTH}），跳过 [1]~[3]：向量/重排默认走 $SILICONFLOW_EMBED_URL"
else
  echo "== [1] embed /health =="
  echo "HTTP $EMBED_HEALTH"

  echo "== [2] embed /v1/models =="
  curl -s --max-time 5 "$EMBED_URL/v1/models" | python3 -c \
    "import sys,json; d=json.load(sys.stdin); print([x['id'] for x in d.get('data',[])])" 2>/dev/null

  echo "== [3] /v1/embeddings 维度与批量顺序 =="
  curl -s --max-time 120 "$EMBED_URL/v1/embeddings" \
    -H 'Content-Type: application/json' \
    -d '{"model":"bge-m3","input":["员工档案借阅流程是什么？","合同审批需要几级签批？"]}' \
    | python3 -c "
import sys, json
d = json.load(sys.stdin)
if 'error' in d:
    print('ERROR:', d['error']); sys.exit(1)
data = sorted(d['data'], key=lambda x: x['index'])
vectors = [x['embedding'] for x in data]
print('count =', len(vectors), 'dim =', len(vectors[0]))
print('first3 =', [round(v, 5) for v in vectors[0][:3]])
print('usage =', d.get('usage'))
assert len(vectors) == 2 and len(vectors[0]) == 1024, '维度或条数不符合预期'
print('PASS: bge-m3 输出 1024 维，符合 Milvus FLOAT_VECTOR(1024) + COSINE')
"
fi

echo "== [4] chat /health 与对话生成（若未启动则跳过）=="
CHAT_MODEL="${VLLM_CHAT_MODEL_NAME:-qwen3.5-4b}"
CHAT_HEALTH="$(curl -s --max-time 3 -o /dev/null -w '%{http_code}' "$CHAT_URL/health")"
echo "chat health: HTTP $CHAT_HEALTH"
if [ "$CHAT_HEALTH" = "200" ]; then
  curl -s --max-time 240 "$CHAT_URL/v1/chat/completions" \
    -H 'Content-Type: application/json' \
    -d "{\"model\":\"$CHAT_MODEL\",\"temperature\":0.2,\"max_tokens\":128,\"messages\":[{\"role\":\"user\",\"content\":\"用一句话说明什么是企业档案密级\"}],\"chat_template_kwargs\":{\"enable_thinking\":false}}" \
    | python3 -c "
import sys, json
d = json.load(sys.stdin)
if 'error' in d:
    print('ERROR:', d['error']); sys.exit(1)
m = d['choices'][0]['message']
content = (m.get('content') or '').strip()
print('content:', content[:160])
print('finish_reason:', d['choices'][0].get('finish_reason'), 'usage:', d.get('usage'))
assert content, 'content 为空（thinking 未关闭或 max_tokens 过小）'
print('PASS: 问答接口返回有效回答')
"
else
  echo "chat 未启动，跳过（VLLM_SERVICES=chat ./start-mac.sh 可单独启动）"
fi
