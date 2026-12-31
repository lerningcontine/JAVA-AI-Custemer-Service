#!/usr/bin/env python3
"""把 docs/diagrams.md 中的 Mermaid 图与 docs/overview.html 全景合成图渲染为 PNG/SVG。

依赖：Google Chrome（无头模式）、Pillow、mermaid.min.js（自动下载到临时目录）。
用法：python3 docs/render_diagrams.py
"""
from __future__ import annotations

import html
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request
from pathlib import Path

from PIL import Image, ImageChops

ROOT = Path(__file__).resolve().parent.parent
DIAGRAMS_MD = ROOT / "docs" / "diagrams.md"
OUT = ROOT / "docs" / "images"
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
MERMAID_URL = "https://cdn.jsdelivr.net/npm/mermaid@11.4.1/dist/mermaid.min.js"

NAMES = [
    "01-system-architecture",
    "02-login-jwt-sequence",
    "03-rbac-er",
    "04-permission-chain",
    "05-rag-chat-flow",
    "06-knowledge-model",
    "07-human-transfer-state",
    "08-websocket-sequence",
]

THEME_VARS = {
    "background": "#ffffff",
    "primaryColor": "#eef4ff",
    "primaryTextColor": "#16243c",
    "primaryBorderColor": "#4c7ef3",
    "lineColor": "#6b7f9e",
    "secondaryColor": "#e8f7f4",
    "secondaryBorderColor": "#18a999",
    "tertiaryColor": "#fff4e6",
    "tertiaryBorderColor": "#f59e0b",
    "noteBkgColor": "#fff8e1",
    "noteBorderColor": "#e0a800",
    "fontFamily": "'PingFang SC','Microsoft YaHei','Noto Sans CJK SC',sans-serif",
    "fontSize": "15px",
}

INIT_JS = (
    "mermaid.initialize({startOnLoad:true,securityLevel:'loose',"
    "theme:'base',themeVariables:" + __import__("json").dumps(THEME_VARS, ensure_ascii=False) + ","
    "flowchart:{nodeSpacing:36,rankSpacing:52,useMaxWidth:false,curve:'basis'},"
    "sequence:{diagramMarginX:36,diagramMarginY:18,actorMargin:48,messageMargin:38,useMaxWidth:false},"
    "er:{diagramPadding:24,layoutDirection:'TB',useMaxWidth:false},"
    "state:{diagramPadding:24,useMaxWidth:false}});"
)


def chrome(*args: str) -> str:
    cmd = [
        CHROME, "--headless=new", "--no-sandbox", "--disable-gpu",
        "--hide-scrollbars", "--disable-dev-shm-usage", "--virtual-time-budget=8000",
        *args,
    ]
    return subprocess.run(cmd, capture_output=True, text=True, check=True).stdout


def render_svg(code: str, mermaid_js: Path, tmp: Path) -> str:
    page = tmp / "diagram.html"
    page.write_text(
        "<!doctype html><html><head><meta charset='utf-8'>"
        f"<script src='file://{mermaid_js}'></script>"
        "<style>body{margin:0;background:#fff;} .mermaid{margin:0;padding:16px;}</style>"
        f"</head><body><pre class='mermaid'>{html.escape(code)}</pre>"
        f"<script>{INIT_JS}</script></body></html>",
        encoding="utf-8",
    )
    dom = chrome("--dump-dom", f"file://{page}")
    m = re.search(r"(<svg\b[^>]*>.*?</svg>)", dom, re.S)
    if not m:
        raise RuntimeError("Mermaid 未生成 SVG，请检查语法")
    svg = m.group(1)
    if "Syntax error" in svg or "Syntax Error" in svg:
        raise RuntimeError("Mermaid 语法错误: " + svg[:300])
    return svg


def svg_size(svg: str) -> tuple[int, int]:
    vb = re.search(r'viewBox="([\d.-]+) ([\d.-]+) ([\d.-]+) ([\d.-]+)"', svg)
    if vb:
        return int(float(vb.group(3))), int(float(vb.group(4)))
    m = re.search(r'width="([\d.]+)"[^>]*height="([\d.]+)"', svg)
    if m:
        return int(float(m.group(1))), int(float(m.group(2)))
    raise RuntimeError("SVG 缺少尺寸信息")


def render_png(svg: str, out_png: Path, tmp: Path) -> None:
    w, h = svg_size(svg)
    pad = 44
    page = tmp / "svg.html"
    page.write_text(
        "<!doctype html><html><head><meta charset='utf-8'>"
        f"<style>html,body{{margin:0;padding:0;background:#fff;}} svg{{display:block;width:{w}px;height:{h}px;}}</style>"
        f"</head><body>{svg}</body></html>",
        encoding="utf-8",
    )
    raw = tmp / "raw.png"
    chrome(
        f"--window-size={w + pad * 2},{h + pad * 2}",
        "--force-device-scale-factor=2",
        f"--screenshot={raw}",
        f"file://{page}",
    )
    im = Image.open(raw).convert("RGB")
    # 裁掉纯白边，再统一留 28px 留白（按 2x 缩放）
    bg = Image.new("RGB", im.size, (255, 255, 255))
    diff = ImageChops.difference(im, bg)
    box = diff.getbbox()
    if box:
        margin = 44
        box = (
            max(0, box[0] - margin), max(0, box[1] - margin),
            min(im.width, box[2] + margin), min(im.height, box[3] + margin),
        )
        im = im.crop(box)
    im.save(out_png, optimize=True)


def main() -> int:
    text = DIAGRAMS_MD.read_text(encoding="utf-8")
    blocks = list(re.finditer(r"```mermaid\n(.*?)\n```", text, re.S))
    if len(blocks) != len(NAMES):
        print(f"图数量不匹配：README={len(blocks)}，预设名称={len(NAMES)}", file=sys.stderr)
        return 1
    OUT.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="md-render-") as td:
        tmp = Path(td)
        mermaid_js = tmp / "mermaid.min.js"
        urllib.request.urlretrieve(MERMAID_URL, mermaid_js)
        for i, (m, name) in enumerate(zip(blocks, NAMES), 1):
            svg = render_svg(m.group(1).strip(), mermaid_js, tmp)
            (OUT / f"{name}.svg").write_text(svg, encoding="utf-8")
            render_png(svg, OUT / f"{name}.png", tmp)
            w, h = svg_size(svg)
            print(f"[{i}/{len(blocks)}] {name}.png ({w}x{h})")
    for src, name in [
        ("overview.html", "00-project-overview.png"),
        ("architecture.html", "10-architecture.png"),
        ("layered-architecture.html", "17-layered-architecture.png"),
        ("deployment.html", "16-deployment-architecture.png"),
        ("permission.html", "11-permission.png"),
        ("flow.html", "12-flow.png"),
        ("auth-sequence.html", "13-auth-sequence.png"),
        ("human.html", "14-human-transfer.png"),
        ("knowledge.html", "15-knowledge-model.png"),
    ]:
        render_html_page(ROOT / "docs" / src, OUT / name)
    return 0


def render_html_page(page: Path, dest: Path) -> None:
    """将手工设计的合成图 HTML 渲染为 2x 高清 PNG。"""
    if not page.exists():
        return
    with tempfile.TemporaryDirectory(prefix="md-page-") as td:
        raw = Path(td) / "raw.png"
        chrome(
            "--window-size=1600,1600", "--force-device-scale-factor=2",
            f"--screenshot={raw}", f"file://{page}",
        )
        im = Image.open(raw).convert("RGB")
        box = ImageChops.difference(im, Image.new("RGB", im.size, (255, 255, 255))).getbbox()
        if box:
            margin = 24
            im = im.crop((
                max(0, box[0] - margin), max(0, box[1] - margin),
                min(im.width, box[2] + margin), min(im.height, box[3] + margin),
            ))
        im.save(dest, optimize=True)
        print(f"[page] {dest.name} {im.size}")


if __name__ == "__main__":
    raise SystemExit(main())
