"""Figures drawn as 3-D sketches (an oblique view), in the manner of ARToolKit's "Coordinate Systems" page: every
coordinate system is drawn where it is, with its named axes, and every arrow between two of them is one transform with
one equation. Used by make_figures.py (and PuckPhone's figure script).

World axes of the sketches: x right, y up, z toward the viewer; a point farther away is drawn up and to the right.
"""
import numpy as np
from matplotlib.patches import Circle, FancyArrowPatch, Polygon

import make_figures as m

DEPTH_SCALE = 0.5
DEPTH_ANGLE = np.radians(35)
UP = np.array([0.0, 1.0, 0.0])
FINGER = "#b8860b"


def flat(p):
    """A 3-D point of the sketch to the page."""
    p = np.asarray(p, dtype=float)
    return np.array([p[0] - DEPTH_SCALE * p[2] * np.cos(DEPTH_ANGLE), p[1] - DEPTH_SCALE * p[2] * np.sin(DEPTH_ANGLE)])


def unit(v):
    v = np.asarray(v, dtype=float)
    return v / np.linalg.norm(v)


def camera_axes(ahead):
    """OpenCV's camera axes for a camera looking [ahead]: x right, y down, z ahead (columns)."""
    z = unit(ahead)
    x = unit(np.cross(z, UP))
    return np.column_stack([x, np.cross(z, x), z])


def head_axes(ahead):
    """Jetpack XR's head axes for a head facing [ahead]: x right, y up, z back (columns)."""
    z = -unit(ahead)
    x = unit(np.cross(UP, z))
    return np.column_stack([x, np.cross(z, x), z])


def line(ax, a, b, colour, lw=1.2, ls="-", alpha=1.0):
    pa, pb = flat(a), flat(b)
    ax.plot([pa[0], pb[0]], [pa[1], pb[1]], color=colour, lw=lw, ls=ls, alpha=alpha, solid_capstyle="round")


def arrow(ax, a, b, colour, text=None, offset=(0, 0), lw=1.8, ls="-", rad=0.0, size=10):
    """One transform: from the frame at [a] to the frame at [b] (3-D points), with its name."""
    pa, pb = flat(a), flat(b)
    ax.add_patch(FancyArrowPatch(tuple(pa), tuple(pb), arrowstyle="-|>", mutation_scale=15, color=colour, lw=lw, ls=ls,
                                 connectionstyle=f"arc3,rad={rad}", shrinkA=6, shrinkB=6))
    if text:
        mid = (pa + pb) / 2 + np.array(offset)
        ax.text(mid[0], mid[1], text, ha="center", va="center", fontsize=size, color=colour,
                bbox=dict(fc="white", ec="none", pad=1.0, alpha=0.9))


def text(ax, p, words, colour=m.INK, dx=0.0, dy=0.0, size=9, ha="center", va="center", weight="normal"):
    q = flat(p) + np.array([dx, dy])
    ax.text(q[0], q[1], words, ha=ha, va=va, fontsize=size, color=colour, fontweight=weight, linespacing=1.3)


def triad(ax, origin, axes, names, colour, length=0.55, size=9):
    """A coordinate system: its origin and three named axes (the columns of [axes])."""
    o = np.asarray(origin, dtype=float)
    for k in range(3):
        tip = o + axes[:, k] * length
        pa, pt = flat(o), flat(tip)
        ax.add_patch(FancyArrowPatch(tuple(pa), tuple(pt), arrowstyle="-|>", mutation_scale=9, color=colour, lw=1.3,
                                     shrinkA=0, shrinkB=0))
        q = flat(o + axes[:, k] * (length + 0.17))
        ax.text(q[0], q[1], names[k], ha="center", va="center", fontsize=size - 1, color=colour)
    po = flat(o)
    ax.plot([po[0]], [po[1]], "o", color=colour, ms=3.5)


def quad(ax, corners, fc, ec, alpha=1.0, lw=1.2, ls="-"):
    ax.add_patch(Polygon([tuple(flat(c)) for c in corners], closed=True, fc=fc, ec=ec, alpha=alpha, lw=lw, ls=ls))


def rectangle(centre, right, down, half_w, half_h):
    c, r, d = (np.asarray(v, dtype=float) for v in (centre, right, down))
    return [c - r * half_w - d * half_h, c + r * half_w - d * half_h, c + r * half_w + d * half_h, c - r * half_w + d * half_h]


def board(ax, centre, right, down, half_w, half_h, colour=m.BOARD, squares=(5, 4)):
    """A calibration board (or film): a light square with a chequer of a few squares."""
    corners = rectangle(centre, right, down, half_w, half_h)
    quad(ax, corners, "white", colour, lw=1.4)
    nx, ny = squares
    r, d = np.asarray(right, dtype=float), np.asarray(down, dtype=float)
    top_left = corners[0]
    sw, sh = 2 * half_w / nx, 2 * half_h / ny
    for i in range(nx):
        for j in range(ny):
            if (i + j) % 2 == 0:
                a = top_left + r * sw * i + d * sh * j
                quad(ax, [a, a + r * sw, a + r * sw + d * sh, a + d * sh], colour, colour, alpha=0.55, lw=0)
    return corners


def write_lines(ax, x, y, lines, step=0.36, size=9.5):
    for k, (words, colour) in enumerate(lines):
        ax.text(x, y - k * step, words, fontsize=size, color=colour, va="center")


SKIN = "#f6e3d3"
SKIN_EDGE = "#b9805a"
HAIR = "#4a3b33"
SHIRT = "#cdd8e4"
SHIRT_EDGE = "#7d8fa3"
# A head and shoulders seen from the side, facing +x (units of the head's radius); smoothed by smooth() below
PROFILE = [(-0.55, -0.95), (-0.72, -0.55), (-0.88, -0.15), (-0.92, 0.3), (-0.75, 0.72), (-0.4, 1.0), (0.05, 1.1),
           (0.45, 1.0), (0.7, 0.75), (0.8, 0.45), (0.8, 0.3), (0.74, 0.2), (0.8, 0.08), (0.98, -0.17), (0.95, -0.24),
           (0.84, -0.28), (0.86, -0.4), (0.82, -0.47), (0.85, -0.55), (0.78, -0.66), (0.8, -0.78), (0.68, -0.9),
           (0.42, -0.95), (0.38, -1.25), (0.5, -1.45), (0.85, -1.62), (0.95, -1.95), (-1.15, -1.95), (-1.05, -1.55),
           (-0.72, -1.35), (-0.56, -1.15)]
SHIRT_LINE = [(0.4, -1.32), (0.5, -1.45), (0.85, -1.62), (0.95, -1.95), (-1.15, -1.95), (-1.05, -1.55), (-0.72, -1.35),
              (-0.55, -1.18), (-0.2, -1.22), (0.15, -1.32)]
HAIR_LINE = [(-0.72, -0.55), (-0.88, -0.15), (-0.92, 0.3), (-0.75, 0.72), (-0.4, 1.0), (0.05, 1.1), (0.45, 1.0),
             (0.64, 0.8), (0.5, 0.72), (0.15, 0.7), (-0.08, 0.5), (-0.04, 0.22), (-0.2, 0.2), (-0.4, 0.28),
             (-0.5, -0.1), (-0.6, -0.45)]


def smooth(points, closed=True, n=12):
    """A Catmull-Rom curve through [points]."""
    p = np.asarray(points, dtype=float)
    if closed:
        p = np.vstack([p[-1], p, p[0], p[1]])
    else:
        p = np.vstack([p[0], p, p[-1]])
    out = []
    for i in range(1, len(p) - 2):
        p0, p1, p2, p3 = p[i - 1], p[i], p[i + 1], p[i + 2]
        for t in np.linspace(0, 1, n, endpoint=False):
            out.append(0.5 * (2 * p1 + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t ** 2
                              + (-p0 + 3 * p1 - 3 * p2 + p3) * t ** 3))
    return out


def hull(points):
    """The convex hull of 2-D points (monotone chain)."""
    pts = sorted(map(tuple, points))
    def half(seq):
        out = []
        for p in seq:
            while len(out) >= 2 and (out[-1][0] - out[-2][0]) * (p[1] - out[-2][1]) - (out[-1][1] - out[-2][1]) * (p[0] - out[-2][0]) <= 0:
                out.pop()
            out.append(p)
        return out
    lower, upper = half(pts), half(reversed(pts))
    return lower[:-1] + upper[:-1]


def profile_head(ax, centre, size):
    """A head and shoulders seen from the side, facing right: returns where its eye and ear are."""
    from matplotlib.patches import Ellipse
    cx, cy = centre

    def to(pts):
        return [(cx + x * size, cy + y * size) for x, y in pts]

    ax.add_patch(Polygon(smooth(to(PROFILE)), closed=True, fc=SKIN, ec=SKIN_EDGE, lw=1.3))
    ax.add_patch(Polygon(smooth(to(SHIRT_LINE)), closed=True, fc=SHIRT, ec=SHIRT_EDGE, lw=1.2))
    ax.add_patch(Polygon(smooth(to(HAIR_LINE)), closed=True, fc=HAIR, ec=HAIR, lw=0.8))
    ear = np.array([cx - 0.2 * size, cy - 0.02 * size])
    ax.add_patch(Ellipse(tuple(ear), 0.2 * size, 0.34 * size, angle=-12, fc=SKIN, ec=SKIN_EDGE, lw=1.1))
    ax.plot(*zip(*smooth(to([(-0.16, 0.08), (-0.24, 0.04), (-0.24, -0.08), (-0.17, -0.1)]), closed=False)),
            color=SKIN_EDGE, lw=0.8)
    ax.plot(*zip(*smooth(to([(0.55, 0.31), (0.66, 0.34), (0.78, 0.32)]), closed=False)), color=HAIR, lw=1.8)
    ax.plot(*zip(*smooth(to([(0.6, 0.17), (0.68, 0.19), (0.74, 0.16)]), closed=False)), color="#3b2a20", lw=1.0)
    ax.plot(*zip(*smooth(to([(0.86, -0.25), (0.82, -0.22), (0.8, -0.18)]), closed=False)), color=SKIN_EDGE, lw=0.9)
    ax.plot(*zip(*smooth(to([(0.83, -0.47), (0.76, -0.47), (0.72, -0.45)]), closed=False)), color="#b5524a", lw=1.1)
    ax.plot(*zip(*smooth(to([(0.5, -0.9), (0.52, -1.05)]), closed=False)), color=SKIN_EDGE, lw=0.7, alpha=0.6)
    return np.array([cx + 0.68 * size, cy + 0.14 * size]), ear


def face(ax, c, h, r):
    """A head drawn at [c] with axes [h] (x right, y up, z back) and radius [r]: skin, hair, ears, eyes, nose, mouth."""
    x, y, back = h[:, 0], h[:, 1], h[:, 2]
    front = -back

    def on(dx, dy, dz):
        return c + x * dx * r + y * dy * r + front * dz * r

    def seen(n):
        return n[2] > -0.15

    def ring(dy, half_x, half_z, dz=0.0, n=40):
        return [flat(on(half_x * np.cos(t), dy, dz + half_z * np.sin(t))) for t in np.linspace(0, 2 * np.pi, n)]

    shoulders = (ring(-1.12, 0.8, 0.42, -0.1) + ring(-1.22, 1.3, 0.5, -0.1) + ring(-1.36, 1.6, 0.58, -0.1)
                 + ring(-1.6, 1.72, 0.62, -0.1) + ring(-2.0, 1.62, 0.6, -0.1))
    ax.add_patch(Polygon(hull(shoulders), closed=True, fc=SHIRT, ec=SHIRT_EDGE, lw=1.2, alpha=0.95))
    neck = ring(-0.55, 0.4, 0.4, -0.1) + ring(-1.25, 0.46, 0.44, -0.1)
    ax.add_patch(Polygon(hull(neck), closed=True, fc=SKIN, ec=SKIN_EDGE, lw=1.1))
    rim = []
    for t in np.linspace(0, 2 * np.pi, 48):
        for p in np.linspace(-np.pi / 2, np.pi / 2, 11):
            dy = 1.12 * np.sin(p)
            narrow = 1.0 - 0.22 * max(0.0, -np.sin(p))
            rim.append(flat(on(np.cos(t) * np.cos(p) * narrow * 0.92, dy, np.sin(t) * np.cos(p) * 0.98 * narrow)))
    ax.add_patch(Polygon(hull(rim), closed=True, fc=SKIN, ec=SKIN_EDGE, lw=1.3))
    cap = [flat(on(np.cos(t) * np.cos(p), 1.12 * np.sin(p), np.sin(t) * np.cos(p) * 0.95))
           for t in np.linspace(0, 2 * np.pi, 40) for p in np.linspace(np.radians(38), np.pi / 2, 6)]
    cap += [flat(on(np.cos(t) * 0.97, 0.45 - 0.75 * max(0.0, -np.sin(t)), np.sin(t) * 0.9)) for t in np.linspace(np.pi * 1.1, np.pi * 1.9, 20)]
    ax.add_patch(Polygon(hull(cap), closed=True, fc=HAIR, ec=HAIR, lw=1, alpha=0.92))
    from matplotlib.patches import Ellipse
    for side in (-1, 1):
        if seen(x * side):
            e = flat(on(side * 1.0, -0.05, 0.0))
            ax.add_patch(Ellipse(tuple(e), 0.16 * r, 0.32 * r, fc=SKIN, ec=SKIN_EDGE, lw=1.0))
    if seen(front):
        for side in (-1, 1):
            brow = [flat(on(side * a, 0.34, 0.88)) for a in (0.18, 0.42)]
            ax.plot(*zip(*brow), color=HAIR, lw=1.5)
        nose = [flat(on(0.02, 0.12, 0.97)), flat(on(0.05, -0.12, 1.1)), flat(on(0.0, -0.24, 1.12)), flat(on(-0.1, -0.26, 1.0))]
        ax.plot(*zip(*smooth(nose, closed=False)), color=SKIN_EDGE, lw=1.0)
        mouth = [flat(on(a, -0.52, 0.9)) for a in (-0.18, 0.0, 0.18)]
        ax.plot(*zip(*mouth), color="#b5524a", lw=1.3)
        chin = [flat(on(a, -0.95, 0.6)) for a in (-0.25, 0.0, 0.25)]
        ax.plot(*zip(*chin), color=SKIN_EDGE, lw=0.8, alpha=0.6)


def glasses(ax, centre, ahead, colour=m.HEAD, scale=1.0):
    """A head with glasses, facing [ahead]: returns the head's centre, the camera, and the left eye and display."""
    h = head_axes(ahead)
    x, y, back = h[:, 0], h[:, 1], h[:, 2]
    c = np.asarray(centre, dtype=float)
    r = 0.62 * scale
    face(ax, c, h, r)
    eyes = [c + x * s * 0.36 * r - back * 0.85 * r + y * 0.12 * r for s in (-1, 1)]
    displays = [e - back * 0.32 * r for e in eyes]
    for e in eyes:
        ax.plot(*flat(e), "o", color="#3b2a20", ms=3)
    for side, d in zip((-1, 1), displays):
        # A lens of sunglasses: a rounded, tinted shape with a dark rim; it is also the display
        lens = [flat(d + x * (0.3 * r * np.sign(np.cos(a)) * abs(np.cos(a)) ** 0.6)
                     + y * (0.19 * r * np.sign(np.sin(a)) * abs(np.sin(a)) ** 0.6 - 0.03 * r * (np.sin(a) < 0)))
                for a in np.linspace(0, 2 * np.pi, 36)]
        ax.add_patch(Polygon(lens, closed=True, fc="#33414f", ec="#1f1f1f", lw=1.8, alpha=0.55))
        line(ax, d + x * side * 0.3 * r + y * 0.12 * r, c + x * side * 0.99 * r + y * 0.12 * r, "#1f1f1f", lw=2.0)
    bridge = [displays[0] + x * 0.3 * r + y * 0.1 * r, (displays[0] + displays[1]) / 2 + y * 0.16 * r,
              displays[1] - x * 0.3 * r + y * 0.1 * r]
    ax.plot(*zip(*[flat(b) for b in bridge]), color="#1f1f1f", lw=2.0)
    line(ax, displays[0] - x * 0.3 * r + y * 0.19 * r, displays[1] + x * 0.3 * r + y * 0.19 * r, "#1f1f1f", lw=2.2)
    camera = c - back * 1.2 * r + y * 0.27 * r
    cam = camera_axes(ahead)
    quad(ax, rectangle(camera, cam[:, 0], cam[:, 1], 0.12 * r, 0.09 * r), m.CAMERA, m.CAMERA)
    return c, camera, eyes[0], displays[0]


def fig_camera_model(lang):
    """Board -> camera -> ideal image plane -> observed pixels, as ARToolKit's figure of its coordinate systems."""
    t = m.t
    fig, ax = m.blank(9.4, 6.4)
    ax.set_xlim(-0.6, 11.2)
    ax.set_ylim(-2.6, 5.4)
    cam_pos = np.array([6.2, 3.6, 0.0])
    b0 = np.array([1.6, 0.0, 0.4])
    look = unit(b0 - cam_pos)
    cam = camera_axes(look)
    # The board, lying on a table
    board(ax, b0, (1, 0, 0), (0, 0, 1), 1.0, 0.75)
    b_axes = np.column_stack([[1, 0, 0], [0, 0, 1], [0, -1, 0]])
    origin_b = b0 + np.array([-1.0, 0, -0.75])
    triad(ax, origin_b, b_axes, ["$X_B$", "$Y_B$", "$Z_B$"], m.BOARD, length=0.6)
    text(ax, origin_b, t(lang, "ボードの座標", "board's axes"), m.BOARD, dx=-0.55, dy=0.35, ha="right")
    # The camera and its axes
    pc = flat(cam_pos)
    ax.add_patch(Circle(tuple(pc), 0.12, fc=m.INK, ec=m.INK))
    triad(ax, cam_pos, cam, ["$X_C$", "$Y_C$", "$Z_C$"], m.INK, length=0.8)
    text(ax, cam_pos, t(lang, "カメラの座標\n（レンズの中心が原点）", "camera's axes\n(origin at the lens's centre)"),
         m.INK, dx=0.25, dy=0.55, ha="left")
    # The ideal image plane, at z = 1 in front of the camera (drawn larger)
    f = 1.6
    plane_c = cam_pos + look * f
    corners = rectangle(plane_c, cam[:, 0], cam[:, 1], 0.9, 0.62)
    quad(ax, corners, "#eaf6ea", "#2e9d4f", alpha=0.7, lw=1.4)
    tl = corners[0]
    triad_plane = np.column_stack([cam[:, 0], cam[:, 1], look])
    for k, name in enumerate(["$x$", "$y$"]):
        tip = tl + triad_plane[:, k] * 0.55
        ax.add_patch(FancyArrowPatch(tuple(flat(tl)), tuple(flat(tip)), arrowstyle="-|>", mutation_scale=9, color="#2e9d4f", lw=1.3))
        text(ax, tl + triad_plane[:, k] * 0.72, name, "#2e9d4f", size=10)
    text(ax, corners[3], t(lang, "理想の像の面\n（歪みなし、$z = 1$）", "ideal image plane\n(no distortion, $z = 1$)"),
         "#2e9d4f", dx=-0.25, dy=-0.1, ha="right")
    # A point of the board, its ray, and where it meets the plane
    pb = b0 + np.array([0.55, 0, 0.35])
    ax.plot(*flat(pb), "o", color=m.BOARD, ms=6)
    text(ax, pb, "$\\mathbf{p}_B$", m.BOARD, dx=0.05, dy=-0.3)
    ray = pb - cam_pos
    pi = cam_pos + ray * (f / ray.dot(look))
    line(ax, pb, cam_pos, m.GREY, lw=0.9, ls="--")
    ax.plot(*flat(pi), "o", color="#2e9d4f", ms=6)
    text(ax, pi, "$(x, y)$", "#2e9d4f", dx=-0.45, dy=-0.05)
    # The observed image: pixels, with the lens's distortion
    shift = np.array([3.6, -2.0])
    obs = [flat(c) + shift for c in corners]
    bow = 0.12
    ax.add_patch(Polygon(obs, closed=True, fc="#fdeceb", ec="#c0392b", lw=1.4, alpha=0.8))
    for a, b in [(0, 1), (1, 2), (2, 3), (3, 0)]:
        mid = (obs[a] + obs[b]) / 2
        centre = sum(obs) / 4
        ax.plot([obs[a][0], mid[0] + (mid[0] - centre[0]) * bow, obs[b][0]],
                [obs[a][1], mid[1] + (mid[1] - centre[1]) * bow, obs[b][1]], color="#c0392b", lw=0.8, ls=":")
    for k, name in enumerate(["$u$", "$v$"]):
        d = flat(tl + triad_plane[:, k] * 0.55) - flat(tl)
        ax.add_patch(FancyArrowPatch(tuple(obs[0]), tuple(obs[0] + d), arrowstyle="-|>", mutation_scale=9, color="#c0392b", lw=1.3))
        q = obs[0] + d * 1.3
        ax.text(q[0], q[1], name, fontsize=10, color="#c0392b", ha="center", va="center")
    pd = flat(pi) + shift + np.array([0.12, -0.08])
    ax.plot(*pd, "o", color="#c0392b", ms=6)
    ax.text(pd[0] + 0.15, pd[1] - 0.28, "$(u, v)$", fontsize=10, color="#c0392b")
    q = obs[1] + np.array([0.15, 0.2])
    ax.text(q[0], q[1], t(lang, "写った画像の画素\n（歪みあり）", "pixels of the image taken\n(with distortion)"),
            fontsize=9, color="#c0392b", ha="left", va="bottom")
    ax.add_patch(FancyArrowPatch(tuple(flat(pi)), tuple(pd), arrowstyle="-|>", mutation_scale=13, color="#c0392b", lw=1.5,
                                 connectionstyle="arc3,rad=-0.35", shrinkA=5, shrinkB=5))
    # Each step with its equation
    n1 = flat(cam_pos) * 0.45 + flat(pb) * 0.55
    ax.text(n1[0] - 0.35, n1[1] + 0.15, "(a)", fontsize=10, color=m.BOARD)
    ax.text(flat(pi)[0] + 0.05, flat(pi)[1] + 0.25, "(b)", fontsize=10, color="#2e9d4f")
    mid = (flat(pi) + pd) / 2
    ax.text(mid[0] + 0.55, mid[1] + 0.25, "(c)", fontsize=10, color="#c0392b")
    write_lines(ax, -0.5, -1.35, [
        (t(lang, "(a) ボード → カメラ：$\\mathbf{p}_C = T_{B \\to C}\\, \\mathbf{p}_B$　（回転と平行移動。写った角から PnP で求める、§6）",
           "(a) board → camera: $\\mathbf{p}_C = T_{B \\to C}\\, \\mathbf{p}_B$   (a turn and a shift; PnP from the corners seen, §6)"), m.BOARD),
        (t(lang, "(b) カメラ → 理想の像：$x = X_C / Z_C,\\ y = Y_C / Z_C$　（透視投影。ここで奥行き $Z_C$ が失われる、§3.1）",
           "(b) camera → ideal image: $x = X_C / Z_C,\\ y = Y_C / Z_C$   (perspective; the depth $Z_C$ is lost here, §3.1)"), "#2e9d4f"),
        (t(lang, "(c) 理想の像 → 画素：歪み $(k_1 k_2 p_1 p_2 k_3)$ をかけ、$u = f_x x_d + c_x,\\ v = f_y y_d + c_y$（§3.2）",
           "(c) ideal image → pixels: distort by $(k_1 k_2 p_1 p_2 k_3)$, then $u = f_x x_d + c_x,\\ v = f_y y_d + c_y$ (§3.2)"), "#c0392b"),
    ])
    m.save(fig, "camera_model", lang)


def head_detail(ax, lang, ahead):
    """The glasses enlarged: head, camera, eye and display with the transforms between them."""
    t = m.t
    ax.set_axis_off()
    ax.set_aspect("equal")
    head, camera, eye, display = glasses(ax, np.zeros(3), ahead, scale=3.0)
    h = head_axes(ahead)
    triad(ax, head, h, ["$X_H$", "$Y_H$", "$Z_H$"], m.HEAD, length=0.7)
    triad(ax, camera, camera_axes(ahead), ["$X_C$", "$Y_C$", "$Z_C$"], m.CAMERA, length=0.6)
    triad(ax, eye, h, ["$X_E$", "", "$Z_E$"], "#8e5a2b", length=0.4, size=8.5)
    from_p = ahead * 3.2
    hit = eye + (from_p - eye) * ((display - eye).dot(ahead) / (from_p - eye).dot(ahead))
    line(ax, camera + (from_p - camera) * 0.55, camera, m.CAMERA, lw=0.9, ls="--")
    line(ax, eye + (from_p - eye) * 0.55, eye, m.HEAD, lw=0.9, ls="--")
    ax.plot(*flat(hit), "o", color=m.HEAD, ms=6)
    text(ax, hit, "$(x_s, y_s)$", m.HEAD, dx=0.0, dy=-0.4)
    text(ax, camera, t(lang, "カメラ $C$", "camera $C$"), m.CAMERA, dx=0.2, dy=0.95, size=9.5)
    text(ax, head, t(lang, "頭 $H$（グラスの中心）", "head $H$ (glasses' centre)"), m.HEAD, dx=0.6, dy=-1.1, size=9.5)
    text(ax, eye, t(lang, "目 $E$", "eye $E$"), "#8e5a2b", dx=-0.1, dy=-0.85, size=9.5)
    text(ax, display, t(lang, "表示 $S$", "display $S$"), m.INK, dx=-0.3, dy=-1.0, size=9.5)
    arrow(ax, camera, head + h[:, 1] * 0.25, m.CAMERA, "$X$", (0.25, 0.3), rad=-0.3)
    arrow(ax, head - h[:, 1] * 0.25, eye, "#8e5a2b", "$E$", (0.25, -0.3), lw=1.5, rad=0.25)
    arrow(ax, eye, hit, "#8e5a2b", "$Q$", (0.3, 0.25), lw=1.5)
    text(ax, from_p * 0.55, t(lang, "$\\mathbf{p}$ から", "from $\\mathbf{p}$"), m.GREY, dx=0.0, dy=0.3, size=9)
    ax.autoscale_view()


def fig_projection(lang):
    """The whole chain on AURA: board -> camera -> head -> eye -> display, as one sketch with the glasses enlarged."""
    t = m.t
    fig, ax = m.blank(9.8, 6.6)
    ax.set_xlim(-0.8, 7.6)
    ax.set_ylim(-3.1, 5.2)
    b0 = np.array([1.2, 3.0, -1.0])
    centre = np.array([5.6, 2.6, 0.8])
    ahead = unit(b0 - centre)
    head, camera, eye, _ = glasses(ax, centre, ahead, scale=0.8)
    across = unit(np.cross(UP, -ahead))
    corners = board(ax, b0, -across, (0, -1, 0), 0.75, 0.6)
    triad(ax, corners[0], np.column_stack([-across, [0, -1, 0], ahead]), ["$X_B$", "$Y_B$", "$Z_B$"], m.BOARD, length=0.5)
    text(ax, corners[3], t(lang, "ボード $B$", "board $B$"), m.BOARD, dx=0.0, dy=-0.4)
    w0 = np.array([2.2, 0.0, 1.0])
    triad(ax, w0, np.eye(3), ["$X_W$", "$Y_W$", "$Z_W$"], m.WORLD, length=0.6)
    text(ax, w0, t(lang, "世界 $W$（追跡の原点）", "world $W$ (tracking's origin)"), m.WORLD, dx=0.3, dy=-0.45, ha="left")
    pb = b0 + np.array([0, -0.2, 0.0])
    ax.plot(*flat(pb), "o", color=m.BOARD, ms=6)
    text(ax, pb, "$\\mathbf{p}$", m.BOARD, dx=-0.3, dy=0.0)
    line(ax, pb, camera, m.CAMERA, lw=0.9, ls="--", alpha=0.8)
    line(ax, pb, eye, m.HEAD, lw=0.9, ls="--", alpha=0.8)
    arrow(ax, pb + np.array([0.2, 0.35, 0.0]), camera, m.BOARD, "$T_{B \\to C}$", (0.0, 0.35))
    arrow(ax, head - np.array([0, 0.55, 0]), w0 + np.array([0.3, 0.3, 0]), m.WORLD, "$H$", (0.35, -0.1), rad=-0.15)
    text(ax, head, t(lang, "頭 $H$\n（右に拡大）", "head $H$\n(enlarged right)"), m.HEAD, dx=0.05, dy=0.95, size=9)
    detail = fig.add_axes([0.66, 0.36, 0.34, 0.6])
    head_detail(detail, lang, unit([-0.55, 0.0, 1.0]))
    write_lines(ax, -0.7, -1.45, [
        (t(lang, "カメラ：$(u, v) = \\pi_{K,\\mathbf{d}}\\left(T_{B \\to C}\\, \\mathbf{p}\\right)$　…… ① レンズ（図 2d）。3 次元 → 2 次元",
           "camera: $(u, v) = \\pi_{K,\\mathbf{d}}\\left(T_{B \\to C}\\, \\mathbf{p}\\right)$   ... ① the lens (Figure 2d); 3-D to 2-D"), m.CAMERA),
        (t(lang, "表示：$(x_s, y_s) \\cong Q\\; E\\; X\\; T_{B \\to C}\\, \\mathbf{p}$　…… ② $X$：カメラ → 頭、③ $E$：頭 → 目、$Q$：目 → 表示（透視投影）",
           "display: $(x_s, y_s) \\cong Q\\; E\\; X\\; T_{B \\to C}\\, \\mathbf{p}$   ... ② $X$: camera → head, ③ $E$: head → eye, $Q$: eye → display (perspective)"), m.HEAD),
        (t(lang, "　（Kato と Billinghurst [15] の $Q_{se}\\, T_{ec}\\, T_{cm}$ と同じ形。AURA では頭 $H$ を挟んで $T_{ec} = E\\,X$。③ はシステムが受け持つ）",
           "   (the form of Kato and Billinghurst's $Q_{se}\\, T_{ec}\\, T_{cm}$ [15]; on AURA, through the head, $T_{ec} = E\\,X$; ③ is the system's)"), m.INK),
        (t(lang, "頭の追跡 $H$ は、頭が動いても物を世界に止めておくために使う：$\\mathbf{p}_W = H\\, X\\, T_{B \\to C}\\, \\mathbf{p}$",
           "head tracking $H$ keeps things still in the world as the head moves: $\\mathbf{p}_W = H\\, X\\, T_{B \\to C}\\, \\mathbf{p}$"), m.WORLD),
    ], step=0.42)
    m.save(fig, "projection", lang)


def fig_handeye_scene(lang):
    """Hand-eye: a board on the wall, the head at two places, every transform an arrow."""
    t = m.t
    fig, ax = m.blank(9.6, 6.9)
    ax.set_xlim(-0.8, 11.8)
    ax.set_ylim(-3.1, 6.0)
    wall_z = -4.0
    quad(ax, [(0, 0, wall_z), (9.5, 0, wall_z), (9.5, 4.2, wall_z), (0, 4.2, wall_z)], "#f6f6f6", m.GREY, lw=1)
    line(ax, (0, 0, wall_z), (0, 0, 2.5), m.GREY, lw=1)
    line(ax, (9.5, 0, wall_z), (9.5, 0, 2.5), m.GREY, lw=1)
    text(ax, (9.5, 4.2, wall_z), t(lang, "壁", "wall"), m.GREY, dx=0.25, dy=0.15)
    b0 = np.array([6.6, 2.6, wall_z])
    corners = board(ax, b0, (1, 0, 0), (0, -1, 0), 0.85, 0.65)
    triad(ax, corners[0], np.column_stack([[1, 0, 0], [0, -1, 0], [0, 0, -1]]), ["$X_B$", "$Y_B$", "$Z_B$"], m.BOARD, length=0.5)
    text(ax, corners[1], t(lang, "ボード $B$（動かない）", "board $B$ (stands still)"), m.BOARD, dx=0.2, dy=0.3, ha="left")
    w0 = np.array([0.4, 0.0, 2.0])
    triad(ax, w0, np.eye(3), ["$X_W$", "$Y_W$", "$Z_W$"], m.WORLD, length=0.6)
    text(ax, w0, t(lang, "世界 $W$", "world $W$"), m.WORLD, dx=-0.15, dy=-0.4, ha="left")
    for name, centre, rad_h in [("i", np.array([3.0, 2.3, 0.8]), -0.15), ("j", np.array([7.4, 1.5, 1.6]), 0.1)]:
        ahead = unit(b0 - centre)
        head, camera, _, _ = glasses(ax, centre, ahead, scale=1.35)
        triad(ax, head, head_axes(ahead), ["$X_H$", "$Y_H$", "$Z_H$"], m.HEAD, length=0.45, size=8.5)
        text(ax, head, t(lang, f"頭 ${name}$", f"head ${name}$"), m.HEAD, dx=-1.45, dy=0.75, size=10)
        arrow(ax, b0 + np.array([-0.3 if name == "i" else 0.3, -0.5, 0]), camera, m.BOARD, f"$B_{name}$", (0.25, 0.1))
        arrow(ax, camera, head + head_axes(ahead)[:, 1] * 0.12, m.CAMERA, "$X$", (0.05, 0.3), rad=-0.5, lw=1.5)
        arrow(ax, head + np.array([0, -0.8, 0]), w0 + np.array([0.25, 0.2, 0]), m.HEAD, f"$H_{name}$", (0.1, 0.3 if name == "i" else -0.3), rad=rad_h)
    write_lines(ax, -0.7, -1.25, [
        (t(lang, "矢印は「根元の座標の点を、先の座標で表す」変換：ボード →（$B$）→ カメラ →（$X$）→ 頭 →（$H$）→ 世界",
           "Each arrow maps points in its tail's axes to its head's: board →($B$)→ camera →($X$)→ head →($H$)→ world"), m.INK),
        (t(lang, "$B_i$：画像から PnP（毎回）　$X$：カメラは頭に固定なので、どの回でも同じ（未知）　$H_i$：頭の追跡（毎回）",
           "$B_i$: PnP from the image (each view)   $X$: the camera is fixed on the head, the same every view (unknown)   $H_i$: head tracking"), m.INK),
        (t(lang, "どちらの頭の位置からたどっても同じボードに着く：$H_i\\, X\\, B_i = H_j\\, X\\, B_j$",
           "Either way round, it ends at the same board: $H_i\\, X\\, B_i = H_j\\, X\\, B_j$"), m.INK),
        (t(lang, "左から $H_j^{-1}$、右から $B_i^{-1}$ を掛けて：$(H_j^{-1} H_i)\\, X = X\\, (B_j B_i^{-1})$、つまり $A\\,X = X\\,B$（$A$ 頭の動き、$B$ カメラの動き）",
           "Times $H_j^{-1}$ on the left, $B_i^{-1}$ on the right: $(H_j^{-1} H_i)\\, X = X\\, (B_j B_i^{-1})$, i.e. $A\\,X = X\\,B$ ($A$ head's motion, $B$ camera's)"), m.INK),
    ], step=0.4)
    m.save(fig, "handeye_scene", lang)


def checker_strip(ax, x, y0, y1, n, colour, width=0.12):
    """A board seen edge-on from the side: a bar of alternating squares."""
    step = (y1 - y0) / n
    for k in range(n):
        ax.add_patch(Polygon([(x, y0 + k * step), (x + width, y0 + k * step), (x + width, y0 + (k + 1) * step),
                              (x, y0 + (k + 1) * step)], closed=True, fc=colour if k % 2 == 0 else "white", ec=colour, lw=0.8))


def view_panel(ax, x0, y0, w, h, title, colour):
    ax.add_patch(Polygon([(x0, y0), (x0 + w, y0), (x0 + w, y0 + h), (x0, y0 + h)], closed=True, fc="white", ec=colour, lw=1.3))
    ax.text(x0 + w / 2, y0 + h + 0.15, title, ha="center", va="bottom", fontsize=9, color=colour)


def board_in_panel(ax, cx, cy, w, h, colour, nx=5, ny=4, alpha=0.6):
    for i in range(nx):
        for j in range(ny):
            if (i + j) % 2 == 0:
                x = cx - w / 2 + i * w / nx
                y = cy - h / 2 + j * h / ny
                ax.add_patch(Polygon([(x, y), (x + w / nx, y), (x + w / nx, y + h / ny), (x, y + h / ny)], closed=True,
                                     fc=colour, ec="none", alpha=alpha))
    ax.add_patch(Polygon([(cx - w / 2, cy - h / 2), (cx + w / 2, cy - h / 2), (cx + w / 2, cy + h / 2), (cx - w / 2, cy + h / 2)],
                         closed=True, fc="none", ec=colour, lw=1))


def fig_camera_eye(lang):
    """Seen from the side: the glasses' camera and the wearer's eye look at the same board from places a few cm apart."""
    t = m.t
    fig, ax = m.blank(9.6, 6.4)
    ax.set_xlim(-0.4, 11.2)
    ax.set_ylim(-3.6, 4.3)
    # A head in profile, facing right, with the glasses
    eye, ear = profile_head(ax, (0.9, 2.1), 1.05)
    ax.plot(*eye, "o", color="#3b2a20", ms=5)
    ax.text(eye[0] - 0.05, eye[1] - 0.55, t(lang, "目", "eye"), fontsize=9, color=m.HEAD, ha="center")
    disp_x = 2.15
    from matplotlib.patches import FancyBboxPatch
    ax.add_patch(FancyBboxPatch((disp_x - 0.06, 1.9), 0.12, 0.62, boxstyle="round,pad=0.02,rounding_size=0.06",
                                fc="#33414f", ec="#1f1f1f", lw=1.6, alpha=0.6))
    ax.plot([ear[0] + 0.05, disp_x - 0.06], [ear[1] + 0.22, 2.45], color="#1f1f1f", lw=2.6, solid_capstyle="round")
    camera = np.array([2.27, 2.66])
    ax.add_patch(Polygon([(2.13, 2.56), (2.37, 2.56), (2.37, 2.76), (2.13, 2.76)], closed=True, fc=m.CAMERA, ec=m.CAMERA))
    ax.text(2.25, 3.05, t(lang, "カメラ", "camera"), fontsize=9, color=m.CAMERA, ha="center")
    ax.text(disp_x + 0.08, 1.78, t(lang, "表示", "display"), fontsize=8.5, color=m.GREY, ha="left", va="top")
    # The board, edge-on, ahead
    bx, b_lo, b_hi = 8.4, 1.0, 3.4
    checker_strip(ax, bx, b_lo, b_hi, 6, m.BOARD)
    ax.text(bx + 0.06, b_lo - 0.25, t(lang, "ボード（模様）", "board (pattern)"), fontsize=9, color=m.BOARD, ha="center", va="top")
    # Rays from the board's top and bottom to the camera and to the eye
    for y in (b_lo, b_hi):
        ax.plot([bx, camera[0]], [y, camera[1]], color=m.CAMERA, lw=1, ls="--")
        ax.plot([bx, eye[0]], [y, eye[1]], color=m.HEAD, lw=1, ls="--")
        hit = eye[1] + (y - eye[1]) * (disp_x - eye[0]) / (bx - eye[0])
        ax.plot([disp_x], [hit], "o", color=m.HEAD, ms=3.5)
    # The offset between them
    ax.annotate("", camera + np.array([-0.12, -0.1]), eye + np.array([0.05, 0.05]),
                arrowprops=dict(arrowstyle="<->", color=m.INK, lw=1.1))
    ax.text(2.6, 3.55, t(lang, "カメラと目は数 cm 離れている（AURA の例：カメラは頭の中心から\n上 2.2 cm・前 2.3 cm。目は左右に約 3 cm）",
                         "the camera and the eye are a few cm apart (AURA: the camera is\n2.2 cm up and 2.3 cm ahead of the head's centre; the eyes ~3 cm to each side)"),
            fontsize=8.8, color=m.INK, va="bottom")
    ax.text(5.3, 2.0, t(lang, "カメラから見る向き", "as the camera sees it"), fontsize=8.5, color=m.CAMERA, rotation=0)
    ax.text(4.3, 1.25, t(lang, "目から見る向き", "as the eye sees it"), fontsize=8.5, color=m.HEAD)
    # What each sees
    view_panel(ax, 0.2, -2.9, 3.2, 2.0, t(lang, "カメラの画像 $(u, v)$", "the camera's image $(u, v)$"), m.CAMERA)
    board_in_panel(ax, 1.8, -2.05, 1.1, 0.95, m.BOARD)
    view_panel(ax, 4.1, -2.9, 3.2, 2.0, t(lang, "目に見える景色（表示越し）", "what the eye sees (through the display)"), m.HEAD)
    board_in_panel(ax, 5.7, -1.8, 1.1, 0.95, m.BOARD)
    ax.add_patch(Polygon([(5.15, -2.275), (6.25, -2.275), (6.25, -1.325), (5.15, -1.325)], closed=True, fc="none", ec="#2e9d4f", lw=2))
    ax.add_patch(Polygon([(5.45, -2.6), (6.55, -2.6), (6.55, -1.65), (5.45, -1.65)], closed=True, fc="none", ec="#c0392b", lw=1.6, ls="--"))
    ax.text(7.45, -1.45, t(lang, "緑：校正が合っていると\n　　ボードに重なる", "green: calibrated,\n on the board"), fontsize=8.5, color="#2e9d4f", va="center")
    ax.text(7.45, -2.4, t(lang, "赤：カメラの画像のまま描くと\n　　ずれる（$X$・$E$ が要る）", "red: drawn as the camera saw it,\n off ($X$ and $E$ are needed)"),
            fontsize=8.5, color="#c0392b", va="center")
    ax.text(0.2, -3.25, t(lang, "カメラの画像では、ボードは少し下に写る（カメラが目より上にあるため）。目に重ねるには、カメラで求めたボードの位置を\n$X$（カメラ → 頭）と $E$（頭 → 目）で目の位置に移してから、$Q$ で表示に描く。",
                          "In the camera's image the board sits a little lower (the camera is above the eye). To overlay it for the eye, move the board's\nplace found by the camera to the eye by $X$ (camera → head) and $E$ (head → eye), then draw it on the display by $Q$."),
            fontsize=8.8, color=m.INK, va="top", linespacing=1.5)
    m.save(fig, "camera_eye", lang)
