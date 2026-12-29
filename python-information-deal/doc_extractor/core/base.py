"""提取器抽象基类与公共能力。"""
from __future__ import annotations

import hashlib
import mimetypes
from abc import ABC, abstractmethod
from pathlib import Path

from ..errors import UnsupportedFormatError
from ..models import Block, BlockType, DocumentMeta


class BaseExtractor(ABC):
    """所有格式提取器的统一契约。

    子类只需实现 `parse()` 返回 Block 列表与可选元数据；
    文件指纹、大小、扩展名校验等公共逻辑由基类完成。
    """

    extensions: tuple[str, ...] = ()
    mime_types: tuple[str, ...] = ()
    backend_name: str = "base"

    def supports(self, path: str | Path) -> bool:
        ext = Path(path).suffix.lower()
        return ext in self.extensions

    @abstractmethod
    def parse(self, path: Path) -> tuple[list[Block], dict]:
        """解析文件内容，返回 (blocks, extra_meta)。"""

    def extract(self, path: str | Path, doc_id: str | None = None) -> tuple[DocumentMeta, list[Block]]:
        p = Path(path).expanduser().resolve()
        if not p.is_file():
            raise UnsupportedFormatError(f"文件不存在：{p}", str(p))
        if not self.supports(p):
            raise UnsupportedFormatError(
                f"{self.__class__.__name__} 不支持 {p.suffix}，支持：{self.extensions}", str(p)
            )
        raw = p.read_bytes()
        sha256 = hashlib.sha256(raw).hexdigest()
        blocks, extra = self.parse(p)
        for idx, block in enumerate(blocks, start=1):
            block.id = f"b{idx:04d}"
        mime = mimetypes.guess_type(p.name)[0] or ""
        stat = p.stat()
        meta = DocumentMeta(
            doc_id=doc_id or sha256[:16],
            source_path=str(p),
            file_name=p.name,
            file_type=p.suffix.lower().lstrip("."),
            size_bytes=stat.st_size,
            sha256=sha256,
            mime_type=mime,
            extractor=self.backend_name,
            **extra,
        )
        return meta, blocks


def make_block(block_type: BlockType, text: str = "", **kwargs) -> Block:
    return Block(type=block_type, text=text, **kwargs)
