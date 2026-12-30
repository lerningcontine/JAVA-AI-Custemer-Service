#!/usr/bin/env python3
"""多线程分片下载 vLLM-Metal 所需模型权重（通过 HF 镜像，支持断点续传）。"""
import concurrent.futures
import json
import os
import sys
import time
import urllib.parse
from pathlib import Path

import requests

ENDPOINT = os.environ.get("HF_ENDPOINT", "https://hf-mirror.com").rstrip("/")
DEST_ROOT = Path(os.environ.get("VLLM_MODELS_DIR", Path.home() / "vllm-models"))
CHUNK = 16 * 1024 * 1024
WORKERS = int(os.environ.get("VLLM_DOWNLOAD_WORKERS", "4"))
RETRIES = int(os.environ.get("VLLM_DOWNLOAD_RETRIES", "12"))

REPOS = {
    "mlx-community/gemma-4-12B-it-4bit": {
        "chat_template.jinja", "config.json", "generation_config.json",
        "model-00001-of-00002.safetensors", "model-00002-of-00002.safetensors",
        "model.safetensors.index.json", "processor_config.json",
        "tokenizer.json", "tokenizer_config.json",
    },
    "mlx-community/Qwen3.5-4B-MLX-4bit": {
        "chat_template.jinja", "config.json", "model.safetensors",
        "model.safetensors.index.json", "preprocessor_config.json",
        "processor_config.json", "tokenizer.json", "tokenizer_config.json",
        "video_preprocessor_config.json", "vocab.json",
    },
    "BAAI/bge-m3": {
        "1_Pooling/config.json", "colbert_linear.pt", "config.json",
        "config_sentence_transformers.json", "modules.json", "pytorch_model.bin",
        "sentence_bert_config.json", "sentencepiece.bpe.model",
        "sparse_linear.pt", "special_tokens_map.json",
        "tokenizer.json", "tokenizer_config.json",
    },
    # 生产 GPU 镜像（linux/amd64, vLLM CUDA）用的 BF16 权重；
    # 与 MLX 4bit 权重不同，CUDA 版 vLLM 无法加载 MLX 量化格式
    "Qwen/Qwen3.5-4B": {
        "chat_template.jinja", "config.json", "merges.txt",
        "model.safetensors-00001-of-00002.safetensors",
        "model.safetensors-00002-of-00002.safetensors",
        "model.safetensors.index.json", "preprocessor_config.json",
        "tokenizer.json", "tokenizer_config.json",
        "video_preprocessor_config.json", "vocab.json",
    },
}


def resolve_url(repo: str, filename: str) -> str:
    return f"{ENDPOINT}/{repo}/resolve/main/{urllib.parse.quote(filename)}"


def fetch_sizes(repo: str) -> dict:
    api = f"{ENDPOINT}/api/models/{repo}/tree/main?recursive=true"
    r = requests.get(api, timeout=60)
    r.raise_for_status()
    return {item["path"]: int(item.get("size") or 0) for item in r.json()}


def download_chunk(url: str, part_path: Path, start: int, end: int) -> int:
    expected = end - start + 1
    if part_path.exists() and part_path.stat().st_size == expected:
        return expected
    for attempt in range(RETRIES):
        try:
            r = requests.get(
                url, headers={"Range": f"bytes={start}-{end}"},
                allow_redirects=True, timeout=(30, 180), stream=True,
            )
            if r.status_code == 429:
                retry_after = r.headers.get("Retry-After")
                raise IOError(f"429 Too Many Requests (Retry-After={retry_after})")
            r.raise_for_status()
            tmp = part_path.with_suffix(part_path.suffix + ".tmp")
            got = 0
            with open(tmp, "wb") as f:
                for block in r.iter_content(chunk_size=256 * 1024):
                    if block:
                        f.write(block)
                        got += len(block)
            if got != expected:
                raise IOError(f"short chunk {got}/{expected}")
            os.replace(tmp, part_path)
            return got
        except Exception as e:
            if attempt == RETRIES - 1:
                raise
            delay = min(60, 2 ** (attempt + 1))
            print(f"  retry {attempt + 1}/{RETRIES} for {part_path.name} (wait {delay}s): {e}", flush=True)
            time.sleep(delay)
    return 0


def download_file(repo: str, filename: str, dest: Path, size: int) -> None:
    url = resolve_url(repo, filename)
    if dest.exists() and dest.stat().st_size == size and size > 0:
        print(f"[skip] {repo}/{filename} ({size} bytes)", flush=True)
        return
    if not dest.parent.exists():
        dest.parent.mkdir(parents=True, exist_ok=True)
    parts_dir = dest.parent / f".parts-{dest.name}"
    if not parts_dir.exists():
        parts_dir.mkdir(exist_ok=True)
    print(f"[get ] {repo}/{filename} ({size / 1e9:.2f} GB)", flush=True)
    if size <= CHUNK:
        download_chunk(url, parts_dir / "part-0", 0, size - 1)
        os.replace(parts_dir / "part-0", dest)
    else:
        ranges = [(i, i * CHUNK, min((i + 1) * CHUNK - 1, size - 1))
                  for i in range((size + CHUNK - 1) // CHUNK)]
        with concurrent.futures.ThreadPoolExecutor(max_workers=WORKERS) as pool:
            futures = {
                pool.submit(download_chunk, url, parts_dir / f"part-{idx:05d}", s, e): idx
                for idx, s, e in ranges
            }
            for fut in concurrent.futures.as_completed(futures):
                fut.result()
        with open(dest, "wb") as out:
            for idx, _, _ in ranges:
                with open(parts_dir / f"part-{idx:05d}", "rb") as f:
                    while True:
                        b = f.read(1024 * 1024)
                        if not b:
                            break
                        out.write(b)
        for p in parts_dir.glob("part-*"):
            p.unlink()
        try:
            parts_dir.rmdir()
        except OSError:
            pass  # 空分片目录残留不影响模型加载
    print(f"[done] {dest.name} ({dest.stat().st_size} bytes)", flush=True)


def main() -> None:
    selected = set(sys.argv[1:]) if len(sys.argv) > 1 else None
    for repo, files in REPOS.items():
        if selected and repo not in selected:
            continue
        sizes = fetch_sizes(repo)
        for filename in sorted(files):
            download_file(repo, filename, DEST_ROOT / repo / filename, sizes.get(filename, 0))
    print("ALL_MODELS_READY", flush=True)


if __name__ == "__main__":
    main()
