"""处理流水线：扫描 → 路由 → 提取 → 清洗 → 分块 → 统计 → 输出。"""
from __future__ import annotations

import fnmatch
import time
from pathlib import Path

from .config import SCHEMA_VERSION, PipelineConfig, load_config
from .core.registry import default_registry
from .errors import ExtractorError
from .models import BatchResult, BlockType, DocumentStats, ExtractedDocument
from .processors import build_chunks, clean_blocks
from .writers import write_document, write_manifest


class DocumentPipeline:
    def __init__(self, config: PipelineConfig | None = None, registry=None):
        self.config = config or load_config()
        self.registry = registry or default_registry(
            docx_backend=self.config.docx_backend,
            pdf_backend=self.config.pdf_backend,
        )

    def extract_file(self, path: str | Path) -> ExtractedDocument:
        start = time.perf_counter()
        p = Path(path).expanduser().resolve()
        max_bytes = self.config.max_file_mb * 1024 * 1024
        if p.stat().st_size > max_bytes:
            raise ExtractorError(f"文件超过大小限制（{self.config.max_file_mb} MB）", str(p))
        extractor = self.registry.get(p)
        meta, blocks = extractor.extract(p)
        if self.config.clean_text:
            blocks = clean_blocks(blocks, self.config)
        chunks = build_chunks(blocks, self.config.chunk_max_chars, self.config.chunk_overlap) if self.config.chunking else []
        stats = self._compute_stats(blocks, chunks, start)
        return ExtractedDocument(
            schema_version=SCHEMA_VERSION,
            meta=meta,
            blocks=blocks,
            chunks=chunks,
            stats=stats,
        )

    def scan_files(self, target: str | Path) -> list[Path]:
        p = Path(target).expanduser().resolve()
        if p.is_file():
            return [p]
        if not p.is_dir():
            raise ExtractorError(f"输入路径不存在：{p}", str(p))
        iterator = p.rglob("*") if self.config.recursive else p.glob("*")
        excluded = self.config.exclude
        files = []
        for item in iterator:
            if not item.is_file():
                continue
            name = item.name
            if any(fnmatch.fnmatch(name.lower(), pat.lower()) for pat in excluded):
                continue
            if not any(fnmatch.fnmatch(name.lower(), pat.lower()) for pat in self.config.include):
                continue
            files.append(item)
        return sorted(files)

    def extract_directory(self, target: str | Path, output_dir: str | Path | None = None) -> BatchResult:
        start = time.perf_counter()
        files = self.scan_files(target)
        result = BatchResult(total_files=len(files))
        out_root = Path(output_dir or self.config.output_dir).expanduser().resolve()
        base = Path(target).expanduser().resolve()
        for f in files:
            try:
                doc = self.extract_file(f)
                result.succeeded.append(doc)
                if output_dir is not None:
                    try:
                        rel = f.relative_to(base).parent
                    except ValueError:
                        rel = Path()
                    write_document(doc, out_root / rel, self.config.output_format)
            except ExtractorError as exc:
                result.failed.append({"file_path": str(f), **exc.to_dict()})
            except Exception as exc:  # 单文件失败隔离，不中断整批
                result.failed.append({
                    "file_path": str(f), "code": "UNEXPECTED_ERROR", "message": str(exc),
                })
        result.elapsed_ms = int((time.perf_counter() - start) * 1000)
        if output_dir is not None and self.config.write_manifest:
            write_manifest(result, out_root)
        return result

    @staticmethod
    def _compute_stats(blocks, chunks, start: float) -> DocumentStats:
        counts = {t: 0 for t in BlockType}
        for b in blocks:
            counts[b.type] += 1
        return DocumentStats(
            block_count=len(blocks),
            paragraph_count=counts[BlockType.PARAGRAPH],
            heading_count=counts[BlockType.HEADING],
            table_count=counts[BlockType.TABLE],
            code_count=counts[BlockType.CODE],
            char_count=sum(len(b.plain_text()) for b in blocks),
            chunk_count=len(chunks),
            elapsed_ms=int((time.perf_counter() - start) * 1000),
        )


def extract_file(path: str | Path, config: PipelineConfig | None = None) -> ExtractedDocument:
    return DocumentPipeline(config).extract_file(path)


def extract_directory(target: str | Path, output_dir: str | Path | None = None,
                      config: PipelineConfig | None = None) -> BatchResult:
    return DocumentPipeline(config).extract_directory(target, output_dir)
