"""Build docs/Design_Document.pdf from docs/Design_Document.md with headless Chrome/Edge
(no extra Python packages). Run from the repo root:

    python3 docs/build_pdf.py
    python3 docs/build_pdf.py <input.md> <output.pdf>

Supports the small Markdown subset we use: #/##/### headings, bullets, tables,
fenced code, **bold**, `code`, images, paragraphs. All text is at least 11 pt
and single-spaced to satisfy the CSEN 503 PDF rubric (<= 3 pages, 11-12 pt).
Set CHROME to the Chrome or Edge binary path on Windows/Linux.
"""
import html
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

CHROME = os.environ.get("CHROME", "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")
CSS = """
@page { size: A4; margin: 1.3cm 1.5cm; }
body { font-family: Arial, Helvetica, sans-serif; font-size: 11pt; line-height: 1.2; color: #111827; }
h1 { font-size: 15pt; margin: 0 0 4pt; letter-spacing: -0.01em; }
h2 { font-size: 12pt; margin: 9pt 0 3.5pt; padding-bottom: 2pt; border-bottom: 1px solid #cbd5e1; break-after: avoid; page-break-after: avoid; }
h3 { font-size: 11pt; margin: 7pt 0 2pt; break-after: avoid; page-break-after: avoid; }
p { margin: 2pt 0; }
ul { margin: 2pt 0 3.5pt 0; padding-left: 15pt; }
li { margin: 1.5pt 0; break-inside: avoid; page-break-inside: avoid; }
code { font-family: inherit; font-size: 11pt; background: none; padding: 0; }
pre { background: #fafafa; padding: 4pt; font-family: Consolas, Menlo, monospace; font-size: 11pt; line-height: 1.15; margin: 3pt 0; white-space: pre-wrap; border: 1px solid #d1d5db; }
pre code { background: none; padding: 0; font-family: inherit; }
table { width: 100%; border-collapse: collapse; margin: 4.5pt 0; font-size: 11pt; line-height: 1.2; break-inside: avoid; page-break-inside: avoid; }
th, td { border: 1px solid #cbd5e1; padding: 3pt 7pt; text-align: left; vertical-align: top; }
th { background: #f8fafc; font-weight: 700; }
td:first-child { font-weight: 600; }
.fig { text-align: center; margin: 5pt 0 0; break-inside: avoid; page-break-inside: avoid; }
.fig img { max-width: 78%; max-height: 4.0cm; border: 1px solid #e2e8f0; border-radius: 4px; }
.page-break { break-before: page; page-break-before: always; }
"""

BASE = None


def inline(s):
    s = html.escape(s)
    s = re.sub(r"`([^`]+)`", r"<code>\1</code>", s)
    return re.sub(r"\*\*(.+?)\*\*", r"<b>\1</b>", s)


def convert(md):
    out, lines, i, in_list = [], md.split("\n"), 0, 0
    def close_lists(to=0):
        nonlocal in_list
        while in_list > to:
            out.append("</ul>"); in_list -= 1
    while i < len(lines):
        ln = lines[i]
        if ln.startswith("```"):
            close_lists(); i += 1; buf = []
            while i < len(lines) and not lines[i].startswith("```"):
                buf.append(lines[i]); i += 1
            out.append("<pre><code>" + html.escape("\n".join(buf)) + "</code></pre>")
        elif ln.startswith("|"):
            close_lists(); rows = []
            while i < len(lines) and lines[i].startswith("|"):
                rows.append([c.strip() for c in lines[i].strip().strip("|").split("|")]); i += 1
            i -= 1
            out.append("<table>")
            for r, row in enumerate(rows):
                if r == 1 and all(set(c) <= set("-: ") for c in row):
                    continue
                tag = "th" if r == 0 else "td"
                out.append("<tr>" + "".join(f"<{tag}>{inline(c)}</{tag}>" for c in row) + "</tr>")
            out.append("</table>")
        elif re.match(r"^!\[[^\]]*\]\([^)]+\)\s*$", ln):
            close_lists(); alt, src = re.match(r"^!\[([^\]]*)\]\(([^)]+)\)", ln).groups()
            out.append(f'<p class="fig"><img src="{(BASE / src).resolve().as_uri()}" alt="{html.escape(alt)}"></p>')
        elif ln.strip() == "<!-- pagebreak -->":
            close_lists(); out.append('<div class="page-break"></div>')
        elif re.match(r"^#{1,3} ", ln):
            close_lists(); n = len(ln) - len(ln.lstrip("#"))
            out.append(f"<h{n}>{inline(ln[n + 1:])}</h{n}>")
        elif re.match(r"^\s*- ", ln):
            depth = 1 + (len(ln) - len(ln.lstrip())) // 2
            while in_list < depth:
                out.append("<ul>"); in_list += 1
            close_lists(depth)
            out.append("<li>" + inline(ln.strip()[2:]) + "</li>")
        elif ln.strip() == "":
            close_lists()
        else:
            close_lists(); out.append("<p>" + inline(ln) + "</p>")
        i += 1
    close_lists()
    return "\n".join(out)


def build(src, dst):
    global BASE
    BASE = Path(src).resolve().parent
    body = convert(Path(src).read_text(encoding="utf-8"))
    with tempfile.NamedTemporaryFile("w", suffix=".html", delete=False, encoding="utf-8") as f:
        f.write(f"<!doctype html><meta charset=utf-8><style>{CSS}</style>{body}")
        tmp = f.name
    subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--no-pdf-header-footer",
                    f"--print-to-pdf={Path(dst).resolve()}", Path(tmp).resolve().as_uri()],
                   check=True, capture_output=True)
    print("wrote", dst)


if __name__ == "__main__":
    root = Path(__file__).resolve().parent.parent
    if len(sys.argv) == 3:
        build(sys.argv[1], sys.argv[2])
    else:
        build(root / "docs/Design_Document.md", root / "docs/Design_Document.pdf")
