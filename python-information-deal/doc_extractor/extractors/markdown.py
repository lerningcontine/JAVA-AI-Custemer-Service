"""Markdown 提取器：纯标准库实现，支持 front matter、标题、表格、代码块、列表、引用与图片。"""
from __future__ import annotations

import re
from pathlib import Path

from ..core.base import BaseExtractor
from ..errors import CorruptedDocumentError
from ..models import Block, BlockType

ATX_HEADING = re.compile(r"^(#{1,6})\s+(.+?)\s*#*\s*$")
SETEXT_UNDERLINE = re.compile(r"^(=+|-+)\s*$")
FENCE = re.compile(r"^\s*(`{3,}|~{3,})\s*([A-Za-z0-9_+#.-]*)\s*$")
TABLE_SEP = re.compile(r"^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)+\|?\s*$")
LIST_ITEM = re.compile(r"^(\s*)([-*+]|\d+[.)])\s+(.*)$")
QUOTE = re.compile(r"^\s*>\s?(.*)$")
IMAGE_ONLY = re.compile(r"^\s*!\[([^\]]*)\]\(([^)]+)\)\s*$")
HORIZONTAL = re.compile(r"^\s*(?:\*\s*){3,}$|^\s*(?:-\s*){3,}$")


def _split_table_row(line: str) -> list[str]:
    s = line.strip()
    if s.startswith("|"):
        s = s[1:]
    if s.endswith("|") and not s.endswith("\\|"):
        s = s[:-1]
    return [c.strip() for c in re.split(r"(?<!\\)\|", s)]


def _parse_front_matter(lines: list[str]) -> tuple[dict, list[str]]:
    if not lines or lines[0].strip() != "---":
        return {}, lines
    for i in range(1, len(lines)):
        if lines[i].strip() in ("---", "..."):
            meta: dict = {}
            for ln in lines[1:i]:
                m = re.match(r"^([A-Za-z0-9_\-\u4e00-\u9fa5]+)\s*:\s*(.*)$", ln.strip())
                if not m:
                    continue
                key, val = m.group(1), m.group(2).strip().strip('"').strip("'")
                if val.startswith("[") and val.endswith("]"):
                    meta[key] = [x.strip().strip('"').strip("'") for x in val[1:-1].split(",") if x.strip()]
                elif val:
                    meta[key] = val
            return meta, lines[i + 1:]
    return {}, lines


class MarkdownExtractor(BaseExtractor):
    extensions = (".md", ".markdown", ".mdown")
    mime_types = ("text/markdown", "text/x-markdown")
    backend_name = "markdown-stdlib"

    def parse(self, path: Path) -> tuple[list[Block], dict]:
        try:
            raw = path.read_text(encoding="utf-8-sig")
        except UnicodeDecodeError:
            try:
                from charset_normalizer import from_bytes
                best = from_bytes(path.read_bytes()).best()
                if best is None:
                    raise CorruptedDocumentError("无法识别文件编码", str(path))
                raw = str(best)
            except ImportError as exc:
                raise CorruptedDocumentError("Markdown 非 UTF-8 编码，请安装 charset_normalizer", str(path)) from exc
        except OSError as exc:
            raise CorruptedDocumentError(f"读取失败：{exc}", str(path)) from exc

        lines = raw.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        fm, lines = _parse_front_matter(lines)
        blocks: list[Block] = []
        paragraph: list[str] = []
        quote_buf: list[str] = []

        def flush_paragraph():
            if paragraph:
                text = "\n".join(paragraph).strip()
                if text:
                    blocks.append(Block(type=BlockType.PARAGRAPH, text=text))
                paragraph.clear()

        def flush_quote():
            if quote_buf:
                blocks.append(Block(type=BlockType.QUOTE, text="\n".join(quote_buf).strip()))
                quote_buf.clear()

        i = 0
        n = len(lines)
        while i < n:
            line = lines[i]
            stripped = line.strip()

            # 代码块
            fence = FENCE.match(line)
            if fence:
                flush_paragraph(); flush_quote()
                marker, lang = fence.group(1)[0], fence.group(2)
                close = re.compile(r"^\s*" + re.escape(marker) + r"{3,}\s*$")
                buf = []
                i += 1
                while i < n and not close.match(lines[i]):
                    buf.append(lines[i])
                    i += 1
                i += 1  # 跳过结束围栏
                blocks.append(Block(type=BlockType.CODE, text="\n".join(buf).strip("\n"), language=lang or None))
                continue

            if not stripped:
                flush_paragraph(); flush_quote()
                i += 1
                continue

            # 水平线
            if HORIZONTAL.match(line):
                flush_paragraph(); flush_quote()
                blocks.append(Block(type=BlockType.HR))
                i += 1
                continue

            # ATX 标题
            h = ATX_HEADING.match(stripped)
            if h:
                flush_paragraph(); flush_quote()
                blocks.append(Block(type=BlockType.HEADING, level=len(h.group(1)), text=h.group(2).strip()))
                i += 1
                continue

            # Setext 标题（上一行作为标题文本）
            if paragraph and len(paragraph) == 1 and SETEXT_UNDERLINE.match(stripped):
                lvl = 1 if stripped.startswith("=") else 2
                blocks.append(Block(type=BlockType.HEADING, level=lvl, text=paragraph.pop().strip()))
                i += 1
                continue

            # 表格（当前行含 | 且下一行为分隔行）
            if "|" in stripped and i + 1 < n and TABLE_SEP.match(lines[i + 1]):
                flush_paragraph(); flush_quote()
                header = _split_table_row(stripped)
                rows = [header]
                i += 2
                while i < n and "|" in lines[i] and lines[i].strip():
                    rows.append(_split_table_row(lines[i]))
                    i += 1
                blocks.append(Block(type=BlockType.TABLE, rows=rows, header=header,
                                    meta={"row_count": len(rows), "col_count": len(header)}))
                continue

            # 独立图片行
            img = IMAGE_ONLY.match(stripped)
            if img:
                flush_paragraph(); flush_quote()
                blocks.append(Block(type=BlockType.IMAGE, alt=img.group(1), src=img.group(2)))
                i += 1
                continue

            # 列表项
            li = LIST_ITEM.match(line)
            if li:
                flush_paragraph(); flush_quote()
                indent = len(li.group(1).expandtabs(2))
                level = indent // 2 + 1
                blocks.append(Block(type=BlockType.LIST_ITEM, level=level, text=li.group(3).strip()))
                i += 1
                continue

            # 引用
            q = QUOTE.match(line)
            if q:
                flush_paragraph()
                quote_buf.append(q.group(1))
                i += 1
                continue

            flush_quote()
            paragraph.append(line)
            i += 1

        flush_paragraph(); flush_quote()

        title = str(fm.get("title") or "").strip()
        if not title:
            title = next((b.text for b in blocks if b.type == BlockType.HEADING and b.level == 1), "")
        if not title:
            title = path.stem
        extra = {
            "title": title,
            "author": str(fm.get("author") or "").strip(),
            "created_at": str(fm.get("date") or fm.get("created_at") or ""),
            "modified_at": str(fm.get("updated") or fm.get("modified_at") or ""),
            "language": str(fm.get("language") or "zh"),
            "extra": fm,
        }
        return blocks, extra
