#!/usr/bin/env python3
"""校验 README/docs 的相对链接、截图画廊、Mermaid 围栏与必需章节。

只使用 Python 标准库，可在 Windows、Linux 和 CI 中直接执行：
    python scripts/verify-docs.py
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path
from urllib.parse import unquote, urlsplit

# 本地链接与图片的统一匹配形式；URL、纯锚点和文件协议不参与磁盘存在性检查。
MARKDOWN_LINK = re.compile(r"!?\[[^\]]*\]\(([^)]+)\)")
MERMAID_TYPES = (
    "flowchart", "graph", "sequenceDiagram", "classDiagram", "stateDiagram",
    "stateDiagram-v2", "erDiagram", "journey", "gantt", "pie", "mindmap",
    "timeline", "gitGraph", "quadrantChart", "xychart-beta", "block-beta",
    "packet-beta", "architecture-beta", "C4Context", "C4Container",
    "C4Component", "C4Dynamic", "C4Deployment",
)
REQUIRED_HEADINGS = (
    "## 功能全景",
    "## 架构",
    "## 界面预览",
    "## 快速启动",
    "## 中间件版本、下载与安装",
    "## 构建与验证",
)
REQUIRED_LINKS = (
    "https://adoptium.net/temurin/releases/?version=17",
    "https://maven.apache.org/download.cgi",
    "https://nodejs.org/en/download",
    "https://pnpm.io/installation",
    "https://www.python.org/downloads/",
    "https://dev.mysql.com/downloads/mysql/8.4.html",
    "https://eco.dameng.com/download/",
    "https://redis.io/downloads/",
    "https://nacos.io/en/download/",
    "https://rocketmq.apache.org/download/",
    "https://min.io/download",
    "https://skywalking.apache.org/downloads/",
    "https://prometheus.io/download/",
)


class Report:
    """集中收集错误，最后统一输出，便于一次运行定位全部问题。"""

    def __init__(self) -> None:
        self.errors: list[str] = []
        self.checked_links = 0
        self.checked_images = 0
        self.checked_mermaid = 0
        self.markdown_files: list[Path] = []

    def error(self, message: str) -> None:
        self.errors.append(message)


def parse_args() -> argparse.Namespace:
    """允许从任意工作目录运行，并支持传入其他仓库根目录。"""
    parser = argparse.ArgumentParser(description="校验项目 README 与 docs 文档")
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parent.parent)
    return parser.parse_args()


def normalize_target(raw: str) -> str:
    """去掉 Markdown 可选标题、尖括号、URL 查询参数和片段。"""
    target = raw.strip()
    if target.startswith("<") and ">" in target:
        target = target[1:target.index(">")]
    else:
        # 形如 path "title" 的可选标题不属于路径。
        target = re.split(r"\s+(?=[\"'])", target, maxsplit=1)[0]
    return unquote(target).replace("\\", "/")


def check_links(report: Report, root: Path, markdown: Path, text: str) -> set[str]:
    """检查单个 Markdown 文件中的本地链接，并返回其图片相对路径集合。"""
    images: set[str] = set()
    for match in MARKDOWN_LINK.finditer(text):
        raw = match.group(1)
        target = normalize_target(raw)
        if not target or target.startswith("#"):
            continue
        parsed = urlsplit(target)
        if parsed.scheme or parsed.netloc:
            continue
        local = Path(parsed.path)
        if not local.parts:
            continue
        resolved = (markdown.parent / local).resolve()
        if not resolved.exists():
            report.error(f"{markdown.relative_to(root)}：本地链接不存在 -> {target}")
            continue
        if match.group(0).lstrip().startswith("!") and local.suffix.lower() in {".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg"}:
            images.add(local.as_posix())
            report.checked_images += 1
        else:
            report.checked_links += 1
    return images


def check_fences(report: Report, root: Path, markdown: Path, lines: list[str]) -> None:
    """检查所有代码围栏成对，并验证 Mermaid 图类型。"""
    in_fence = False
    fence_marker = ""
    fence_start = 0
    language = ""
    content: list[str] = []

    def close_fence(end_line: int) -> None:
        nonlocal in_fence, language, content
        if language.lower() == "mermaid":
            meaningful = [line.strip() for line in content if line.strip() and not line.lstrip().startswith("%%")]
            if not meaningful:
                report.error(f"{markdown.relative_to(root)}:{fence_start}：Mermaid 代码块为空")
            elif not any(meaningful[0].startswith(kind) for kind in MERMAID_TYPES):
                report.error(
                    f"{markdown.relative_to(root)}:{fence_start}：Mermaid 首行不是支持的图类型 -> {meaningful[0]}"
                )
            report.checked_mermaid += 1
        in_fence = False
        language = ""
        content = []

    for index, line in enumerate(lines, start=1):
        marker = re.match(r"^\s*(`{3,}|~{3,})", line)
        if not in_fence:
            if marker:
                in_fence = True
                fence_marker = marker.group(1)
                fence_start = index
                language = line[marker.end():].strip().split(maxsplit=1)[0] if line[marker.end():].strip() else ""
                content = []
        elif marker and marker.group(1)[0] == fence_marker[0] and len(marker.group(1)) >= len(fence_marker):
            close_fence(index)
        else:
            content.append(line)
    if in_fence:
        report.error(f"{markdown.relative_to(root)}:{fence_start}：代码围栏未闭合")


def screenshot_manifest(root: Path, report: Report) -> list[str]:
    """从实现文档第 11 节读取 PNG 清单，保持文档与脚本单一事实来源。"""
    document = root / "docs" / "Dual-Edition-Implementation.md"
    if not document.exists():
        report.error("缺少 docs/Dual-Edition-Implementation.md")
        return []
    text = document.read_text(encoding="utf-8")
    section = re.search(r"^## 11\. Screenshot Manifest\s*$([\s\S]*?)(?=^## |\Z)", text, re.MULTILINE)
    if not section:
        report.error("实现文档缺少第 11 节 Screenshot Manifest")
        return []
    block = re.search(r"```text\s*([\s\S]*?)```", section.group(1))
    if not block:
        report.error("截图清单缺少 text 代码块")
        return []
    names = [line.strip() for line in block.group(1).splitlines() if line.strip().endswith(".png")]
    if not names:
        report.error("截图清单为空")
    if len(names) != len(set(names)):
        report.error("截图清单存在重复文件")
    return names


def check_gallery(report: Report, root: Path, readme_images: set[str]) -> None:
    """核对实现文档清单、实际图片目录与 README 引用完全一致。"""
    manifest = screenshot_manifest(root, report)
    expected = {f"docs/images/{name}" for name in manifest}
    actual = {
        f"docs/images/{path.name}"
        for path in (root / "docs" / "images").glob("*.png")
    }
    for name in sorted(expected - actual):
        report.error(f"截图清单中的文件不存在：{name}")
    for name in sorted(actual - expected):
        report.error(f"docs/images 中存在未列入清单的图片：{name}")
    for name in sorted(expected - readme_images):
        report.error(f"README 未引用清单截图：{name}")
    for name in sorted(readme_images - expected):
        report.error(f"README 引用了清单外截图：{name}")
    for name in manifest:
        image = root / "docs" / "images" / name
        if image.exists() and image.stat().st_size < 10 * 1024:
            report.error(f"截图文件过小，可能截取失败：{name}（{image.stat().st_size} 字节）")
    if len(manifest) < 30:
        report.error(f"截图数量不足：当前 {len(manifest)} 张，要求至少 30 张")


def check_readme_structure(report: Report, root: Path, readme: Path, text: str) -> None:
    """检查用户要求的顶部结构、折叠画廊与官方下载链接。"""
    for heading in REQUIRED_HEADINGS:
        if heading not in text:
            report.error(f"README 缺少必需章节：{heading}")
    if text.count("<details>") != 1 or text.count("</details>") != 1:
        report.error("README 必须包含一对完整的 <details> 折叠画廊")
    if "查看完整截图画廊" not in text:
        report.error("README 缺少完整截图画廊入口")
    # 架构图与功能图必须位于界面预览之前，避免被放到文档末尾。
    preview = text.find("## 界面预览")
    if preview < 0 or text.find("```mermaid", 0, preview) < 0:
        report.error("README 顶部缺少 Mermaid 架构/功能图")
    for link in REQUIRED_LINKS:
        if link not in text:
            report.error(f"README 缺少官方下载链接：{link}")


def main() -> int:
    """执行全部校验，失败时返回非零退出码供 CI 使用。"""
    args = parse_args()
    root = args.root.resolve()
    readme = root / "README.md"
    if not readme.exists():
        print(f"错误：找不到 {readme}", file=sys.stderr)
        return 1

    report = Report()
    markdown_files = [readme, *sorted((root / "docs").rglob("*.md"))]
    report.markdown_files = markdown_files
    readme_images: set[str] = set()
    for markdown in markdown_files:
        text = markdown.read_text(encoding="utf-8")
        images = check_links(report, root, markdown, text)
        if markdown == readme:
            readme_images = images
        check_fences(report, root, markdown, text.splitlines())

    check_readme_structure(report, root, readme, readme.read_text(encoding="utf-8"))
    check_gallery(report, root, readme_images)

    if report.errors:
        print("文档校验失败：", file=sys.stderr)
        for error in report.errors:
            print(f"  - {error}", file=sys.stderr)
        return 1

    print(
        "文档校验通过："
        f"{len(markdown_files)} 个 Markdown，{report.checked_links} 个本地链接，"
        f"{report.checked_images} 个图片引用，{report.checked_mermaid} 个 Mermaid 图，"
        "截图清单与 README 画廊一致。"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
