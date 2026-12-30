"""文本清洗：空白规范化、重复页眉页脚过滤、空块剔除。"""
from __future__ import annotations

import re
from collections import defaultdict

from ..config import PipelineConfig
from ..models import Block, BlockType

ZERO_WIDTH = re.compile(r"[\u200b-\u200f\ufeff\u00ad]")
MULTI_SPACE = re.compile(r"[ \t\u3000]{2,}")
MULTI_NEWLINE = re.compile(r"\n{3,}")


def normalize_text(text: str, preserve_newlines: bool = True) -> str:
    text = ZERO_WIDTH.sub("", text or "")
    text = text.replace("\r\n", "\n").replace("\r", "\n")
    lines = [MULTI_SPACE.sub(" ", ln).strip() for ln in text.split("\n")]
    if preserve_newlines:
        return MULTI_NEWLINE.sub("\n\n", "\n".join(lines)).strip()
    return " ".join(ln for ln in lines if ln).strip()


def remove_repeated_headers(blocks: list[Block], min_pages: int = 3, max_chars: int = 60) -> list[Block]:
    """过滤 PDF 中跨多页重复出现的短文本（页眉/页脚）。

    仅针对带页码的段落块；表格与标题不参与判断，避免误删正文结构。
    """
    occurrences: dict[str, set[int]] = defaultdict(set)
    for b in blocks:
        if b.type == BlockType.PARAGRAPH and b.page is not None:
            key = re.sub(r"\s+", "", b.text)
            if 0 < len(key) <= max_chars and not key.isdigit():
                occurrences[key].add(b.page)
    repeated = {k for k, pages in occurrences.items() if len(pages) >= min_pages}
    if not repeated:
        return blocks
    return [
        b for b in blocks
        if not (b.type == BlockType.PARAGRAPH and b.page is not None
                and re.sub(r"\s+", "", b.text) in repeated)
    ]


def clean_blocks(blocks: list[Block], config: PipelineConfig) -> list[Block]:
    if config.remove_repeated_headers:
        blocks = remove_repeated_headers(blocks)
    result: list[Block] = []
    for b in blocks:
        if b.type == BlockType.TABLE:
            b.rows = [[normalize_text(c, False) for c in row] for row in b.rows]
            b.header = [normalize_text(c, False) for c in b.header]
            if not any(any(cell for cell in row) for row in b.rows):
                continue
        else:
            b.text = normalize_text(b.text, preserve_newlines=(b.type != BlockType.LIST_ITEM))
            if b.type not in (BlockType.IMAGE, BlockType.PAGE_BREAK, BlockType.HR) and not b.text:
                continue
        result.append(b)
    for idx, b in enumerate(result, start=1):
        b.id = f"b{idx:04d}"
    return result
