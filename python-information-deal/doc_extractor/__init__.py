"""doc_extractor：DOCX / PDF / Markdown 统一结构化提取框架。"""
from __future__ import annotations

from .config import PipelineConfig, load_config
from .errors import (
    ConfigError,
    CorruptedDocumentError,
    ExtractorError,
    MissingDependencyError,
    UnsupportedFormatError,
)
from .models import BatchResult, Block, BlockType, Chunk, DocumentMeta, DocumentStats, ExtractedDocument
from .pipeline import DocumentPipeline, extract_directory, extract_file

__version__ = "1.0.0"
__all__ = [
    "__version__",
    "PipelineConfig", "load_config",
    "DocumentPipeline", "extract_file", "extract_directory",
    "BatchResult", "ExtractedDocument", "DocumentMeta", "DocumentStats",
    "Block", "BlockType", "Chunk",
    "ExtractorError", "UnsupportedFormatError", "MissingDependencyError",
    "CorruptedDocumentError", "ConfigError",
]
