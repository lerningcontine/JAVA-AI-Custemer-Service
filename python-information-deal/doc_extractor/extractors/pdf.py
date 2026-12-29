"""PDF 提取器：优先 pdfplumber（支持表格），降级 pypdf（纯文本）。"""
from __future__ import annotations

import re
from pathlib import Path

from ..core.base import BaseExtractor
from ..errors import CorruptedDocumentError, MissingDependencyError
from ..models import Block, BlockType

CHAPTER_RE = re.compile(r"^\s*(第[一二三四五六七八九十百0-9]+[章节篇部分]|Chapter\s+\d+|[1-9]\d?(?:\.\d+)*[\s、.])")


def _norm_line(line: str) -> str:
    return re.sub(r"\s+", "", line or "")


def _split_paragraphs(text: str) -> list[str]:
    return [p.strip() for p in re.split(r"\n\s*\n", text) if p.strip()]


def _clean_row(row: list) -> list[str]:
    return [re.sub(r"\s+", " ", str(c or "")).strip() for c in row]


class PdfPlumberExtractor(BaseExtractor):
    extensions = (".pdf",)
    mime_types = ("application/pdf",)
    backend_name = "pdf-pdfplumber"

    def parse(self, path: Path) -> tuple[list[Block], dict]:
        try:
            import pdfplumber
        except ImportError as exc:
            raise MissingDependencyError(
                "缺少 pdfplumber，请执行 pip install pdfplumber（或改用 pdf_backend=pypdf）", str(path)
            ) from exc

        blocks: list[Block] = []
        try:
            with pdfplumber.open(str(path)) as pdf:
                page_count = len(pdf.pages)
                for page_no, page in enumerate(pdf.pages, start=1):
                    table_lines: set[str] = set()
                    for table in page.extract_tables() or []:
                        rows = [_clean_row(r) for r in table if r and any(c for c in r)]
                        if not rows:
                            continue
                        for r in rows:
                            for cell in r:
                                if cell:
                                    table_lines.add(_norm_line(cell))
                        blocks.append(Block(
                            type=BlockType.TABLE, rows=rows, header=rows[0], page=page_no,
                            meta={"row_count": len(rows), "col_count": len(rows[0])},
                        ))

                    text = page.extract_text() or ""
                    # 去掉与表格单元格完全重合的行，避免正文与表格重复
                    lines = [ln for ln in text.splitlines() if _norm_line(ln) not in table_lines]
                    cleaned = "\n".join(lines)
                    for para in _split_paragraphs(cleaned):
                        # 单段落过长时按定长切分为独立块，利于后续分块与检索
                        for seg in self._split_long_paragraph(para):
                            lvl = self._guess_heading_level(seg)
                            btype = BlockType.HEADING if lvl else BlockType.PARAGRAPH
                            blocks.append(Block(type=btype, text=seg, level=lvl, page=page_no))
                info = pdf.metadata or {}
        except Exception as exc:
            raise CorruptedDocumentError(f"PDF 解析失败：{exc}", str(path)) from exc

        extra = {
            "title": str(info.get("Title") or "").strip() or self._first_title(blocks, path),
            "author": str(info.get("Author") or "").strip(),
            "created_at": str(info.get("CreationDate") or ""),
            "modified_at": str(info.get("ModDate") or ""),
            "page_count": page_count,
            "warnings": [] if text_present(blocks) else ["PDF 未提取到可检索文本，可能为扫描件，需要 OCR 处理"],
        }
        return blocks, extra

    @staticmethod
    def _guess_heading_level(text: str) -> int | None:
        first_line = text.splitlines()[0].strip() if text else ""
        if not first_line or len(first_line) > 60:
            return None
        return 1 if CHAPTER_RE.match(first_line) and len(first_line) <= 40 else None

    @staticmethod
    def _split_long_paragraph(para: str, max_chars: int = 1200) -> list[str]:
        if len(para) <= max_chars:
            return [para]
        return [para[i:i + max_chars] for i in range(0, len(para), max_chars)]

    @staticmethod
    def _first_title(blocks: list[Block], path: Path) -> str:
        for b in blocks[:20]:
            if b.type == BlockType.HEADING:
                return b.text
        return path.stem


class PypdfExtractor(BaseExtractor):
    extensions = (".pdf",)
    mime_types = ("application/pdf",)
    backend_name = "pdf-pypdf"

    def parse(self, path: Path) -> tuple[list[Block], dict]:
        try:
            from pypdf import PdfReader
        except ImportError as exc:
            raise MissingDependencyError(
                "缺少 pypdf，请执行 pip install pypdf", str(path)
            ) from exc

        blocks: list[Block] = []
        try:
            reader = PdfReader(str(path))
            page_count = len(reader.pages)
            for page_no, page in enumerate(reader.pages, start=1):
                text = page.extract_text() or ""
                for para in _split_paragraphs(text):
                    first = para.splitlines()[0].strip()
                    lvl = 1 if (CHAPTER_RE.match(first) and len(first) <= 40) else None
                    blocks.append(Block(
                        type=BlockType.HEADING if lvl else BlockType.PARAGRAPH,
                        text=para, level=lvl, page=page_no,
                    ))
            info = reader.metadata or {}
        except Exception as exc:
            raise CorruptedDocumentError(f"PDF 解析失败：{exc}", str(path)) from exc

        extra = {
            "title": str(info.get("/Title") or "").strip() or PdfPlumberExtractor._first_title(blocks, path),
            "author": str(info.get("/Author") or "").strip(),
            "created_at": str(info.get("/CreationDate") or ""),
            "modified_at": str(info.get("/ModDate") or ""),
            "page_count": page_count,
            "warnings": [] if text_present(blocks) else ["PDF 未提取到可检索文本，可能为扫描件，需要 OCR 处理"],
        }
        return blocks, extra


def text_present(blocks: list[Block]) -> bool:
    return any(b.plain_text().strip() for b in blocks)
