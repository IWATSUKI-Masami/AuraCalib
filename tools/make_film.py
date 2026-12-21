"""The printable film for "Start with film" (フィルムで始める): an A4 PDF with three copies of it.

    python tools/make_film.py docs/LensFilm_3x7_15mm.pdf

Each film is 3 x 7 ArUco markers (4x4_100, ids 50-70 left to right, top to bottom) of 15 mm, 2.5 mm apart:
50 x 120 mm of markers, as the app's FilmLayout.kt and tools/calibrate_lens.py have them. The dashed cut line
leaves one gap of white around the markers (the detector needs white outside each marker's black border).
Everything is vector, so it prints sharp at 100 %. Stick one on something flat and stiff (card, a phone case),
or print it on sticker film and stick it on a flat object of your own.
"""
import argparse
from pathlib import Path

import cv2

from calibrate_lens import FILM_FIRST_ID, FILM_GAP_MM, FILM_MARKER_MM, FILM_MIN_MARKERS, FILM_PRINTED, FILM_SIZE_MM

DICTIONARY = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_4X4_100)
MODULES = 6  # 4x4 bits and a one-module black border
A4 = (210.0, 297.0)  # mm, portrait
MARKERS_W, MARKERS_H = FILM_SIZE_MM[1], FILM_SIZE_MM[0]  # as printed: 50 wide, 120 tall
CUT_W, CUT_H = MARKERS_W + 2 * FILM_GAP_MM, MARKERS_H + 2 * FILM_GAP_MM
CUT_RADIUS_MM = 3.0
COPIES = 3
COPY_SPACING_MM = 10.0
FILMS_TOP_MM = 34.0
PDF_TEXT_CODEC = "cp1252"  # /WinAnsiEncoding
HAIRLINE_MM = 0.02  # black runs are drawn this much wider, so neighbours print without white seams


def pt(mm: float) -> str:
    return f"{mm * 72 / 25.4:.3f}"


class Page:
    """Drawing in mm with the origin at the top left, kept as PDF operators."""

    def __init__(self) -> None:
        self.ops: list[str] = []

    def _y(self, mm: float) -> float:
        return A4[1] - mm

    def rect(self, x: float, y: float, w: float, h: float, grey: float = 0.0) -> None:
        self.ops.append(f"{grey:.2f} g {pt(x)} {pt(self._y(y + h))} {pt(w)} {pt(h)} re f")

    def line(self, x0: float, y0: float, x1: float, y1: float, width_mm: float = 0.25) -> None:
        self.ops.append(f"0 G {pt(width_mm)} w {pt(x0)} {pt(self._y(y0))} m {pt(x1)} {pt(self._y(y1))} l S")

    def cut_line(self, x: float, y: float, w: float, h: float, r: float) -> None:
        """A thin dashed rounded rectangle."""
        k = 0.5523 * r  # Bezier handle for a quarter circle
        left, bottom = x, self._y(y + h)

        def p(a: float, b: float) -> str:
            return f"{pt(a)} {pt(b)}"

        path = " ".join([
            f"{p(left + r, bottom)} m",
            f"{p(left + w - r, bottom)} l",
            f"{p(left + w - r + k, bottom)} {p(left + w, bottom + r - k)} {p(left + w, bottom + r)} c",
            f"{p(left + w, bottom + h - r)} l",
            f"{p(left + w, bottom + h - r + k)} {p(left + w - r + k, bottom + h)} {p(left + w - r, bottom + h)} c",
            f"{p(left + r, bottom + h)} l",
            f"{p(left + r - k, bottom + h)} {p(left, bottom + h - r + k)} {p(left, bottom + h - r)} c",
            f"{p(left, bottom + r)} l",
            f"{p(left, bottom + r - k)} {p(left + r - k, bottom)} {p(left + r, bottom)} c h",
        ])
        self.ops.append(f"0.55 G {pt(0.25)} w [{pt(1.5)} {pt(1.0)}] 0 d {path} S [] 0 d")

    def text(self, x: float, y: float, size_pt: float, s: str, grey: float = 0.0) -> None:
        """s in Helvetica, whose /WinAnsiEncoding is cp1252: no Japanese, say."""
        try:
            s.encode(PDF_TEXT_CODEC)
        except UnicodeEncodeError as e:
            raise ValueError(f"not printable in Helvetica ({PDF_TEXT_CODEC}): {s!r}") from e
        s = s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
        self.ops.append(f"BT {grey:.2f} g /F1 {size_pt} Tf {pt(x)} {pt(self._y(y))} Td ({s}) Tj ET")

    def marker(self, x: float, y: float, marker_id: int) -> None:
        """Marker marker_id's black, its top left at (x, y), in runs of black modules per row."""
        bits = cv2.aruco.generateImageMarker(DICTIONARY, marker_id, MODULES)
        m = FILM_MARKER_MM / MODULES
        for row in range(MODULES):
            col = 0
            while col < MODULES:
                if bits[row, col] != 0:
                    col += 1
                    continue
                start = col
                while col < MODULES and bits[row, col] == 0:
                    col += 1
                self.rect(x + start * m, y + row * m, (col - start) * m + HAIRLINE_MM, m + HAIRLINE_MM)

    def scale_bar(self, x: float, y: float) -> None:
        self.rect(x, y, 100, 1.2)
        for i in range(11):
            self.line(x + i * 10, y - (2.5 if i % 5 == 0 else 1.5), x + i * 10, y)
        self.text(x + 103, y + 1.2, 8, "100 mm: check it with a ruler.")


def film(page: Page, x: float, y: float) -> None:
    """One film: its cut line with the top left at (x, y), the markers inside."""
    page.cut_line(x, y, CUT_W, CUT_H, CUT_RADIUS_MM)
    pitch = FILM_MARKER_MM + FILM_GAP_MM
    columns, rows = FILM_PRINTED
    for i in range(columns * rows):
        row, col = divmod(i, columns)
        page.marker(x + FILM_GAP_MM + col * pitch, y + FILM_GAP_MM + row * pitch, FILM_FIRST_ID + i)
    page.text(x, y + CUT_H + 4, 6.5, f"{MARKERS_W:g} x {MARKERS_H:g} mm of markers", grey=0.45)


def page_films() -> Page:
    page = Page()
    last_id = FILM_FIRST_ID + FILM_PRINTED[0] * FILM_PRINTED[1] - 1
    columns, rows = FILM_PRINTED
    page.text(12, 12, 11, f"AuraCalib lens film: {columns} x {rows} ArUco markers of {FILM_MARKER_MM:g} mm "
                          f"(4x4_100, ids {FILM_FIRST_ID}-{last_id}), {FILM_GAP_MM:g} mm apart.")
    page.text(12, 18, 8, "Print at 100 % (actual size, no fit to page) on matte paper or sticker film. "
                         f"{COPIES} copies: one is enough; keep the others.")
    page.text(12, 23, 8, "Cut on the dashed line and stick it flat on something stiff. "
                         "It must stay flat: a bent film bends the result.")
    left = (A4[0] - COPIES * CUT_W - (COPIES - 1) * COPY_SPACING_MM) / 2
    for i in range(COPIES):
        film(page, left + i * (CUT_W + COPY_SPACING_MM), FILMS_TOP_MM)
    below = FILMS_TOP_MM + CUT_H + 16
    page.scale_bar(12, below)
    lines = [
        'In AuraCalib press "Start with film" and hold the film SIDEWAYS,',
        "its long side left to right, 20-40 cm from the glasses.",
        "Either end may be up: the markers' ids place them.",
        f"Keep your fingers off the markers. {FILM_MIN_MARKERS} or more must show in each view, so a few may be hidden or missing.",
        "",
        f"Check the print: the markers of one film span {MARKERS_W:g} mm across and {MARKERS_H:g} mm down,",
        f"and each black square is {FILM_MARKER_MM:g} mm. If they are off, the printer scaled the page.",
    ]
    for i, s in enumerate(lines):
        page.text(12, below + 13 + 6 * i, 9, s)
    return page


def write_pdf(path: str, pages: list[Page]) -> None:
    objects: list[bytes] = []

    def add(body: bytes) -> int:
        objects.append(body)
        return len(objects)

    font = add(b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
    pages_id = len(objects) + 2 * len(pages) + 1
    kids = []
    for page in pages:
        stream = "\n".join(page.ops).encode(PDF_TEXT_CODEC)
        content = add(b"<< /Length %d >>\nstream\n" % len(stream) + stream + b"\nendstream")
        kids.append(add(
            f"<< /Type /Page /Parent {pages_id} 0 R /MediaBox [0 0 {pt(A4[0])} {pt(A4[1])}] "
            f"/Resources << /Font << /F1 {font} 0 R >> >> /Contents {content} 0 R >>".encode()
        ))
    pages_obj = add(f"<< /Type /Pages /Kids [{' '.join(f'{k} 0 R' for k in kids)}] /Count {len(kids)} >>".encode())
    assert pages_obj == pages_id, "the page tree's object number was predicted wrong"
    catalog = add(f"<< /Type /Catalog /Pages {pages_id} 0 R >>".encode())

    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, body in enumerate(objects, 1):
        offsets.append(len(out))
        out += f"{i} 0 obj\n".encode() + body + b"\nendobj\n"
    xref = len(out)
    out += f"xref\n0 {len(objects) + 1}\n0000000000 65535 f \n".encode()
    out += b"".join(f"{o:010d} 00000 n \n".encode() for o in offsets)
    out += f"trailer\n<< /Size {len(objects) + 1} /Root {catalog} 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
    with open(path, "wb") as f:
        f.write(out)


def check_layout() -> None:
    """The film as printed must be calibrate_lens.py's film turned back upright."""
    columns, rows = FILM_PRINTED
    expected = (columns * FILM_MARKER_MM + (columns - 1) * FILM_GAP_MM, rows * FILM_MARKER_MM + (rows - 1) * FILM_GAP_MM)
    if (MARKERS_W, MARKERS_H) != expected:
        raise ValueError(f"the film's size {MARKERS_W} x {MARKERS_H} mm is not {expected[0]} x {expected[1]} mm")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("pdf", type=Path, help="where to write the PDF, e.g. docs/LensFilm_3x7_15mm.pdf")
    path = parser.parse_args().pdf
    check_layout()
    path.parent.mkdir(parents=True, exist_ok=True)
    write_pdf(str(path), [page_films()])
    print(path)


if __name__ == "__main__":
    main()
