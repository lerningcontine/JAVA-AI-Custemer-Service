"""DOCX 提取器：优先 python-docx，缺失时自动降级为纯标准库 OOXML 解析。"""
from __future__ import annotations

import re
import zipfile
from pathlib import Path
from xml.etree import ElementTree as ET

from ..core.base import BaseExtractor
from ..errors import CorruptedDocumentError, MissingDependencyError
from ..models import Block, BlockType

W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
A_NS = "http://schemas.openxmlformats.org/drawingml/2006/main"
CP_NS = "http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
DC_NS = "http://purl.org/dc/elements/1.1/"
DCTERMS_NS = "http://purl.org/dc/terms/"

HEADING_RE = re.compile(r"(?:heading|标题)\s*([1-6])", re.I)


def heading_level(style_name: str | None) -> int | None:
    if not style_name:
        return None
    m = HEADING_RE.search(style_name)
    return int(m.group(1)) if m else None


def clean_cell_text(text: str) -> str:
    return " ".join(text.split())


class DocxExtractor(BaseExtractor):
    extensions = (".docx",)
    mime_types = ("application/vnd.openxmlformats-officedocument.wordprocessingml.document",)
    backend_name = "docx-python-docx"

    def parse(self, path: Path) -> tuple[list[Block], dict]:
        try:
            import docx
            from docx.document import Document as _Document
            from docx.oxml.ns import qn
            from docx.table import Table
            from docx.text.paragraph import Paragraph
        except ImportError as exc:
            raise MissingDependencyError(
                "缺少 python-docx，请执行 pip install python-docx（或使用 docx_backend=ooxml 零依赖模式）",
                str(path),
            ) from exc

        try:
            document = docx.Document(str(path))
        except Exception as exc:
            raise CorruptedDocumentError(f"DOCX 解析失败：{exc}", str(path)) from exc

        blocks: list[Block] = []
        body = document.element.body
        for child in body.iterchildren():
            if child.tag == qn("w:p"):
                para = Paragraph(child, document)
                text = para.text.strip()
                has_image = bool(child.findall(f".//{qn('a:blip')}") or child.findall(f".//{qn('w:pict')}"))
                if has_image:
                    blips = child.findall(f".//{qn('a:blip')}")
                    rel_ids = [b.get(qn("r:embed")) for b in blips if b.get(qn("r:embed"))]
                    srcs = [document.part.related_parts[rid].partname for rid in rel_ids if rid in document.part.related_parts]
                    blocks.append(Block(type=BlockType.IMAGE, text=text, alt=text or None,
                                        src=", ".join(str(s) for s in srcs) or None,
                                        meta={"embedded": True}))
                if text:
                    lvl = heading_level(para.style.name if para.style else None)
                    btype = BlockType.HEADING if lvl else BlockType.PARAGRAPH
                    blocks.append(Block(type=btype, text=text, level=lvl,
                                        meta={"style": para.style.name if para.style else ""}))
            elif child.tag == qn("w:tbl"):
                table = Table(child, document)
                rows = [[clean_cell_text(cell.text) for cell in row.cells] for row in table.rows]
                rows = [r for r in rows if any(r)]
                if rows:
                    blocks.append(Block(type=BlockType.TABLE, rows=rows, header=rows[0],
                                        meta={"row_count": len(rows), "col_count": len(rows[0])}))

        cp = document.core_properties
        title = (cp.title or "").strip()
        if not title:
            first_heading = next((b.text for b in blocks if b.type == BlockType.HEADING), "")
            title = first_heading or path.stem
        extra = {
            "title": title,
            "author": (cp.author or "").strip(),
            "created_at": str(cp.created) if cp.created else "",
            "modified_at": str(cp.modified) if cp.modified else "",
        }
        return blocks, extra


class DocxXmlExtractor(BaseExtractor):
    """零依赖兜底：直接解析 OOXML（zip + ElementTree），保留段落与表格顺序。"""

    extensions = (".docx",)
    mime_types = DocxExtractor.mime_types
    backend_name = "docx-ooxml-stdlib"

    def parse(self, path: Path) -> tuple[list[Block], dict]:
        try:
            with zipfile.ZipFile(path) as zf:
                xml_bytes = zf.read("word/document.xml")
                core_bytes = zf.read("docProps/core.xml") if "docProps/core.xml" in zf.namelist() else None
        except (zipfile.BadZipFile, KeyError, OSError) as exc:
            raise CorruptedDocumentError(f"DOCX 结构损坏：{exc}", str(path)) from exc

        root = ET.fromstring(xml_bytes)
        body = root.find(f"{{{W_NS}}}body")
        if body is None:
            raise CorruptedDocumentError("缺少 w:body 节点", str(path))

        blocks: list[Block] = []
        for child in body:
            if child.tag == f"{{{W_NS}}}p":
                text = self._extract_paragraph_text(child)
                if not text:
                    continue
                style = child.find(f".//{{{W_NS}}}pStyle")
                style_val = style.get(f"{{{W_NS}}}val") if style is not None else ""
                lvl = heading_level(style_val)
                if child.findall(f".//{{{A_NS}}}blip"):
                    blocks.append(Block(type=BlockType.IMAGE, text=text, alt=text or None, meta={"embedded": True}))
                btype = BlockType.HEADING if lvl else BlockType.PARAGRAPH
                blocks.append(Block(type=btype, text=text, level=lvl, meta={"style": style_val}))
            elif child.tag == f"{{{W_NS}}}tbl":
                rows = []
                for tr in child.findall(f"{{{W_NS}}}tr"):
                    cells = []
                    for tc in tr.findall(f"{{{W_NS}}}tc"):
                        parts = [self._extract_paragraph_text(p) for p in tc.findall(f"{{{W_NS}}}p")]
                        cells.append(clean_cell_text(" ".join(p for p in parts if p)))
                    if any(cells):
                        rows.append(cells)
                if rows:
                    blocks.append(Block(type=BlockType.TABLE, rows=rows, header=rows[0],
                                        meta={"row_count": len(rows), "col_count": len(rows[0])}))

        extra: dict = {"title": "", "author": "", "created_at": "", "modified_at": ""}
        if core_bytes:
            core = ET.fromstring(core_bytes)
            def tag(ns, name):
                el = core.find(f"{{{ns}}}{name}")
                return (el.text or "").strip() if el is not None else ""
            extra["title"] = tag(DC_NS, "title")
            extra["author"] = tag(DC_NS, "creator")
            extra["created_at"] = tag(DCTERMS_NS, "created")
            extra["modified_at"] = tag(DCTERMS_NS, "modified")
        if not extra["title"]:
            extra["title"] = next((b.text for b in blocks if b.type == BlockType.HEADING), path.stem)
        return blocks, extra

    @staticmethod
    def _extract_paragraph_text(p: ET.Element) -> str:
        out = []
        for node in p.iter():
            if node.tag == f"{{{W_NS}}}t" and node.text:
                out.append(node.text)
            elif node.tag == f"{{{W_NS}}}tab":
                out.append("\t")
            elif node.tag in (f"{{{W_NS}}}br", f"{{{W_NS}}}cr"):
                out.append("\n")
        return "".join(out).strip()
