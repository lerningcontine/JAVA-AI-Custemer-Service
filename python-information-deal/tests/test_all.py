"""统一测试套件：python -m unittest discover -s tests -v"""
from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from doc_extractor import (  # noqa: E402
    BlockType, DocumentPipeline, ExtractedDocument, PipelineConfig,
    extract_directory, extract_file,
)
from doc_extractor.core.registry import default_registry  # noqa: E402
from doc_extractor.processors import build_chunks, clean_blocks  # noqa: E402


def make_pdf_with_text(text: str) -> bytes:
    """构造含单行文本的最小合法 PDF，用于无外部生成器的测试。"""
    escaped = text.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
    content = f"BT /F1 12 Tf 50 750 Td ({escaped}) Tj ET".encode("latin-1")
    objs = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
        b"/Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>",
        b"<< /Length " + str(len(content)).encode() + b" >>\nstream\n" + content + b"\nendstream",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    ]
    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, obj in enumerate(objs, 1):
        offsets.append(len(out))
        out += f"{i} 0 obj\n".encode() + obj + b"\nendobj\n"
    xref = len(out)
    out += f"xref\n0 {len(objs) + 1}\n".encode()
    out += b"0000000000 65535 f \n"
    for off in offsets:
        out += f"{off:010d} 00000 n \n".encode()
    out += (f"trailer\n<< /Size {len(objs) + 1} /Root 1 0 R >>\n"
            f"startxref\n{xref}\n%%EOF\n").encode()
    return bytes(out)


class TestMarkdownExtractor(unittest.TestCase):
    def test_full_structure(self):
        doc = extract_file(ROOT / "examples" / "sample.md")
        types = [b.type for b in doc.blocks]
        self.assertEqual(doc.meta.title, "内容安全大模型接口说明")
        self.assertEqual(doc.meta.author, "产品研发部")
        self.assertEqual(doc.meta.extra["tags"], ["内容安全", "接口", "示例"])
        self.assertIn(BlockType.HEADING, types)
        self.assertIn(BlockType.TABLE, types)
        self.assertIn(BlockType.CODE, types)
        self.assertIn(BlockType.LIST_ITEM, types)
        self.assertIn(BlockType.QUOTE, types)
        self.assertIn(BlockType.IMAGE, types)
        self.assertIn(BlockType.HR, types)
        code = next(b for b in doc.blocks if b.type == BlockType.CODE)
        self.assertEqual(code.language, "java")
        table = next(b for b in doc.blocks if b.type == BlockType.TABLE)
        self.assertEqual(table.header, ["参数", "类型", "必填", "说明"])
        self.assertGreater(doc.stats.table_count, 0)
        self.assertGreater(doc.stats.chunk_count, 0)
        self.assertTrue(any("审核接口" in p for c in doc.chunks for p in c.heading_path))

    def test_roundtrip_dict_and_markdown(self):
        doc = extract_file(ROOT / "examples" / "sample.md")
        restored = ExtractedDocument.from_dict(json.loads(json.dumps(doc.to_dict())))
        self.assertEqual(len(restored.blocks), len(doc.blocks))
        self.assertIn("| 参数 | 类型 |", doc.to_markdown())


class TestDocxExtractor(unittest.TestCase):
    def test_docx_and_ooxml_backends(self):
        import docx
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "demo.docx"
            d = docx.Document()
            d.core_properties.title = "测试文档"
            d.add_heading("第一章 总则", level=1)
            d.add_paragraph("这是一段用于验证提取结果的正文。")
            t = d.add_table(rows=2, cols=2)
            t.cell(0, 0).text = "字段"
            t.cell(0, 1).text = "说明"
            t.cell(1, 0).text = "名称"
            t.cell(1, 1).text = "示例"
            d.save(str(p))

            expected = {"python-docx": "docx-python-docx", "ooxml": "docx-ooxml-stdlib"}
            for backend in ("python-docx", "ooxml"):
                cfg = PipelineConfig(docx_backend=backend)
                doc = extract_file(p, cfg)
                self.assertEqual(doc.meta.title, "测试文档")
                self.assertEqual(doc.meta.extractor, expected[backend])
                self.assertTrue(any(b.type == BlockType.HEADING and b.text == "第一章 总则" for b in doc.blocks))
                self.assertTrue(any(b.type == BlockType.PARAGRAPH and "正文" in b.text for b in doc.blocks))
                self.assertEqual(doc.stats.table_count, 1)
                table = next(b for b in doc.blocks if b.type == BlockType.TABLE)
                self.assertEqual(table.header, ["字段", "说明"])


class TestPdfExtractor(unittest.TestCase):
    def test_pdf_backends(self):
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "demo.pdf"
            p.write_bytes(make_pdf_with_text("Chapter 1 Content Safety Overview"))
            for backend in ("pdfplumber", "pypdf"):
                doc = extract_file(p, PipelineConfig(pdf_backend=backend))
                self.assertEqual(doc.meta.page_count, 1)
                self.assertIn("Content Safety", doc.to_text())
                self.assertGreater(doc.stats.block_count, 0)


class TestPipelineAndChunker(unittest.TestCase):
    def test_batch_isolation_and_outputs(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "docs"
            out = Path(td) / "out"
            root.mkdir()
            (root / "a.md").write_text("# 标题A\n\n正文一段。\n", encoding="utf-8")
            (root / "b.docx").write_bytes(b"not a valid docx")
            (root / "c.pdf").write_bytes(make_pdf_with_text("Chapter 2 Batch Test"))
            (root / "skip.tmp").write_text("ignore", encoding="utf-8")

            result = extract_directory(root, out)
            self.assertEqual(result.total_files, 3)
            self.assertEqual(result.success_count, 2)
            self.assertEqual(result.failure_count, 1)
            self.assertEqual(result.failed[0]["code"], "CORRUPTED_DOCUMENT")
            self.assertTrue((out / "a.json").is_file())
            self.assertTrue((out / "a.md").is_file())
            self.assertTrue((out / "a.txt").is_file())
            self.assertTrue((out / "c.json").is_file())
            manifest = json.loads((out / "manifest.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["success_count"], 2)

    def test_registry_and_chunk_overlap(self):
        reg = default_registry()
        self.assertIn(".docx", reg.supported_extensions)
        self.assertIn(".pdf", reg.supported_extensions)
        self.assertIn(".md", reg.supported_extensions)
        from doc_extractor.models import Block
        many = [Block(type=BlockType.HEADING, level=1, text="总章", id="b1")] + [
            Block(type=BlockType.PARAGRAPH, text="段落内容" * 60, id=f"b{i}") for i in range(2, 12)
        ]
        chunks = build_chunks(many, max_chars=500, overlap=50)
        self.assertGreater(len(chunks), 1)
        self.assertEqual(chunks[0].heading_path, ["总章"])

    def test_cleaner(self):
        from doc_extractor.models import Block
        cfg = PipelineConfig()
        blocks = [
            Block(type=BlockType.PARAGRAPH, text="  重复页眉  ", page=1),
            Block(type=BlockType.PARAGRAPH, text="  重复页眉  ", page=2),
            Block(type=BlockType.PARAGRAPH, text="  重复页眉  ", page=3),
            Block(type=BlockType.PARAGRAPH, text="  正文  \n\n\n  内容  ", page=1),
        ]
        cleaned = clean_blocks(blocks, cfg)
        self.assertEqual(len(cleaned), 1)
        self.assertEqual(cleaned[0].text, "正文\n\n内容")
        self.assertEqual(cleaned[0].id, "b0001")


if __name__ == "__main__":
    unittest.main()
