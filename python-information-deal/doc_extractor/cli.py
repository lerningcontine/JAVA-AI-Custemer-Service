"""命令行入口：python -m doc_extractor.cli extract <path> ..."""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from .config import PipelineConfig, load_config
from .pipeline import DocumentPipeline
from .writers import write_document, write_manifest


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="doc-extractor",
        description="提取 DOCX / PDF / Markdown 文档为统一结构化数据（JSON / Markdown / TXT）",
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("extract", help="提取单文件或批量目录")
    p.add_argument("input", help="输入文件或目录")
    p.add_argument("-o", "--output", help="输出目录（不指定则只输出摘要，不写文件）")
    p.add_argument("-f", "--format", choices=["all", "json", "markdown", "txt"], default=None)
    p.add_argument("-c", "--config", help="JSON 配置文件路径")
    p.add_argument("--pdf-backend", choices=["auto", "pdfplumber", "pypdf"])
    p.add_argument("--docx-backend", choices=["auto", "python-docx", "ooxml"])
    p.add_argument("--no-clean", action="store_true", help="跳过文本清洗")
    p.add_argument("--no-chunk", action="store_true", help="跳过语义分块")
    p.add_argument("--non-recursive", action="store_true", help="不递归子目录")
    p.add_argument("--summary", action="store_true", help="以 JSON 输出统计摘要")

    info = sub.add_parser("info", help="查看支持的格式与依赖状态")
    info.add_argument("--json", action="store_true")
    return parser


def _config_from_args(args) -> PipelineConfig:
    cfg = load_config(args.config if args.command == "extract" else None)
    overrides = {
        "pdf_backend": getattr(args, "pdf_backend", None),
        "docx_backend": getattr(args, "docx_backend", None),
        "output_format": getattr(args, "format", None),
    }
    for k, v in overrides.items():
        if v is not None:
            setattr(cfg, k, v)
    if args.command == "extract":
        if args.no_clean:
            cfg.clean_text = False
        if args.no_chunk:
            cfg.chunking = False
        if args.non_recursive:
            cfg.recursive = False
    return cfg


def cmd_info(args, cfg: PipelineConfig) -> int:
    pipeline = DocumentPipeline(cfg)
    deps = {}
    for module in ("docx", "pdfplumber", "pypdf", "charset_normalizer"):
        try:
            m = __import__(module)
            deps[module] = getattr(m, "__version__", "installed")
        except ImportError:
            deps[module] = None
    payload = {
        "supported_extensions": pipeline.registry.supported_extensions,
        "backends": [type(e).__name__ + ":" + e.backend_name for e in pipeline.registry.list_extractors()],
        "dependencies": deps,
    }
    if args.json:
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        print("支持格式：", ", ".join(payload["supported_extensions"]))
        for b in payload["backends"]:
            print("  后端：", b)
        for k, v in deps.items():
            print(f"  依赖 {k}: {v or '未安装（可选）'}")
    return 0


def cmd_extract(args, cfg: PipelineConfig) -> int:
    pipeline = DocumentPipeline(cfg)
    target = Path(args.input).expanduser()
    if target.is_file():
        doc = pipeline.extract_file(target)
        if args.output:
            written = write_document(doc, args.output, cfg.output_format)
            paths = [str(p) for p in written]
        else:
            paths = []
        if args.summary:
            print(json.dumps({"document": doc.to_dict(), "written": paths}, ensure_ascii=False, indent=2))
        else:
            print(f"✓ {doc.meta.file_name} [{doc.meta.file_type}] "
                  f"块 {doc.stats.block_count} / 表格 {doc.stats.table_count} / "
                  f"分块 {doc.stats.chunk_count} / 字符 {doc.stats.char_count} / "
                  f"{doc.stats.elapsed_ms}ms")
            for p in paths:
                print("  ->", p)
        return 0

    result = pipeline.extract_directory(target, args.output)
    if args.summary:
        print(json.dumps(result.to_dict(), ensure_ascii=False, indent=2))
    else:
        print(f"扫描 {result.total_files} 个文件｜成功 {result.success_count}｜失败 {result.failure_count}｜"
              f"耗时 {result.elapsed_ms}ms")
        for d in result.succeeded:
            print(f"  ✓ {d.meta.file_name}: 块 {d.stats.block_count}, 表格 {d.stats.table_count}, "
                  f"分块 {d.stats.chunk_count}")
        for f in result.failed:
            print(f"  ✗ {Path(f['file_path']).name}: [{f.get('code')}] {f.get('message')}", file=sys.stderr)
    return 1 if result.failed and result.success_count == 0 else 0


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    cfg = _config_from_args(args)
    if args.command == "info":
        return cmd_info(args, cfg)
    return cmd_extract(args, cfg)


if __name__ == "__main__":
    raise SystemExit(main())
