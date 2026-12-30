"""语义分块：沿标题层级继承上下文，按长度切分，供知识库 / RAG 索引使用。"""
from __future__ import annotations

from ..models import Block, BlockType, Chunk


def build_chunks(blocks: list[Block], max_chars: int = 900, overlap: int = 100) -> list[Chunk]:
    """把 Block 序列组织为带标题路径的检索块。

    策略：
    1. 遇到标题时更新 heading_path（按级别截断下层标题）；
    2. 累积块文本，超过 max_chars 时输出一个 chunk；
    3. 相邻 chunk 保留少量尾部重叠文本，减少跨块语义断裂。
    """
    chunks: list[Chunk] = []
    heading_path: list[str] = []
    buf_text: list[str] = []
    buf_ids: list[str] = []
    buf_path: list[str] = []
    tail = ""

    def flush():
        nonlocal buf_text, buf_ids, buf_path, tail
        if not buf_text:
            return
        text = tail + "\n".join(buf_text)
        text = text.strip()
        if not text:
            buf_text, buf_ids, buf_path = [], [], []
            return
        chunks.append(Chunk(
            id=f"c{len(chunks) + 1:04d}",
            text=text,
            block_ids=list(buf_ids),
            heading_path=list(buf_path),
            char_count=len(text),
        ))
        # 取末尾一小段作为下一块的重叠上下文
        tail = text[-overlap:] if overlap > 0 and len(text) > overlap else ""
        buf_text, buf_ids, buf_path = [], [], []

    for b in blocks:
        if b.type == BlockType.HEADING and b.level:
            level = max(1, min(6, b.level))
            heading_path = heading_path[:level - 1] + [b.text]
        content = b.plain_text().strip()
        if not content:
            continue
        if b.type == BlockType.HEADING:
            flush()
            tail = ""
            buf_text.append(f"## {b.text}")
            buf_ids.append(b.id)
            buf_path = list(heading_path)
            continue

        projected = len("\n".join(buf_text + [content])) + len(tail)
        if buf_text and projected > max_chars:
            flush()
        if not buf_text:
            buf_path = list(heading_path)
        buf_text.append(content)
        buf_ids.append(b.id)
        if len("\n".join(buf_text)) + len(tail) >= max_chars:
            flush()
    flush()
    return chunks
