"""统一中间表示（IR）：所有格式提取后归一化为 Document + Block 序列。"""
from __future__ import annotations

from dataclasses import asdict, dataclass, field
from enum import Enum
from typing import Any


class BlockType(str, Enum):
    HEADING = "heading"
    PARAGRAPH = "paragraph"
    TABLE = "table"
    LIST_ITEM = "list_item"
    CODE = "code"
    QUOTE = "quote"
    IMAGE = "image"
    PAGE_BREAK = "page_break"
    HR = "hr"


@dataclass
class Block:
    """文档中的最小语义单元。"""

    type: BlockType
    text: str = ""
    level: int | None = None          # 标题级别 1-6 / 列表缩进层级
    page: int | None = None           # PDF 页码（从 1 开始）
    rows: list[list[str]] = field(default_factory=list)   # 表格全部行（含表头）
    header: list[str] = field(default_factory=list)       # 表格表头
    language: str | None = None       # 代码块语言
    alt: str | None = None            # 图片替代文本
    src: str | None = None            # 图片来源路径/地址
    meta: dict[str, Any] = field(default_factory=dict)
    id: str = ""                      # 由 pipeline 统一编号

    def plain_text(self) -> str:
        """返回适合检索/分块的纯文本。"""
        if self.type == BlockType.TABLE:
            lines = []
            if self.header:
                lines.append(" | ".join(self.header))
            for row in self.rows:
                lines.append(" | ".join(str(c) for c in row))
            return "\n".join(lines)
        if self.type == BlockType.IMAGE:
            return self.alt or ""
        return self.text

    def to_dict(self) -> dict:
        data = asdict(self)
        data["type"] = self.type.value
        return {k: v for k, v in data.items() if v not in (None, "", [], {})} or {"type": self.type.value}


@dataclass
class DocumentMeta:
    doc_id: str
    source_path: str
    file_name: str
    file_type: str
    mime_type: str = ""
    size_bytes: int = 0
    sha256: str = ""
    title: str = ""
    author: str = ""
    created_at: str = ""
    modified_at: str = ""
    page_count: int | None = None
    language: str = "zh"
    extractor: str = ""
    warnings: list[str] = field(default_factory=list)
    extra: dict[str, Any] = field(default_factory=dict)


@dataclass
class Chunk:
    """供检索增强生成（RAG）使用的语义分块。"""

    id: str
    text: str
    block_ids: list[str] = field(default_factory=list)
    heading_path: list[str] = field(default_factory=list)
    char_count: int = 0

    def to_dict(self) -> dict:
        return asdict(self)


@dataclass
class DocumentStats:
    block_count: int = 0
    paragraph_count: int = 0
    heading_count: int = 0
    table_count: int = 0
    code_count: int = 0
    char_count: int = 0
    chunk_count: int = 0
    elapsed_ms: int = 0

    def to_dict(self) -> dict:
        return asdict(self)


@dataclass
class ExtractedDocument:
    """单份文档的完整提取结果，可序列化为 JSON 供 Java 侧消费。"""

    schema_version: str
    meta: DocumentMeta
    blocks: list[Block] = field(default_factory=list)
    chunks: list[Chunk] = field(default_factory=list)
    stats: DocumentStats = field(default_factory=DocumentStats)

    def to_dict(self) -> dict:
        return {
            "schema_version": self.schema_version,
            "meta": asdict(self.meta),
            "blocks": [b.to_dict() for b in self.blocks],
            "chunks": [c.to_dict() for c in self.chunks],
            "stats": self.stats.to_dict(),
        }

    @classmethod
    def from_dict(cls, data: dict) -> "ExtractedDocument":
        meta = DocumentMeta(**data["meta"])
        blocks = []
        for raw in data.get("blocks", []):
            raw = dict(raw)
            raw["type"] = BlockType(raw["type"])
            blocks.append(Block(**raw))
        chunks = [Chunk(**c) for c in data.get("chunks", [])]
        stats = DocumentStats(**data.get("stats", {}))
        return cls(
            schema_version=data.get("schema_version", "1.0"),
            meta=meta,
            blocks=blocks,
            chunks=chunks,
            stats=stats,
        )

    def to_markdown(self, include_chunks: bool = False) -> str:
        """无损度较高地还原为 Markdown，便于人工审阅或入库。"""
        lines: list[str] = []
        for block in self.blocks:
            t = block.type
            if t == BlockType.HEADING:
                lines.append(f"{'#' * (block.level or 1)} {block.text}")
            elif t == BlockType.TABLE:
                rows = block.rows or ([block.header] if block.header else [])
                if rows:
                    width = max(len(r) for r in rows)
                    rows = [list(r) + [""] * (width - len(r)) for r in rows]
                    lines.append("| " + " | ".join(rows[0]) + " |")
                    lines.append("| " + " | ".join(["---"] * width) + " |")
                    for r in rows[1:]:
                        lines.append("| " + " | ".join(r) + " |")
            elif t == BlockType.CODE:
                lines.append(f"```{block.language or ''}\n{block.text}\n```")
            elif t == BlockType.QUOTE:
                lines.extend("> " + ln for ln in block.text.splitlines())
            elif t == BlockType.LIST_ITEM:
                indent = "  " * max(0, (block.level or 1) - 1)
                lines.append(f"{indent}- {block.text}")
            elif t == BlockType.IMAGE:
                lines.append(f"![{block.alt or ''}]({block.src or ''})")
            elif t == BlockType.HR:
                lines.append("---")
            elif t == BlockType.PAGE_BREAK:
                continue
            else:
                if block.text.strip():
                    lines.append(block.text.strip())
        if include_chunks and self.chunks:
            lines.append("\n---\n<!-- 语义分块 -->")
            for c in self.chunks:
                lines.append(f"### {c.id} ({' / '.join(c.heading_path) or '正文'})")
                lines.append(c.text)
        return "\n\n".join(lines).strip() + "\n"

    def to_text(self) -> str:
        """按块顺序拼接为纯文本。"""
        return "\n".join(b.plain_text() for b in self.blocks if b.plain_text().strip())


@dataclass
class BatchResult:
    """批量处理结果，含成功项与失败项的隔离记录。"""

    succeeded: list[ExtractedDocument] = field(default_factory=list)
    failed: list[dict] = field(default_factory=list)
    total_files: int = 0
    elapsed_ms: int = 0

    @property
    def success_count(self) -> int:
        return len(self.succeeded)

    @property
    def failure_count(self) -> int:
        return len(self.failed)

    def to_dict(self) -> dict:
        return {
            "total_files": self.total_files,
            "success_count": self.success_count,
            "failure_count": self.failure_count,
            "elapsed_ms": self.elapsed_ms,
            "documents": [
                {
                    "file_name": d.meta.file_name,
                    "file_type": d.meta.file_type,
                    "doc_id": d.meta.doc_id,
                    "blocks": len(d.blocks),
                    "tables": d.stats.table_count,
                    "chars": d.stats.char_count,
                    "extractor": d.meta.extractor,
                    "warnings": d.meta.warnings,
                }
                for d in self.succeeded
            ],
            "failures": self.failed,
        }
