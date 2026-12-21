"""The printable film for "Start with film" (フィルムで始める): an A4 PDF with three copies of it.

    python tools/make_film.py docs/LensFilm_3x7_15mm.pdf

Each film is 3 x 7 places of 15 mm, 2.5 mm apart (50 x 120 mm), as the app's FilmLayout.kt and
tools/calibrate_lens.py have them: 16 ArUco markers (4x4_100, ids 50-70 left to right, top to bottom) and,
in the places of markers 50, 52, 60, 68 and 70 (the corners and the centre), numbered crosses. The markers
calibrate the lens; the crosses are points of known place on the film, to touch with a fingertip when aligning
the camera to the hand. One film does both, so it can stay stuck where it is.
The dashed cut line leaves one gap of white around the markers (the detector needs white outside each marker's
black border). Everything is vector, so it prints sharp at 100 %. Stick it on something flat and stiff.
"""
import argparse
from collections.abc import Mapping
from pathlib import Path

import cv2

from calibrate_lens import (FILM_FIRST_ID, FILM_GAP_MM, FILM_MARKER_MM, FILM_MIN_MARKERS, FILM_PRINTED, FILM_SIZE_MM,
                            FILM_TOUCH_IDS)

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
BEZIER_KAPPA = 0.5523  # a cubic Bezier's handle for a quarter circle, as a share of the radius
TARGET_RADIUS_MM = 5.0  # the ring around a cross, to guide the fingertip to it
# The markers whose places are touch points, and their numbers in touch order
TOUCH_POINTS = {marker_id: number for number, marker_id in enumerate(FILM_TOUCH_IDS, start=1)}
TEXT_LEFT_MM = 12.0
LINE_MM = 6.0
HAIRLINE_MM = 0.02  # black runs are drawn this much wider, so neighbours print without white seams


def pt(mm: float) -> str:
    return f"{mm * 72 / 25.4:.3f}"


def xy(x_mm: float, y_mm: float) -> str:
    """A point in PDF units, from mm already flipped to the PDF's upward y."""
    return f"{pt(x_mm)} {pt(y_mm)}"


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
        k = BEZIER_KAPPA * r
        left, bottom = x, self._y(y + h)

        path = " ".join([
            f"{xy(left + r, bottom)} m",
            f"{xy(left + w - r, bottom)} l",
            f"{xy(left + w - r + k, bottom)} {xy(left + w, bottom + r - k)} {xy(left + w, bottom + r)} c",
            f"{xy(left + w, bottom + h - r)} l",
            f"{xy(left + w, bottom + h - r + k)} {xy(left + w - r + k, bottom + h)} {xy(left + w - r, bottom + h)} c",
            f"{xy(left + r, bottom + h)} l",
            f"{xy(left + r - k, bottom + h)} {xy(left, bottom + h - r + k)} {xy(left, bottom + h - r)} c",
            f"{xy(left, bottom + r)} l",
            f"{xy(left, bottom + r - k)} {xy(left + r - k, bottom)} {xy(left + r, bottom)} c h",
        ])
        self.ops.append(f"0.55 G {pt(0.25)} w [{pt(1.5)} {pt(1.0)}] 0 d {path} S [] 0 d")

    def ring(self, cx: float, cy: float, r: float, width_mm: float = 0.3) -> None:
        """A circle's outline, centred at (cx, cy)."""
        k = BEZIER_KAPPA * r
        x, y = cx, self._y(cy)

        self.ops.append(
            f"0 G {pt(width_mm)} w {xy(x + r, y)} m "
            f"{xy(x + r, y + k)} {xy(x + k, y + r)} {xy(x, y + r)} c "
            f"{xy(x - k, y + r)} {xy(x - r, y + k)} {xy(x - r, y)} c "
            f"{xy(x - r, y - k)} {xy(x - k, y - r)} {xy(x, y - r)} c "
            f"{xy(x + k, y - r)} {xy(x + r, y - k)} {xy(x + r, y)} c S"
        )

    def target(self, x: float, y: float, number: int) -> None:
        """A touch point in a marker's place (its top left at x, y): a ring, a cross at the centre, its number."""
        cx, cy = x + FILM_MARKER_MM / 2, y + FILM_MARKER_MM / 2
        self.ring(cx, cy, TARGET_RADIUS_MM)
        arm = FILM_MARKER_MM / 2 - 0.5
        self.line(cx - arm, cy, cx + arm, cy)
        self.line(cx, cy - arm, cx, cy + arm)
        self.text(x + 0.6, y + 3.2, 7, str(number))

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


def film(page: Page, x: float, y: float, touch: Mapping[int, int]) -> None:
    """One film: its cut line with the top left at (x, y), the markers inside; the ids in touch are numbered
    touch points instead."""
    page.cut_line(x, y, CUT_W, CUT_H, CUT_RADIUS_MM)
    pitch = FILM_MARKER_MM + FILM_GAP_MM
    columns, rows = FILM_PRINTED
    for i in range(columns * rows):
        row, col = divmod(i, columns)
        mx, my, marker_id = x + FILM_GAP_MM + col * pitch, y + FILM_GAP_MM + row * pitch, FILM_FIRST_ID + i
        if marker_id in touch:
            page.target(mx, my, touch[marker_id])
        else:
            page.marker(mx, my, marker_id)
    page.text(x, y + CUT_H + 4, 6.5, f"{MARKERS_W:g} x {MARKERS_H:g} mm", grey=0.45)


def touch_point_mm(marker_id: int) -> tuple[float, float]:
    """Where marker marker_id's centre (a touch point's cross) is from the film's centre, as printed
    (x right, y down, with marker FILM_FIRST_ID's place, a cross, at the top left), in mm."""
    columns, rows = FILM_PRINTED
    row, col = divmod(marker_id - FILM_FIRST_ID, columns)
    pitch = FILM_MARKER_MM + FILM_GAP_MM
    return (col - (columns - 1) / 2) * pitch, (row - (rows - 1) / 2) * pitch


def films(page: Page, touch: Mapping[int, int]) -> float:
    """COPIES films across the page; returns where the space below them starts, in mm from the top."""
    left = (A4[0] - COPIES * CUT_W - (COPIES - 1) * COPY_SPACING_MM) / 2
    for i in range(COPIES):
        film(page, left + i * (CUT_W + COPY_SPACING_MM), FILMS_TOP_MM, touch)
    return FILMS_TOP_MM + CUT_H + 16


def page_films() -> Page:
    """The films, how to print them and use them for the lens, and where the crosses are."""
    page = Page()
    columns, rows = FILM_PRINTED
    markers = columns * rows - len(TOUCH_POINTS)
    page.text(TEXT_LEFT_MM, 12, 11, f"AuraCalib lens film: {markers} ArUco markers of {FILM_MARKER_MM:g} mm "
                                    f"(4x4_100) and {len(TOUCH_POINTS)} touch points, on a {columns} x {rows} grid.")
    page.text(TEXT_LEFT_MM, 18, 8, "Print at 100 % (actual size, no fit to page) on matte paper or sticker film. "
                                   f"{COPIES} copies: one is enough; keep the others.")
    page.text(TEXT_LEFT_MM, 23, 8, "Cut on the dashed line and stick it flat on something stiff. "
                                   "It must stay flat: a bent film bends the result.")
    below = films(page, TOUCH_POINTS)
    page.scale_bar(TEXT_LEFT_MM, below)
    places = ", ".join(f"{n}: ({x:g}, {y:g})" for n, (x, y) in
                       sorted((n, touch_point_mm(i)) for i, n in TOUCH_POINTS.items()))
    lines = [
        f"Check the print: the grid spans {MARKERS_W:g} mm across and {MARKERS_H:g} mm down, and each black square "
        f"is {FILM_MARKER_MM:g} mm.",
        "",
        'The lens: in AuraCalib press "Start with film" and hold the film SIDEWAYS, its long side left to right,',
        "20-40 cm from the glasses. Either end may be up: the markers' ids place them. Keep your fingers off the",
        f"markers: {FILM_MIN_MARKERS} or more must show in each view.",
        "",
        "The touch points: the crosses are points of known place on the film, to touch with a fingertip when an app",
        "aligns the camera to the hand (the hand tracking's fingertip against where the camera sees the film).",
        f"Each is at its place's centre, in mm from the film's centre as printed (x right, y down, cross 1 at the "
        "top left):",
        f"    {places}",
        f"To touch: hold the film still, keep your head still, and touch the crosses in order, 1 to {len(TOUCH_POINTS)},",
        "with the tip of the index finger's nail on the cross, the finger laid at the same angle each time.",
    ]
    for i, s in enumerate(lines):
        page.text(TEXT_LEFT_MM, below + 13 + LINE_MM * i, 9, s)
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
    ids = range(FILM_FIRST_ID, FILM_FIRST_ID + columns * rows)
    if len(ids) - len(TOUCH_POINTS) < FILM_MIN_MARKERS:
        raise ValueError(f"only {len(ids) - len(TOUCH_POINTS)} markers would be left: the film needs {FILM_MIN_MARKERS}")
    if TARGET_RADIUS_MM > FILM_MARKER_MM / 2:
        raise ValueError(f"a touch point's ring ({TARGET_RADIUS_MM} mm) is larger than its marker's place")
    if not all(i in ids for i in TOUCH_POINTS) or sorted(TOUCH_POINTS.values()) != list(range(1, len(TOUCH_POINTS) + 1)):
        raise ValueError(f"touch points must be markers of the film, numbered from 1: {TOUCH_POINTS}")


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
