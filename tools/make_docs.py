"""Makes the PDFs of docs/theory.<lang>.md: the Markdown as GitHub shows it, with the maths typeset by TeX.

    python tools/make_figures.py      # first, when a figure changed
    python tools/make_docs.py         # writes docs/theory.ja.pdf and docs/theory.en.pdf
    python tools/make_docs.py some.md # writes some.pdf beside it (Japanese unless named *.en.md)

Needs TeX (latex and dvisvgm on the PATH, with amsmath), Python's markdown, and Microsoft Edge to print.
"""
import base64
import glob
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time

import markdown

DOCS = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "docs"))
EDGE_PATHS = [
    r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
    r"C:\Program Files\Microsoft\Edge\Application\msedge.exe",
]
DISPLAY = re.compile(r"^\$\$\n(.*?)\n\$\$$", re.S | re.M)
INLINE = re.compile(r"(?<![\\$])\$(?!\$)(.+?)(?<!\\)\$")
CODE = re.compile(r"(`+)(.+?)\1")
PT_PER_TEX_PT = 72 / 72.27
PRINT_WAIT_STEPS = 60

CSS = """
@page { size: A4; margin: 18mm 17mm 18mm 17mm; }
body { font-family: %(font)s; font-size: 10.5pt; line-height: 1.7; color: #1d1d1d; }
h1 { font-size: 19pt; line-height: 1.35; margin: 0 0 4pt; }
h2 { font-size: 14pt; margin: 20pt 0 6pt; padding-bottom: 3pt; border-bottom: 1.5px solid #1f6fb4; break-after: avoid; }
h3 { font-size: 11.5pt; margin: 14pt 0 4pt; break-after: avoid; }
p, li { margin: 4pt 0; }
hr { border: none; margin: 6pt 0; }
code { font-family: Consolas, "BIZ UDGothic", monospace; font-size: 9.2pt; background: #f2f2f2; padding: 0 2px; border-radius: 2px; }
table { border-collapse: collapse; margin: 8pt 0; font-size: 9.6pt; break-inside: avoid; }
th, td { border: 1px solid #c8c8c8; padding: 3pt 7pt; vertical-align: top; }
th { background: #eef3f8; }
td:first-child, th:first-child { white-space: nowrap; }
p > img[src$=".svg"] { display: block; margin: 10pt auto 2pt; max-width: 100%%; max-height: 92mm; break-inside: avoid; }
p > em:only-child { display: block; text-align: center; font-size: 9.2pt; color: #444; font-style: normal; margin-bottom: 10pt; }
.eq { text-align: center; margin: 8pt 0; break-inside: avoid; }
img.math { display: inline; }
ol li { font-size: 9.6pt; }
a { color: #1f6fb4; text-decoration: none; }
"""
FONTS = {"ja": '"Yu Gothic", "YuGothic", "BIZ UDPGothic", Meiryo, sans-serif',
         "en": '"Segoe UI", "Yu Gothic", Arial, sans-serif'}


def split_math(text: str) -> tuple[str, list[tuple[str, bool]]]:
    """The text with each formula replaced by a token, and the formulas (TeX, displayed or not)."""
    formulas: list[tuple[str, bool]] = []

    def keep(tex: str, display: bool) -> str:
        formulas.append((tex, display))
        return f"MATHTOKEN{len(formulas) - 1:04d}X"

    text = DISPLAY.sub(lambda m: "\n" + keep(m.group(1), True) + "\n", text)
    lines = []
    in_code = False
    for line in text.split("\n"):
        if line.startswith("```"):
            in_code = not in_code
        if in_code:
            lines.append(line)
            continue
        # Code spans keep their dollars
        parts = CODE.split(line)
        out = []
        i = 0
        while i < len(parts):
            out.append(INLINE.sub(lambda m: keep(m.group(1), False), parts[i]))
            if i + 2 < len(parts):
                out.append(parts[i + 1] + parts[i + 2] + parts[i + 1])
            i += 3
        lines.append("".join(out))
    return "\n".join(lines), formulas


def typeset(formulas: list[tuple[str, bool]], work: str) -> list[tuple[str, float]]:
    """Each formula as SVG (a data URL) and its depth below the baseline in pt."""
    if not formulas:
        return []
    pages = []
    for tex, display in formulas:
        body = f"$\\displaystyle {tex}$" if display else f"${tex}$"
        pages.append(f"\\begin{{mymath}}\\sbox0{{{body}}}\\typeout{{MATHDEPTH:\\the\\dp0}}\\usebox0\\end{{mymath}}")
    source = ("\\documentclass[multi=mymath,border=0pt,11pt]{standalone}\n\\usepackage{amsmath,amssymb}\n"
              "\\begin{document}\n" + "\n".join(pages) + "\n\\end{document}\n")
    with open(os.path.join(work, "math.tex"), "w", encoding="utf-8") as f:
        f.write(source)
    run(["latex", "-interaction=nonstopmode", "-halt-on-error", "math.tex"], work)
    run(["dvisvgm", "--no-fonts", "--page=1-", "-o", "math-%p.svg", "math.dvi"], work)
    with open(os.path.join(work, "math.log"), encoding="utf-8", errors="replace") as f:
        depths = [float(d) * PT_PER_TEX_PT for d in re.findall(r"MATHDEPTH:([0-9.]+)pt", f.read())]
    files = sorted(glob.glob(os.path.join(work, "math-*.svg")), key=lambda p: int(re.findall(r"(\d+)\.svg$", p)[0]))
    if len(files) != len(formulas) or len(depths) != len(formulas):
        sys.exit(f"typeset {len(files)} pages and {len(depths)} depths for {len(formulas)} formulas")
    out = []
    for path, depth in zip(files, depths):
        with open(path, "rb") as f:
            out.append(("data:image/svg+xml;base64," + base64.b64encode(f.read()).decode("ascii"), depth))
    return out


def run(command: list[str], cwd: str) -> None:
    result = subprocess.run(command, cwd=cwd, capture_output=True, text=True, errors="replace")
    if result.returncode != 0:
        sys.exit(f"{command[0]} failed:\n{result.stdout[-3000:]}\n{result.stderr[-2000:]}")


def to_html(source: str, lang: str, work: str) -> str:
    with open(source, encoding="utf-8") as f:
        text, formulas = split_math(f.read())
    images = typeset(formulas, work)
    html = markdown.markdown(text, extensions=["tables", "fenced_code", "sane_lists"])
    for i, ((url, depth), (_, display)) in enumerate(zip(images, formulas)):
        token = f"MATHTOKEN{i:04d}X"
        if display:
            html = html.replace(f"<p>{token}</p>", f'<div class="eq"><img class="math" src="{url}"></div>')
        html = html.replace(token, f'<img class="math" style="vertical-align:-{depth:.2f}pt" src="{url}">')
    html = absolute_links(embed_figures(html, os.path.dirname(source)), source)
    title = re.search(r"<h1>(.*?)</h1>", html, re.S)
    return (f'<!DOCTYPE html><html lang="{lang}"><head><meta charset="utf-8">'
            f"<title>{title.group(1) if title else 'AuraCalib'}</title>"
            f"<style>{CSS % {'font': FONTS[lang]}}</style></head><body>{html}</body></html>")


def embed_figures(html: str, base: str) -> str:
    """Figures (beside the source, in figures/) as data URLs: the PDF then holds no path of this computer."""
    def embed(m: re.Match) -> str:
        with open(os.path.join(base, m.group(1)), "rb") as f:
            return 'src="data:image/svg+xml;base64,' + base64.b64encode(f.read()).decode("ascii") + '"'
    return re.sub(r'src="(figures/[^"]+\.svg)"', embed, html)


def repository(source: str) -> tuple[str, str]:
    """The source's repository: its folder here, and its files' address on GitHub (from the remote "origin")."""
    folder = os.path.dirname(source)

    def git(*args: str) -> str:
        return subprocess.run(["git", "-C", folder, *args], capture_output=True, text=True, check=True).stdout.strip()

    url = re.sub(r"\.git$", "", git("remote", "get-url", "origin"))
    url = re.sub(r"^git@github\.com:", "https://github.com/", url)
    return git("rev-parse", "--show-toplevel"), f"{url}/blob/main/"


def absolute_links(html: str, source: str) -> str:
    """Links to the repository's files, as links to them on GitHub (to the PDF of a Markdown file that has one)."""
    if not re.search(r'href="(?!https?:|#)', html):
        return html
    root, base = repository(source)

    def link(m: re.Match) -> str:
        target = os.path.normpath(os.path.join(os.path.dirname(source), m.group(1)))
        if target.endswith(".md") and os.path.exists(target[:-3] + ".pdf"):
            target = target[:-3] + ".pdf"
        return f'href="{base}{os.path.relpath(target, root).replace(os.sep, "/")}"'
    return re.sub(r'href="(?!https?:|#)([^"]+)"', link, html)


def print_pdf(html_path: str, pdf_path: str, work: str) -> None:
    edge = next((p for p in EDGE_PATHS if os.path.exists(p)), None) or shutil.which("msedge")
    if edge is None:
        sys.exit("Microsoft Edge not found")
    # A fresh profile each time: Edge reuses an old render otherwise
    profile = os.path.join(work, "edge-profile")
    if os.path.exists(pdf_path):
        os.remove(pdf_path)
    run([edge, "--headless", "--disable-gpu", "--no-pdf-header-footer", f"--user-data-dir={profile}",
         f"--print-to-pdf={pdf_path}", "file:///" + html_path.replace("\\", "/")], work)
    # Edge may return before the file is written: wait until its size stops changing
    size = -1
    for _ in range(PRINT_WAIT_STEPS):
        time.sleep(0.5)
        now = os.path.getsize(pdf_path) if os.path.exists(pdf_path) else -1
        if now > 0 and now == size:
            return
        size = now
    sys.exit(f"Edge wrote no PDF to {pdf_path}")


def main() -> None:
    sources = sys.argv[1:] or [os.path.join(DOCS, f"theory.{lang}.md") for lang in ("ja", "en")]
    for source in sources:
        source = os.path.abspath(source)
        lang = "en" if source.endswith(".en.md") else "ja"
        with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as work:
            html_path = os.path.join(work, "doc.html")
            with open(html_path, "w", encoding="utf-8") as f:
                f.write(to_html(source, lang, work))
            pdf_path = source[:-3] + ".pdf"
            print_pdf(html_path, pdf_path, work)
            print("wrote", pdf_path)


if __name__ == "__main__":
    main()
