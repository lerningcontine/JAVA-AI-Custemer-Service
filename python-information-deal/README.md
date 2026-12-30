# doc_extractor —— DOCX / PDF / Markdown 统一文档提取架构

面向 `AI-Customer-Service-Java` 项目的 Python 文档解析基础设施：将公司制度、产品资料、项目方案、技术文档（`.docx` / `.pdf` / `.md`）统一提取为**结构化中间表示（Block IR）**，供智能客服知识库、RAG 检索与 Java Spring Boot 后端消费。

---

## 一、架构分析

### 1.1 设计目标

| 关注点 | 方案 |
|---|---|
| 多格式差异 | 定义统一 Block IR，三种格式归一化为同类块序列，下游格式无关 |
| 依赖可用性 | 后端可插拔＋自动降级：DOCX 支持 `python-docx` → 纯标准库 OOXML；PDF 支持 `pdfplumber` → `pypdf`；Markdown 零依赖 |
| 批量稳定性 | 单文件失败隔离，保留错误码与上下文，不中断整批；幂等输出＋manifest 汇总 |
| 检索友好 | 按标题层级继承上下文生成语义分块（Chunk），自带 `heading_path` 与 `block_ids` |
| 跨语言消费 | JSON Schema 稳定版本化（`schema_version: 1.0`），Java 侧可直接反序列化 |

### 1.2 分层架构

```mermaid
flowchart TB
    subgraph INPUT["输入层"]
        D[".docx"] & P[".pdf"] & M[".md / .markdown"]
    end
    subgraph EXTRACT["提取层 extractors/"]
        DX["DocxExtractor<br/>python-docx"]
        DXF["DocxXmlExtractor<br/>OOXML 标准库兜底"]
        PP["PdfPlumberExtractor<br/>文本 + 表格"]
        PY["PypdfExtractor<br/>文本兜底"]
        MD["MarkdownExtractor<br/>front matter / GFM"]
    end
    subgraph CORE["核心层 core/ + models.py"]
        REG["ExtractorRegistry<br/>扩展名路由与降级"]
        IR["统一 Block IR<br/>DocumentMeta + Block"]
    end
    subgraph PROC["加工层 processors/"]
        CL["cleaner<br/>空白规范化 / 页眉页脚过滤"]
        CH["chunker<br/>语义分块 / 标题路径"]
    end
    subgraph PIPE["编排层 pipeline.py"]
        SCAN["目录扫描 include/exclude"] --> EX["提取"] --> CL --> CH --> ST["统计"]
    end
    subgraph OUT["输出层 writers/"]
        J["*.json"] & MK["*.md"] & T["*.txt"] & MF["manifest.json"]
    end
    INPUT --> REG --> EXTRACT --> IR --> PIPE --> OUT
```

### 1.3 目录结构

```
python-information-deal/
├── doc_extractor/
│   ├── __init__.py          # 包入口与便捷 API
│   ├── cli.py               # 命令行：extract / info
│   ├── config.py            # 配置加载（JSON + 环境变量）
│   ├── errors.py            # 错误码体系
│   ├── models.py            # 统一中间表示：DocumentMeta / Block / Chunk / BatchResult
│   ├── pipeline.py          # 扫描 → 提取 → 清洗 → 分块 → 统计 → 输出
│   ├── core/
│   │   ├── base.py          # BaseExtractor 抽象契约与文件指纹
│   │   └── registry.py      # 注册表、按扩展名路由、后端降级
│   ├── extractors/
│   │   ├── docx.py          # python-docx + OOXML 双后端
│   │   ├── pdf.py           # pdfplumber + pypdf 双后端
│   │   └── markdown.py      # 标准库 Markdown 解析器
│   ├── processors/
│   │   ├── cleaner.py       # 文本清洗、重复页眉页脚过滤
│   │   └── chunker.py       # 语义分块
│   └── writers/__init__.py  # JSON / Markdown / TXT / manifest 输出
├── config/default.json      # 默认配置
├── examples/sample.md       # 功能演示样例
├── tests/test_all.py        # 单元测试（7 个用例）
├── requirements.txt
├── pyproject.toml
└── demo-output/             # 真实文档提取样例产物
```

---

## 二、统一数据契约（JSON Schema v1.0）

```json
{
  "schema_version": "1.0",
  "meta": {
    "doc_id": "sha256 前 16 位",
    "source_path": "/abs/path/file.docx",
    "file_name": "file.docx",
    "file_type": "docx",
    "mime_type": "...",
    "size_bytes": 12345,
    "sha256": "...",
    "title": "...", "author": "...",
    "created_at": "...", "modified_at": "...",
    "page_count": 12, "language": "zh",
    "extractor": "docx-python-docx",
    "warnings": [], "extra": {}
  },
  "blocks": [
    {"id": "b0001", "type": "heading", "level": 1, "text": "第一章 总则", "page": null},
    {"id": "b0002", "type": "paragraph", "text": "..."},
    {"id": "b0003", "type": "table", "header": ["列1"], "rows": [["列1"], ["值"]], "meta": {"row_count": 2}}
  ],
  "chunks": [
    {"id": "c0001", "text": "...", "block_ids": ["b0001", "b0002"],
     "heading_path": ["第一章 总则"], "char_count": 321}
  ],
  "stats": {"block_count": 3, "heading_count": 1, "table_count": 1,
            "char_count": 500, "chunk_count": 1, "elapsed_ms": 12}
}
```

**Block 类型枚举**：`heading` / `paragraph` / `table` / `list_item` / `code` / `quote` / `image` / `page_break` / `hr`

---

## 三、快速开始

### 3.1 安装依赖

```bash
cd python-information-deal
pip install -r requirements.txt
```

> 无网络或无法安装时：DOCX 会自动降级为纯标准库 OOXML 解析，Markdown 始终零依赖；PDF 至少需要 `pdfplumber` 或 `pypdf` 之一，否则注册表会给出明确提示。

### 3.2 命令行

```bash
# 查看支持格式与依赖状态
python3 -m doc_extractor.cli info

# 提取单份文档（输出 JSON + Markdown + TXT）
python3 -m doc_extractor.cli extract ../company-information/公司规章制度.docx -o ./out

# 批量提取目录（保留相对目录结构 + manifest.json）
python3 -m doc_extractor.cli extract ../company-information -o ./out --format json

# 强制零依赖 DOCX 后端 / 指定 PDF 后端 / 关闭分块
python3 -m doc_extractor.cli extract demo.docx --docx-backend ooxml --no-chunk
python3 -m doc_extractor.cli extract demo.pdf --pdf-backend pypdf
```

### 3.3 Python API

```python
from doc_extractor import extract_file, extract_directory, PipelineConfig

doc = extract_file("../company-information/内容安全大模型项目实施方案.docx")
print(doc.meta.title, doc.stats.table_count, len(doc.chunks))
for chunk in doc.chunks:
    print(chunk.id, chunk.heading_path, chunk.text[:100])

cfg = PipelineConfig(chunk_max_chars=1200, output_format="json")
result = extract_directory("../company-information", "./out", cfg)
print(result.to_dict())
```

### 3.4 配置

默认读取 `config/default.json`，可通过 `--config` 或环境变量 `DOC_EXTRACTOR_CONFIG` 指定：

| 配置项 | 默认 | 说明 |
|---|---|---|
| `include` / `exclude` | `*.docx,*.pdf,*.md` / `~$*,*.tmp` | 文件过滤（glob） |
| `recursive` | `true` | 递归子目录 |
| `clean_text` / `remove_repeated_headers` | `true` | 文本清洗与跨页页眉过滤（≥3 页重复短行） |
| `chunking` / `chunk_max_chars` / `chunk_overlap` | `true` / `900` / `100` | RAG 分块参数 |
| `pdf_backend` / `docx_backend` | `auto` | 后端选择或强制指定 |
| `output_format` | `all` | `all` / `json` / `markdown` / `txt` |
| `max_file_mb` | `100` | 单文件大小上限 |

---

## 四、扩展指南

新增格式（如 `.html` / `.xlsx`）只需继承 `BaseExtractor` 并注册：

```python
from doc_extractor.core.base import BaseExtractor
from doc_extractor.core.registry import default_registry
from doc_extractor.models import Block, BlockType

class HtmlExtractor(BaseExtractor):
    extensions = (".html", ".htm")
    backend_name = "html-stdlib"
    def parse(self, path):
        # 返回 (list[Block], dict)，dict 仅可包含 DocumentMeta 字段名
        return [Block(type=BlockType.PARAGRAPH, text="...")], {"title": "..."}

reg = default_registry().register(HtmlExtractor())
```

---

## 五、与 Java 智能客服知识库的衔接建议

1. **入库**：消费 `*.json` 的 `chunks` 数组，每个 chunk 作为一条知识记录（`id`、`text`、`heading_path`、`doc_id`、`block_ids`），向量化后写入 Milvus；保留 `block_ids` 可回溯到原文块与表格。
2. **表格处理**：`blocks[].type == "table"` 的 `plain_text()` 会转为管道分隔行，可直接进入索引；若需结构化问答，可按 `header + rows` 单独建表或生成问答对。
3. **增量更新**：以 `meta.sha256` 作为幂等键，文件内容变化才重新入库；`manifest.json` 提供批次清单与失败明细。
4. **扫描件**：PDF 若 `warnings` 含「未提取到可检索文本」，说明是图片扫描件，需接入 OCR（如 Tesseract / PaddleOCR）后再走同一 Block IR。

---

## 六、验证结果

- 单元测试：`python3 -m unittest discover -s tests -v` → **7/7 通过**（覆盖 Markdown 全结构、DOCX 双后端、PDF 双后端、批量失败隔离、清洗、分块、往返序列化）
- 真实批量（`../company-information`）：**14/14 docx 成功**，0 失败；`内容安全大模型项目实施方案.docx` 提取 261 块 / 36 张表 / 35 个语义分块，表格数与原文档一致
- 真实批量（`../project-informations`）：**9/9 成功**，0 失败
