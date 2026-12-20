"""Draws the figures of docs/theory.*.md, in Japanese and English, as SVG (text as paths, so no font is needed to view them).

    python tools/make_figures.py          # writes docs/figures/<name>.<ja|en>.svg
"""
import os
import sys

import cv2
import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402
import numpy as np  # noqa: E402
from matplotlib.patches import Arc, FancyArrowPatch, FancyBboxPatch, Polygon, Rectangle  # noqa: E402

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "docs", "figures")
FONTS = {"ja": ["Yu Gothic", "Meiryo"], "en": ["DejaVu Sans"]}

INK = "#222222"
CAMERA = "#1f6fb4"
HEAD = "#c2571a"
BOARD = "#2e8b57"
WORLD = "#6b4fa0"
GREY = "#9a9a9a"
LIGHT = "#f2f2f2"

# The board and frame as the app uses them (CalibrationTargets.kt)
COLUMNS, ROWS, SQUARE_MM = 7, 5, 33.0
WIDTH, HEIGHT = 1280, 720
GUESS_FOV_DEG = 76.0
TARGETS = [  # x, y (0..1 of the frame), turn, tip (deg), distance (mm)
    (0.5, 0.5, 0, 0, 520), (0.5, 0.5, 35, 0, 520), (0.5, 0.5, -35, 0, 520), (0.5, 0.5, 0, 35, 520),
    (0.5, 0.5, 0, -35, 520), (0.25, 0.27, -20, 20, 620), (0.75, 0.27, 20, 20, 620), (0.75, 0.73, 20, -20, 620),
    (0.25, 0.73, -20, -20, 620), (0.5, 0.24, 0, 15, 650), (0.8, 0.5, 15, 0, 600), (0.5, 0.76, 0, -15, 650),
    (0.2, 0.5, -15, 0, 600), (0.5, 0.5, 10, 10, 850), (0.5, 0.5, -10, 10, 400),
]


def t(lang, ja, en):
    return ja if lang == "ja" else en


def setup(lang):
    plt.rcParams.update({
        "svg.fonttype": "path",
        "font.family": "sans-serif",
        "font.sans-serif": FONTS[lang],
        "font.size": 10,
        "axes.unicode_minus": False,
        "mathtext.fontset": "cm",
    })


def save(fig, name, lang):
    os.makedirs(OUT, exist_ok=True)
    fig.savefig(os.path.join(OUT, f"{name}.{lang}.svg"), bbox_inches="tight", pad_inches=0.05)
    plt.close(fig)


def blank(w, h):
    fig, ax = plt.subplots(figsize=(w, h))
    ax.set_axis_off()
    ax.set_aspect("equal")
    return fig, ax


def box(ax, x, y, w, h, text, colour, size=9.5, fill=None):
    ax.add_patch(FancyBboxPatch((x - w / 2, y - h / 2), w, h, boxstyle="round,pad=0.02,rounding_size=0.08",
                                fc=fill or LIGHT, ec=colour, lw=1.6))
    ax.text(x, y, text, ha="center", va="center", fontsize=size, color=INK, linespacing=1.35)


def arrow(ax, a, b, colour=INK, text=None, offset=(0, 0), size=9.5, style="-|>", rad=0.0, lw=1.4, ls="-"):
    ax.add_patch(FancyArrowPatch(a, b, arrowstyle=style, mutation_scale=13, color=colour, lw=lw, ls=ls,
                                 connectionstyle=f"arc3,rad={rad}", shrinkA=2, shrinkB=2))
    if text:
        mx, my = (a[0] + b[0]) / 2 + offset[0], (a[1] + b[1]) / 2 + offset[1]
        ax.text(mx, my, text, ha="center", va="center", fontsize=size, color=colour,
                bbox=dict(fc="white", ec="none", pad=1.2))


# 1. What AuraCalib measures and who reads it
def fig_overview(lang):
    fig, ax = blank(9.4, 5.0)
    ax.set_xlim(0, 10.6)
    ax.set_ylim(-1.0, 4.8)
    r1, r2, r3 = 3.8, 2.3, 0.8
    box(ax, 1.1, r1, 1.9, 0.8, t(lang, "カメラ画像\n1280×720", "Camera image\n1280×720"), CAMERA)
    box(ax, 3.55, r1, 2.1, 0.8, t(lang, "ChArUco の角\n（ArUco で番号付け）", "ChArUco corners\n(numbered by ArUco)"), BOARD)
    box(ax, 6.2, r1, 2.3, 0.8, t(lang, "レンズの校正\nZhang の方法 ＋ LM", "Lens calibration\nZhang + LM"), CAMERA)
    box(ax, 8.85, r1, 1.9, 0.8, "lens.json\n$f_x, f_y, c_x, c_y$\n$k_1, k_2, p_1, p_2, k_3$", CAMERA, size=8.5, fill="#e6f0fa")
    box(ax, 3.55, r2, 2.1, 0.8, t(lang, "ボードの姿勢\nIPPE ＋ LM", "Board pose\nIPPE + LM"), BOARD)
    box(ax, 6.2, r2, 2.3, 0.8, t(lang, "カメラと頭の位置合わせ\n$AX = XB$（Park–Martin）", "Camera-to-head\n$AX = XB$ (Park–Martin)"), HEAD, size=9)
    box(ax, 8.85, r2, 1.9, 0.8, "camera_to_head\n.json  $T_{C \\to H}$", HEAD, size=8.5, fill="#fbeadf")
    box(ax, 3.55, r3, 2.1, 0.8, t(lang, "頭の姿勢\n（グラスの追跡）", "Head pose\n(glasses' tracking)"), HEAD)
    box(ax, 8.85, r3, 1.9, 0.8, t(lang, "ContentProvider\n（許可は不要）", "ContentProvider\n(no permission)"), WORLD)
    box(ax, 8.85, -0.55, 1.9, 0.7, t(lang, "ほかのアプリ\n（PuckPhone など）", "Other apps\n(PuckPhone, ...)"), WORLD)
    box(ax, 4.1, -0.55, 5.4, 0.7, t(lang, "見えた物をその場所に描く：$T_{B \\to W} = T_{H \\to W}\\, T_{C \\to H}\\, T_{B \\to C}$",
                                     "Draw a thing where it is: $T_{B \\to W} = T_{H \\to W}\\, T_{C \\to H}\\, T_{B \\to C}$"), WORLD, size=9)
    arrow(ax, (2.05, r1), (2.5, r1))
    arrow(ax, (4.6, r1), (5.05, r1))
    arrow(ax, (7.35, r1), (7.9, r1))
    arrow(ax, (3.55, r1 - 0.4), (3.55, r2 + 0.4))
    arrow(ax, (5.6, r1 - 0.4), (4.6, r2 + 0.3), colour=CAMERA, text=t(lang, "レンズの値", "lens"), offset=(0.45, 0.05), size=8)
    arrow(ax, (4.6, r2), (5.05, r2))
    arrow(ax, (4.6, r3 + 0.15), (5.6, r2 - 0.4))
    arrow(ax, (7.35, r2), (7.9, r2))
    arrow(ax, (9.8, r1), (9.8, r3 + 0.1), colour=GREY, rad=-0.45)
    arrow(ax, (8.85, r2 - 0.4), (8.85, r3 + 0.4), colour=GREY)
    arrow(ax, (8.85, r3 - 0.4), (8.85, -0.2))
    arrow(ax, (7.9, -0.55), (6.9, -0.55), text=None)
    ax.text(0.1, 4.55, t(lang, "① レンズ（カメラごとに 1 回）", "① Lens (once per camera)"), color=CAMERA, fontsize=10, weight="bold")
    ax.text(0.1, 2.95, t(lang, "② カメラと頭（グラスごとに 1 回）", "② Camera and head (once per glasses)"), color=HEAD, fontsize=10, weight="bold")
    save(fig, "overview", lang)


# 2. The frames and the transforms between them
def fig_frames(lang):
    fig, ax = blank(8.4, 4.2)
    ax.set_xlim(-0.4, 9.2)
    ax.set_ylim(0, 4.6)
    nodes = {
        "B": (1.2, 3.6, t(lang, "ボード $B$\n（壁に固定）", "Board $B$\n(fixed on a wall)"), BOARD),
        "C": (4.4, 3.6, t(lang, "カメラ $C$\nx 右・y 下・z 前", "Camera $C$\nx right, y down, z ahead"), CAMERA),
        "H": (7.8, 3.6, t(lang, "頭 $H$\nx 右・y 上・z 後ろ", "Head $H$\nx right, y up, z back"), HEAD),
        "W": (4.4, 0.8, t(lang, "世界 $W$\n（追跡の原点）", "World $W$\n(tracking's origin)"), WORLD),
    }
    for x, y, text, colour in nodes.values():
        box(ax, x, y, 2.1, 0.95, text, colour, size=9)
    arrow(ax, (2.25, 3.6), (3.35, 3.6), BOARD, "$T_{B \\to C}$", (0, 0.32))
    arrow(ax, (5.45, 3.6), (6.75, 3.6), HEAD, "$X = T_{C \\to H}$", (0, 0.32))
    arrow(ax, (7.6, 3.12), (5.3, 1.05), HEAD, "$T_{H \\to W}$", (0.45, 0.2))
    arrow(ax, (1.4, 3.12), (3.5, 1.05), WORLD, "$T_{B \\to W}$", (-0.45, 0.2), ls="--")
    ax.text(4.0, 4.42, t(lang, "PnP（画像とレンズから）", "PnP (from the image and lens)"), ha="right", fontsize=8.5, color=BOARD)
    ax.text(6.0, 4.42, t(lang, "求めたい（固定・未知）", "wanted (fixed, unknown)"), ha="left", fontsize=8.5, color=HEAD)
    ax.text(8.0, 1.9, t(lang, "グラスの追跡\n（毎フレーム）", "glasses' tracking\n(every frame)"), ha="center", fontsize=8.5, color=HEAD)
    ax.text(1.0, 1.9, t(lang, "どの回でも同じ\n（未知）", "the same every view\n(unknown)"), ha="center", fontsize=8.5, color=WORLD)
    save(fig, "frames", lang)


def distort(x, y, k1, k2, p1, p2, k3):
    r2 = x * x + y * y
    radial = 1 + r2 * (k1 + r2 * (k2 + r2 * k3))
    return x * radial + 2 * p1 * x * y + p2 * (r2 + 2 * x * x), y * radial + p1 * (r2 + 2 * y * y) + 2 * p2 * x * y


# 3. The pinhole and the distortion
def fig_lens(lang):
    fig, (a, b) = plt.subplots(1, 2, figsize=(9.4, 3.6), gridspec_kw={"width_ratios": [1.15, 1]})
    for ax in (a, b):
        ax.set_axis_off()
        ax.set_aspect("equal")
    # (a) side view: centre O, image plane at f, a point P at depth Z
    a.set_xlim(-0.6, 6.4)
    a.set_ylim(-1.7, 2.3)
    a.plot([0, 6.2], [0, 0], color=GREY, lw=1, ls="--")
    a.plot([1.6, 1.6], [-1.4, 1.6], color=CAMERA, lw=2.2)
    a.plot(0, 0, "o", color=INK, ms=5)
    a.text(-0.1, -0.3, "$O$", ha="right", fontsize=11)
    P = (5.6, 1.9)
    p = (1.6, 1.9 * 1.6 / 5.6)
    a.plot([0, P[0]], [0, P[1]], color=INK, lw=1)
    a.plot(*P, "o", color=BOARD, ms=6)
    a.text(P[0] + 0.1, P[1] - 0.3, "$P=(X,Y,Z)$", fontsize=10.5, ha="center", va="top")
    a.plot(*p, "o", color=CAMERA, ms=5)
    a.text(p[0] - 0.12, p[1] + 0.12, "$p$", fontsize=11, ha="right")
    a.annotate("", (1.6, -1.15), (0, -1.15), arrowprops=dict(arrowstyle="<->", color=INK, lw=1))
    a.text(0.8, -1.45, "$f$", ha="center", fontsize=11)
    a.annotate("", (5.6, -0.75), (0, -0.75), arrowprops=dict(arrowstyle="<->", color=GREY, lw=1))
    a.text(3.6, -1.05, "$Z$", ha="center", fontsize=11, color=GREY)
    a.text(1.75, 1.55, t(lang, "像の面", "image plane"), fontsize=9, color=CAMERA)
    a.text(6.2, 0.12, t(lang, "光軸", "optical axis"), fontsize=9, color=GREY, ha="right")
    a.text(1.75, -0.28, "$(c_x, c_y)$", fontsize=9.5, color=CAMERA)
    a.set_title(t(lang, "(a) ピンホール：$u = f_x X/Z + c_x$", "(a) Pinhole: $u = f_x X/Z + c_x$"), fontsize=10)
    # (b) the measured lens on a grid over the frame (exaggerated 4x to be seen)
    k = np.array([-0.0312, -0.0564, 0.0033, -0.0016, 0.158]) * 4
    fx, fy, cx, cy = 870.2, 872.9, 632.7, 364.6
    for xs, ys in grid_lines(WIDTH, HEIGHT, 8, 5):
        b.plot(xs, ys, color="#c9c9c9", lw=0.8)
        xn, yn = (np.array(xs) - cx) / fx, (np.array(ys) - cy) / fy
        xd, yd = distort(xn, yn, *k)
        b.plot(xd * fx + cx, yd * fy + cy, color=CAMERA, lw=1.2)
    b.add_patch(Rectangle((0, 0), WIDTH, HEIGHT, fill=False, ec=INK, lw=1))
    b.set_xlim(-60, WIDTH + 60)
    b.set_ylim(HEIGHT + 60, -60)
    b.set_title(t(lang, "(b) 歪み：灰＝歪みなし、青＝測った値の 4 倍", "(b) Distortion: grey none, blue 4× the measured"), fontsize=10)
    fig.tight_layout()
    save(fig, "lens", lang)


def grid_lines(w, h, nx, ny, samples=40):
    lines = []
    for i in range(nx + 1):
        x = w * i / nx
        lines.append(([x] * samples, list(np.linspace(0, h, samples))))
    for j in range(ny + 1):
        y = h * j / ny
        lines.append((list(np.linspace(0, w, samples)), [y] * samples))
    return lines


# 4. The ChArUco board and its corners
def fig_charuco(lang):
    board = cv2.aruco.CharucoBoard((COLUMNS, ROWS), SQUARE_MM, SQUARE_MM * 7 / 9,
                                   cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_5X5_100))
    px = 60
    image = board.generateImage((COLUMNS * px, ROWS * px), marginSize=0)
    fig, ax = plt.subplots(figsize=(6.4, 4.0))
    ax.imshow(image, cmap="gray", extent=(0, COLUMNS, ROWS, 0))
    ax.set_axis_off()
    for i in range((COLUMNS - 1) * (ROWS - 1)):
        x, y = i % (COLUMNS - 1) + 1, i // (COLUMNS - 1) + 1
        ax.plot(x, y, "o", ms=7, mfc="#e03c31", mec="white", mew=1.2)
        ax.text(x + 0.08, y - 0.1, str(i), fontsize=7, color="#e03c31", weight="bold",
                bbox=dict(fc="white", ec="none", pad=0.4, alpha=0.85))
    ax.set_title(t(lang, "7×5 マス・1 マス 33 mm・DICT_5X5_100。赤：内側の角 24 点（番号は ID）",
                   "7×5 squares of 33 mm, DICT_5X5_100. Red: the 24 inner corners (ID)"), fontsize=9.5)
    save(fig, "charuco", lang)


def project_target(target, lens, bx, by):
    x0f, y0f, turn, tip, z0 = target
    fx, fy, cx, cy = lens
    x0 = (x0f * WIDTH - cx) / fx * z0
    y0 = (y0f * HEIGHT - cy) / fy * z0
    turn, tip = np.radians(turn), np.radians(tip)
    px, py = bx - COLUMNS * SQUARE_MM / 2, by - ROWS * SQUARE_MM / 2
    x1, z1 = px * np.cos(turn), px * np.sin(turn)
    y = y0 + py * np.cos(tip) + z1 * np.sin(tip)
    z = z0 - py * np.sin(tip) + z1 * np.cos(tip)
    x = x0 + x1
    return fx * x / z + cx, fy * y / z + cy


def outline(target, lens):
    w, h = COLUMNS * SQUARE_MM, ROWS * SQUARE_MM
    corners = [(0, 0), (w, 0), (w, h), (0, h)]
    return [project_target(target, lens, x, y) for x, y in corners]


# 5. The 15 places the app asks for
def fig_targets(lang):
    f = WIDTH / 2 / np.tan(np.radians(GUESS_FOV_DEG / 2))
    lens = (f, f, WIDTH / 2, HEIGHT / 2)
    fig, axes = plt.subplots(1, 3, figsize=(10.0, 2.55))
    groups = [(range(0, 5), t(lang, "1–5：中央で傾ける", "1–5: tilted, in the middle")),
              (range(5, 13), t(lang, "6–13：四隅と四辺", "6–13: corners and edges")),
              (range(13, 15), t(lang, "14–15：遠くと近く", "14–15: far and near"))]
    colours = ["#1f6fb4", "#c2571a", "#2e8b57", "#6b4fa0", "#b8860b", "#d62728", "#17becf", "#8c564b"]
    for ax, (indices, title) in zip(axes, groups):
        ax.add_patch(Rectangle((0, 0), WIDTH, HEIGHT, fc="#fafafa", ec=INK, lw=1))
        for n, i in enumerate(indices):
            poly = outline(TARGETS[i], lens)
            ax.add_patch(Polygon(poly, closed=True, fill=False, ec=colours[n % len(colours)], lw=1.5))
            cxp = np.mean([p[0] for p in poly])
            cyp = np.mean([p[1] for p in poly])
            if len(indices) > 5:
                ax.text(cxp, cyp, str(i + 1), ha="center", va="center", fontsize=8, color=colours[n % len(colours)])
        ax.set_xlim(-20, WIDTH + 20)
        ax.set_ylim(HEIGHT + 20, -20)
        ax.set_aspect("equal")
        ax.set_axis_off()
        ax.set_title(title, fontsize=9.5)
    fig.tight_layout()
    save(fig, "targets", lang)


# 6. Why the board must be tilted: focal length against distance
def fig_tilt(lang):
    fig, axes = plt.subplots(1, 2, figsize=(8.6, 2.9))
    f = 870.0
    cases = [(0, 0), (35, 0)]
    titles = [t(lang, "(a) 正面向き：2 つの組が同じ像", "(a) Facing the camera: the same image"),
              t(lang, "(b) 35° 傾ける：像が違う", "(b) Tilted 35°: the images differ")]
    for ax, (turn, tip), title in zip(axes, cases, titles):
        ax.add_patch(Rectangle((0, 0), WIDTH, HEIGHT, fc="#fafafa", ec=INK, lw=1))
        for scale, colour, ls, label in [(1.0, CAMERA, "-", "$f,\\ Z$"), (1.3, HEAD, "--", "$1.3f,\\ 1.3Z$")]:
            lens = (f * scale, f * scale, WIDTH / 2, HEIGHT / 2)
            target = (0.5, 0.5, turn, tip, 520 * scale)
            poly = grid_of(target, lens)
            for seg in poly:
                ax.plot(*zip(*seg), color=colour, lw=1.3 if ls == "-" else 1.6, ls=ls)
            ax.plot([], [], color=colour, ls=ls, label=label)
        ax.set_xlim(250, 1030)
        ax.set_ylim(620, 100)
        ax.set_aspect("equal")
        ax.set_axis_off()
        ax.set_title(title, fontsize=9.5)
        ax.legend(loc="lower right", fontsize=8.5, frameon=False)
    fig.tight_layout()
    save(fig, "tilt", lang)


def grid_of(target, lens):
    w, h = COLUMNS * SQUARE_MM, ROWS * SQUARE_MM
    segs = []
    for c in range(COLUMNS + 1):
        segs.append([project_target(target, lens, c * SQUARE_MM, y) for y in np.linspace(0, h, 2)])
    for r in range(ROWS + 1):
        segs.append([project_target(target, lens, x, r * SQUARE_MM) for x in np.linspace(0, w, 2)])
    return segs


# 7. The two poses a flat board can have (IPPE)
def fig_ippe(lang):
    fig, (a, b) = plt.subplots(1, 2, figsize=(9.0, 3.0), gridspec_kw={"width_ratios": [1.1, 1]})
    # (a) seen from above: the camera, the line of sight, two boards turned +-25 deg
    a.set_axis_off()
    a.set_aspect("equal")
    a.set_xlim(-0.4, 6.2)
    a.set_ylim(-1.6, 1.6)
    a.add_patch(Polygon([(0, 0), (-0.35, 0.22), (-0.35, -0.22)], fc=CAMERA, ec=CAMERA))
    a.plot([0, 5.8], [0, 0], color=GREY, ls="--", lw=1)
    for sign, colour, ls in [(1, BOARD, "-"), (-1, HEAD, "--")]:
        ang = np.radians(25 * sign)
        cx = 4.2
        a.plot([cx - 1.1 * np.sin(ang), cx + 1.1 * np.sin(ang)], [-1.1 * np.cos(ang), 1.1 * np.cos(ang)], color=colour, lw=3, ls=ls)
    a.text(4.75, 1.35, "+25°", color=BOARD, ha="left", fontsize=9.5)
    a.text(3.65, 1.35, "−25°", color=HEAD, ha="right", fontsize=9.5)
    a.text(0.2, 0.25, t(lang, "カメラ", "camera"), fontsize=9, color=CAMERA)
    a.set_title(t(lang, "(a) 上から見た 2 つの姿勢", "(a) The two poses, from above"), fontsize=9.5)
    # (b) their images, near and far
    b.set_axis_off()
    b.set_aspect("equal")
    f = 870.0
    lens = (f, f, WIDTH / 2, HEIGHT / 2)
    for k, (dist, dx) in enumerate([(350, -260), (1500, 330)]):
        for sign, colour, ls in [(1, BOARD, "-"), (-1, HEAD, "--")]:
            poly = outline((0.5, 0.5, 25 * sign, 0, dist), lens)
            poly = [(x + dx, y) for x, y in poly]
            b.add_patch(Polygon(poly, closed=True, fill=False, ec=colour, lw=1.6, ls=ls))
        b.text(WIDTH / 2 + dx, 650, t(lang, f"{dist / 10:.0f} cm", f"{dist / 10:.0f} cm"), ha="center", fontsize=9.5)
    b.set_xlim(100, 1180)
    b.set_ylim(700, 40)
    b.set_title(t(lang, "(b) 像：遠いと見分けにくい", "(b) Their images: alike when far"), fontsize=9.5)
    fig.tight_layout()
    save(fig, "ippe", lang)


# 8. Hand-eye: two views of a board that stands still
def fig_handeye(lang):
    fig, ax = blank(8.6, 4.0)
    ax.set_xlim(0, 9.6)
    ax.set_ylim(0, 4.5)
    box(ax, 1.4, 3.6, 1.7, 0.75, t(lang, "頭 $H_i$", "Head $H_i$"), HEAD)
    box(ax, 1.4, 0.9, 1.7, 0.75, t(lang, "頭 $H_j$", "Head $H_j$"), HEAD)
    box(ax, 4.6, 3.6, 1.7, 0.75, t(lang, "カメラ $C_i$", "Camera $C_i$"), CAMERA)
    box(ax, 4.6, 0.9, 1.7, 0.75, t(lang, "カメラ $C_j$", "Camera $C_j$"), CAMERA)
    box(ax, 8.1, 2.25, 2.0, 0.9, t(lang, "ボード $B$\n（動かない）", "Board $B$\n(stands still)"), BOARD)
    arrow(ax, (3.75, 3.6), (2.25, 3.6), HEAD, "$X$", (0, 0.28))
    arrow(ax, (3.75, 0.9), (2.25, 0.9), HEAD, "$X$", (0, -0.28))
    arrow(ax, (1.4, 3.22), (1.4, 1.28), HEAD, "$A = H_j^{-1} H_i$", (-0.05, 0))
    arrow(ax, (4.6, 3.22), (4.6, 1.28), CAMERA, "$B = B_j B_i^{-1}$", (0.05, 0))
    arrow(ax, (7.1, 2.55), (5.45, 3.45), BOARD, "$B_i$", (0.1, 0.3))
    arrow(ax, (7.1, 1.95), (5.45, 1.05), BOARD, "$B_j$", (0.1, -0.3))
    ax.text(3.0, 2.25, "$A\\,X = X\\,B$", fontsize=15, ha="center", va="center", color=INK)
    ax.text(3.0, 4.35, t(lang, "$H_i X B_i = H_j X B_j$（ボードの世界の位置は同じ）",
                         "$H_i X B_i = H_j X B_j$ (the board is at one place in the world)"), ha="center", fontsize=9.5)
    save(fig, "handeye", lang)


# 9. Turned about one axis only, the camera's offset along it is not decided
def fig_axis(lang):
    fig, ax = blank(6.6, 3.4)
    ax.set_xlim(-3.2, 3.6)
    ax.set_ylim(-1.9, 1.9)
    ax.plot([0, 0], [-1.8, 1.8], color=INK, lw=1.2, ls="-.")
    ax.add_patch(Arc((0, 1.45), 1.6, 0.45, theta1=200, theta2=340, color=HEAD, lw=2))
    ax.annotate("", (0.75, 1.34), (0.6, 1.28), arrowprops=dict(arrowstyle="-|>", color=HEAD, lw=2))
    ax.text(0.95, 1.5, t(lang, "首を左右に振るだけ", "only shaking the head"), color=HEAD, fontsize=9.5)
    ax.add_patch(FancyBboxPatch((-1.0, -0.35), 2.0, 0.7, boxstyle="round,pad=0.02,rounding_size=0.2", fc=LIGHT, ec=HEAD, lw=1.6))
    ax.text(-0.5, 0, t(lang, "頭", "head"), ha="center", va="center", color=HEAD)
    for k, y in enumerate([-1.2, -0.55, 0.55, 1.05]):
        ax.add_patch(Rectangle((1.05, y - 0.12), 0.32, 0.24, fc=CAMERA if k == 1 else "white", ec=CAMERA, lw=1.3,
                               ls="-" if k == 1 else "--"))
    ax.annotate("", (1.6, 1.15), (1.6, -1.3), arrowprops=dict(arrowstyle="<->", color=CAMERA, lw=1.2))
    ax.text(1.75, -0.1, t(lang, "カメラがこの軸に沿って\nどこにあっても\nボードは同じ場所に戻る",
                          "wherever the camera is\nalong this axis, the board\nlands on the same place"),
            color=CAMERA, fontsize=9, va="center")
    ax.text(-0.15, -1.75, t(lang, "回転の軸", "axis of turn"), ha="right", fontsize=9)
    save(fig, "axis", lang)



def axes_mark(ax, x, y, colour, label, size=0.35):
    """A small frame: x to the right and y up, with its name."""
    arrow(ax, (x, y), (x + size, y), colour, lw=1.3)
    arrow(ax, (x, y), (x, y + size), colour, lw=1.3)
    ax.text(x - 0.08, y - 0.12, label, ha="right", va="top", fontsize=9, color=colour)


def head_shape(ax, x, y, colour, name):
    """A head seen from above-ish: an oval with the glasses' camera (a small box) on its front."""
    ax.add_patch(FancyBboxPatch((x - 0.8, y - 0.5), 1.6, 1.0, boxstyle="round,pad=0.02,rounding_size=0.4",
                                fc="white", ec=HEAD, lw=1.6))
    ax.text(x - 0.45, y, name, ha="center", va="center", fontsize=9.5, color=HEAD)
    ax.plot([x - 0.08], [y], "o", color=HEAD, ms=4)
    ax.add_patch(Rectangle((x + 0.62, y - 0.14), 0.3, 0.28, fc=CAMERA, ec=CAMERA))
    return (x, y), (x + 0.77, y)


# 10. The hand-eye transforms as a scene: the board stands still, the head moves, the camera rides on the head
def fig_handeye_scene(lang):
    fig, ax = blank(9.2, 5.6)
    ax.set_xlim(-0.4, 9.4)
    ax.set_ylim(-1.75, 4.45)
    # The world and the wall with the board
    axes_mark(ax, 0.2, 0.2, WORLD, t(lang, "世界 $W$", "world $W$"))
    ax.add_patch(Rectangle((8.3, 0.3), 0.18, 3.6, fc=LIGHT, ec=GREY))
    ax.add_patch(Rectangle((8.05, 1.45), 0.25, 1.3, fc=BOARD, ec=BOARD))
    ax.text(8.39, 4.0, t(lang, "壁", "wall"), ha="center", fontsize=9, color=GREY)
    board = (8.05, 2.1)
    ax.text(7.85, 1.3, t(lang, "ボード\n（動かない）", "board\n(stands still)"), ha="center", va="top", fontsize=9, color=BOARD)
    for hx, hy, i in [(2.9, 3.1, "i"), (3.6, 1.05, "j")]:
        head, camera = head_shape(ax, hx, hy, HEAD, t(lang, f"頭 ${i}$", f"head ${i}$"))
        arrow(ax, board, (camera[0] + 0.15, camera[1]), BOARD, f"$B_{i}$", (0.0, 0.25 if i == "i" else -0.25))
        arrow(ax, (camera[0] - 0.15, camera[1]), (hx - 0.05, hy), CAMERA, "$X$", (0.0, 0.25))
        arrow(ax, (hx - 0.8, hy - 0.1), (0.25, 0.3), HEAD, f"$H_{i}$", (-0.25, 0.2 if i == "i" else -0.25), rad=0.15 if i == "i" else -0.1)
    ax.text(4.3, 4.05, t(lang, "青い箱：頭に固定されたカメラ。$X$ は頭を動かしても変わらない",
                          "blue box: the camera fixed on the head; $X$ does not change as the head moves"),
            ha="center", fontsize=9, color=CAMERA)
    # The derivation
    lines = [
        (t(lang, "① 矢印は「その座標の点を、矢印の先の座標に移す」変換：", "① Each arrow maps points in its tail's axes to its head's:"), INK),
        (t(lang, "    ボード → カメラ ($B$) → 頭 ($X$) → 世界 ($H$)", "    board → camera ($B$) → head ($X$) → world ($H$)"), INK),
        (t(lang, "② どちらの頭の位置から辿っても、同じボード（世界で動かない）に着く：$H_i\\,X\\,B_i = H_j\\,X\\,B_j$",
           "② Either way round, it ends at the same board, which stands still: $H_i\\,X\\,B_i = H_j\\,X\\,B_j$"), INK),
        (t(lang, "③ 左から $H_j^{-1}$、右から $B_i^{-1}$ を掛けると：$(H_j^{-1} H_i)\\,X = X\\,(B_j B_i^{-1})$、つまり $A\\,X = X\\,B$",
           "③ Times $H_j^{-1}$ on the left and $B_i^{-1}$ on the right: $(H_j^{-1} H_i)\\,X = X\\,(B_j B_i^{-1})$, i.e. $A\\,X = X\\,B$"), INK),
        (t(lang, "    $A$：頭の動き（頭の追跡から）　$B$：カメラの動き（ボードの写り方から）　$X$：求めたいもの",
           "    $A$: the head's motion (head tracking)   $B$: the camera's motion (from the board)   $X$: wanted"), INK),
    ]
    for k, (text, colour) in enumerate(lines):
        ax.text(-0.3, -0.35 - k * 0.33, text, fontsize=9.5, color=colour, va="center")
    save(fig, "handeye_scene", lang)


# 11. From a point in the world to a pixel: what each calibration finds
def fig_projection(lang):
    fig, ax = blank(9.4, 3.9)
    ax.set_xlim(-0.2, 10.4)
    ax.set_ylim(-0.55, 3.75)
    top, bottom = 2.75, 0.75
    box(ax, 0.75, 1.75, 1.4, 0.95, t(lang, "世界の点\n$\\mathbf{p}_W$（3 次元）", "point in the world\n$\\mathbf{p}_W$ (3-D)"), WORLD)
    box(ax, 3.05, 1.75, 1.35, 0.95, t(lang, "頭の座標\n$\\mathbf{p}_H$", "head's axes\n$\\mathbf{p}_H$"), HEAD)
    box(ax, 5.45, top, 1.45, 0.8, t(lang, "カメラの座標\n$\\mathbf{p}_C$", "camera's axes\n$\\mathbf{p}_C$"), CAMERA)
    box(ax, 8.55, top, 2.6, 0.8, t(lang, "カメラ画像の画素 $(u, v)$\n（2 次元）", "pixel in the camera's image\n$(u, v)$ (2-D)"), CAMERA)
    box(ax, 5.45, bottom, 1.45, 0.8, t(lang, "目の座標\n$\\mathbf{p}_E$", "eye's axes\n$\\mathbf{p}_E$"), HEAD)
    box(ax, 8.55, bottom, 2.6, 0.8, t(lang, "表示の画素 $(x, y)$\n（2 次元、片目ずつ）", "pixel on the display\n$(x, y)$ (2-D, per eye)"), HEAD)
    arrow(ax, (1.47, 1.75), (2.36, 1.75), HEAD, "$H^{-1}$", (0, 0.25))
    arrow(ax, (3.73, 1.95), (4.71, top), CAMERA, "$X^{-1}$", (-0.15, 0.2))
    arrow(ax, (6.19, top), (7.23, top), CAMERA, "$K,\\ \\mathbf{d}$", (0, 0.27))
    arrow(ax, (3.73, 1.55), (4.71, bottom), HEAD, "$E$", (-0.15, -0.2))
    arrow(ax, (6.19, bottom), (7.23, bottom), HEAD, t(lang, "投影", "projection"), (0, -0.27))
    notes = [
        (1.9, 1.15, t(lang, "頭の追跡", "head tracking"), HEAD),
        (4.0, 3.45, t(lang, "② 手眼校正", "② hand–eye"), CAMERA),
        (6.7, 3.45, t(lang, "① レンズの校正", "① lens"), CAMERA),
        (4.7, 0.05, t(lang, "③ 表示の校正（AURA ではシステム）", "③ display (the system's on AURA)"), HEAD),
    ]
    for x, y, text, colour in notes:
        ax.text(x, y, text, ha="center", fontsize=9, color=colour)
    ax.text(8.55, 1.75, t(lang, "カメラで見た物を表示に重ねる：\n上の列を逆にたどって $\\mathbf{p}_W$ を求め、\n下の列で表示に描く",
                          "To overlay what the camera sees:\nwalk the top row back to $\\mathbf{p}_W$,\nthen draw it by the bottom row"),
            ha="center", va="center", fontsize=8.8, color=INK)
    save(fig, "projection", lang)

FIGURES = [fig_overview, fig_frames, fig_lens, fig_charuco, fig_targets, fig_tilt, fig_ippe, fig_handeye, fig_axis, fig_handeye_scene, fig_projection]


def main():
    langs = sys.argv[1:] or ["ja", "en"]
    for lang in langs:
        setup(lang)
        for make in FIGURES:
            make(lang)
    print("wrote", OUT)


if __name__ == "__main__":
    main()
