"""提取器注册表：按文件扩展名路由到对应后端。"""
from __future__ import annotations

from pathlib import Path

from ..errors import UnsupportedFormatError
from .base import BaseExtractor


class ExtractorRegistry:
    def __init__(self):
        self._extractors: list[BaseExtractor] = []

    def register(self, extractor: BaseExtractor) -> "ExtractorRegistry":
        self._extractors.append(extractor)
        return self

    def get(self, path: str | Path) -> BaseExtractor:
        for ext in self._extractors:
            if ext.supports(path):
                return ext
        raise UnsupportedFormatError(
            f"不支持的文件类型：{Path(path).suffix or '(无扩展名)'}，已注册：{self.supported_extensions}",
            str(path),
        )

    @property
    def supported_extensions(self) -> list[str]:
        return sorted({e for x in self._extractors for e in x.extensions})

    def list_extractors(self) -> list[BaseExtractor]:
        return list(self._extractors)


def default_registry(docx_backend: str = "auto", pdf_backend: str = "auto") -> ExtractorRegistry:
    """按依赖可用性构建默认注册表，带后端降级。"""
    from ..extractors.docx import DocxExtractor, DocxXmlExtractor
    from ..extractors.markdown import MarkdownExtractor
    from ..extractors.pdf import PdfPlumberExtractor, PypdfExtractor

    registry = ExtractorRegistry()
    if docx_backend == "ooxml":
        registry.register(DocxXmlExtractor())
    elif docx_backend == "python-docx":
        registry.register(DocxExtractor())
    else:
        try:
            import docx  # noqa: F401
        except ImportError:
            registry.register(DocxXmlExtractor())
        else:
            registry.register(DocxExtractor())

    if pdf_backend == "pypdf":
        registry.register(PypdfExtractor())
    elif pdf_backend == "pdfplumber":
        registry.register(PdfPlumberExtractor())
    else:
        try:
            import pdfplumber  # noqa: F401
        except ImportError:
            try:
                import pypdf  # noqa: F401
            except ImportError:
                pass
            else:
                registry.register(PypdfExtractor())
        else:
            registry.register(PdfPlumberExtractor())

    registry.register(MarkdownExtractor())
    return registry
