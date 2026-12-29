"""配置加载与默认值。支持 JSON 配置文件与环境变量覆盖。"""
from __future__ import annotations

import json
import os
from dataclasses import asdict, dataclass, field
from pathlib import Path

from .errors import ConfigError

SCHEMA_VERSION = "1.0"


@dataclass
class PipelineConfig:
    recursive: bool = True
    include: list[str] = field(default_factory=lambda: ["*.docx", "*.pdf", "*.md"])
    exclude: list[str] = field(default_factory=lambda: ["~$*", "*.tmp"])
    clean_text: bool = True
    remove_repeated_headers: bool = True
    chunking: bool = True
    chunk_max_chars: int = 900
    chunk_overlap: int = 100
    pdf_backend: str = "auto"          # auto | pdfplumber | pypdf
    docx_backend: str = "auto"         # auto | python-docx | ooxml
    output_format: str = "all"         # all | json | markdown | txt
    output_dir: str = "extracted"
    write_manifest: bool = True
    encoding_fallback: str = "utf-8"
    max_file_mb: int = 100

    @classmethod
    def from_file(cls, path: str | Path) -> "PipelineConfig":
        p = Path(path)
        if not p.is_file():
            raise ConfigError(f"配置文件不存在：{p}", str(p))
        try:
            data = json.loads(p.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise ConfigError(f"配置文件解析失败：{exc}", str(p)) from exc
        known = {f for f in cls.__dataclass_fields__}
        unknown = set(data) - known
        if unknown:
            raise ConfigError(f"未知配置项：{', '.join(sorted(unknown))}", str(p))
        return cls(**data)

    def to_dict(self) -> dict:
        return asdict(self)


DEFAULT_CONFIG_PATH = Path(__file__).resolve().parent.parent / "config" / "default.json"


def load_config(path: str | Path | None = None) -> PipelineConfig:
    if path:
        return PipelineConfig.from_file(path)
    env_path = os.getenv("DOC_EXTRACTOR_CONFIG")
    if env_path:
        return PipelineConfig.from_file(env_path)
    if DEFAULT_CONFIG_PATH.is_file():
        return PipelineConfig.from_file(DEFAULT_CONFIG_PATH)
    return PipelineConfig()
