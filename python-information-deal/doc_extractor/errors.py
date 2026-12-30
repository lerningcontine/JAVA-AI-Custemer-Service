"""统一异常体系，便于上层（如 Java 服务）按错误码处理。"""
from __future__ import annotations


class ExtractorError(Exception):
    """提取过程基础异常。"""

    code = "EXTRACTOR_ERROR"

    def __init__(self, message: str, file_path: str | None = None, **context):
        super().__init__(message)
        self.file_path = file_path
        self.context = context

    def to_dict(self) -> dict:
        return {
            "code": self.code,
            "message": str(self),
            "file_path": self.file_path,
            "context": self.context,
        }


class UnsupportedFormatError(ExtractorError):
    code = "UNSUPPORTED_FORMAT"


class MissingDependencyError(ExtractorError):
    code = "MISSING_DEPENDENCY"


class CorruptedDocumentError(ExtractorError):
    code = "CORRUPTED_DOCUMENT"


class ConfigError(ExtractorError):
    code = "CONFIG_ERROR"


class ExtractionWarning(UserWarning):
    """非致命问题（如字体缺失、某页无文本），记录到文档元数据中。"""
