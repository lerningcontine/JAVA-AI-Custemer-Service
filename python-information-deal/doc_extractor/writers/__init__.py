"""输出器：JSON / Markdown / TXT / 批次清单。"""
from __future__ import annotations

import json
from pathlib import Path

from ..models import BatchResult, ExtractedDocument

FORMAT_SUFFIX = {"json": ".json", "markdown": ".md", "txt": ".txt"}


def write_document(doc: ExtractedDocument, output_dir: str | Path, formats: list[str] | str) -> list[Path]:
    out = Path(output_dir).expanduser().resolve()
    out.mkdir(parents=True, exist_ok=True)
    if isinstance(formats, str):
        formats = ["json", "markdown", "txt"] if formats == "all" else [formats]
    stem = Path(doc.meta.source_path).stem
    written: list[Path] = []
    for fmt in formats:
        if fmt not in FORMAT_SUFFIX:
            continue
        target = out / (stem + FORMAT_SUFFIX[fmt])
        if fmt == "json":
            content = json.dumps(doc.to_dict(), ensure_ascii=False, indent=2)
        elif fmt == "markdown":
            content = doc.to_markdown()
        else:
            content = doc.to_text()
        target.write_text(content, encoding="utf-8")
        written.append(target)
    return written


def write_manifest(result: BatchResult, output_dir: str | Path) -> Path:
    out = Path(output_dir).expanduser().resolve()
    out.mkdir(parents=True, exist_ok=True)
    target = out / "manifest.json"
    target.write_text(json.dumps(result.to_dict(), ensure_ascii=False, indent=2), encoding="utf-8")
    return target


__all__ = ["FORMAT_SUFFIX", "write_document", "write_manifest"]
