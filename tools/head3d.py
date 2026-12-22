"""A mannequin's head wearing sunglasses, for the figures: a smooth solid (a signed distance field), drawn in lines.

The head's own units: its radius is 1; x right, y up, z ahead; the origin is the head's centre.
"""
import cv2
import numpy as np

EYE = np.array([0.35, 0.12, 0.82])  # the right eye; the left one has x negated
DISPLAY = np.array([0.37, 0.07, 1.06])
CAMERA = np.array([0.0, 0.27, 1.12])
LENS_HALF = np.array([0.28, 0.21])
FILL, INK, BLACK = (np.array(c) / 255 for c in ((252, 252, 251), (70, 74, 80), (24, 25, 28)))
SPECK = 0.06  # shorter lines than this part of the picture's side are left out
LINE_WIDTH = 0.026  # on the page, whatever the head's size
WRAP = 0.22  # how far the lenses curve back toward the temples
BOTTOM, REACH = -1.55, 1.75
STEP, CREASE = 0.035, 0.9  # how far back, and how sharp a turn (cosine), between two neighbours makes a line


def _ellipsoid(p, c, r):
    q = (p - c) / r
    k0 = np.linalg.norm(q, axis=-1)
    k1 = np.linalg.norm(q / r, axis=-1)
    return k0 * (k0 - 1) / np.maximum(k1, 1e-6)


def _capsule(p, a, b, ra, rb):
    a, b = np.array(a, float), np.array(b, float)
    t = np.clip((p - a) @ (b - a) / ((b - a) @ (b - a)), 0, 1)
    return np.linalg.norm(p - a - t[..., None] * (b - a), axis=-1) - (ra + (rb - ra) * t)


def _box(p, c, half, rounding):
    q = np.abs(p - c) - (np.array(half) - rounding)
    return np.linalg.norm(np.maximum(q, 0), axis=-1) + np.minimum(q.max(axis=-1), 0) - rounding


def _join(a, b, k):
    h = np.maximum(k - np.abs(a - b), 0) / k
    return np.minimum(a, b) - h * h * k / 4


def _carve(a, b, k):
    return -_join(-a, b, k)


def _skin(p, q):
    """[q] is [p] mirrored to x >= 0, so that each paired part is written once."""
    d = _ellipsoid(p, (0, 0.4, -0.1), (0.8, 0.86, 1.0))
    d = _join(d, _ellipsoid(p, (0, -0.2, 0.28), (0.62, 0.8, 0.6)), 0.25)
    d = _join(d, _capsule(q, (0.5, -0.5, 0.02), (0.12, -0.84, 0.6), 0.17, 0.18), 0.3)
    d = _join(d, _ellipsoid(p, (0, -0.88, 0.68), (0.2, 0.17, 0.15)), 0.22)
    d = _join(d, _ellipsoid(q, (0.38, -0.14, 0.6), (0.2, 0.17, 0.2)), 0.2)
    d = _join(d, _ellipsoid(p, (0, 0.31, 0.72), (0.48, 0.1, 0.18)), 0.16)
    d = _carve(d, _ellipsoid(q, (0.33, 0.11, 1.02), (0.19, 0.13, 0.2)), 0.12)
    d = _join(d, _ellipsoid(q, (0.33, 0.11, 0.7), (0.14, 0.11, 0.14)), 0.04)
    d = _join(d, _capsule(p, (0, 0.2, 0.86), (0, -0.2, 1.08), 0.06, 0.085), 0.1)
    d = _join(d, _ellipsoid(q, (0.085, -0.23, 0.98), (0.075, 0.06, 0.09)), 0.05)
    d = _join(d, _ellipsoid(p, (0, -0.51, 0.8), (0.2, 0.1, 0.12)), 0.12)
    d = _join(d, _ellipsoid(p, (0, 0.0, -0.45), (0.62, 0.7, 0.56)), 0.3)
    d = _join(d, _capsule(p, (0, -0.4, -0.25), (0, -1.9, -0.42), 0.46, 0.5), 0.18)
    ear = _ellipsoid(q, (0.84, 0.0, -0.08), (0.07, 0.25, 0.15))
    ear = _carve(ear, _ellipsoid(q, (0.92, 0.02, -0.04), (0.06, 0.15, 0.08)), 0.03)
    return np.maximum(_join(d, ear, 0.05), BOTTOM - p[..., 1])


def _lens_outline(q):
    """The distance to the lens's outline seen from the front, and to its curved sheet."""
    x, y = q[..., 0] - DISPLAY[0], q[..., 1] - DISPLAY[1]
    half_x = LENS_HALF[0] + 0.12 * y  # narrower at the bottom
    rounding = 0.15
    a = np.stack([np.abs(x) - half_x + rounding, np.abs(y) - LENS_HALF[1] + rounding], axis=-1)
    rim = np.linalg.norm(np.maximum(a, 0), axis=-1) + np.minimum(a.max(axis=-1), 0) - rounding
    return rim, np.abs(q[..., 2] - DISPLAY[2] + WRAP * (q[..., 0] ** 2 - DISPLAY[0] ** 2))


def _frame(q):
    d = _capsule(q, (0.66, 0.19, 0.97), (0.88, 0.2, -0.1), 0.035, 0.03)
    d = np.minimum(d, _capsule(q, (0.88, 0.2, -0.1), (0.86, -0.06, -0.3), 0.03, 0.025))
    d = np.minimum(d, _capsule(q, (0.0, 0.2, 1.09), (0.2, 0.22, 1.08), 0.04, 0.035))
    rim, depth = _lens_outline(q)
    return np.minimum(d, 0.8 * np.maximum(np.abs(rim) - 0.02, depth - 0.024))


def _glasses(q):
    rim, depth = _lens_outline(q)
    return np.minimum(_frame(q), 0.8 * np.maximum(rim, depth - 0.02))


def _parts(p):
    """The distances to the head, the sunglasses and the camera."""
    q = np.stack([np.abs(p[..., 0]), p[..., 1], p[..., 2]], axis=-1)
    return np.stack([_skin(p, q), _glasses(q), _box(p, CAMERA, (0.1, 0.07, 0.05), 0.02)])


def _solid(p):
    return _parts(p).min(axis=0)


def _march(distance, start, ray, far):
    """How far along [ray] each start meets the solid (inf: never)."""
    s = np.zeros(len(start))
    live = np.arange(len(start))
    hit = np.full(len(start), np.inf)
    for _ in range(160):
        d = distance(start[live] + s[live, None] * ray)
        on = d < 0.002
        hit[live[on]] = s[live[on]]
        s[live] += d * 0.8
        live = live[~on & (s[live] < far)]
        if not len(live):
            break
    return hit


def _near(start, ray):
    """Whether each ray passes the ball around the whole head: the rest need no march."""
    away = start - np.array([0, -0.05, 0])
    return np.linalg.norm(away - (away @ ray)[:, None] * ray, axis=-1) < REACH


def _normals(distance, p):
    e = 0.004
    n = np.stack([distance(p + e * a) - distance(p - e * a) for a in np.eye(3)], axis=-1)
    return n / np.maximum(np.linalg.norm(n, axis=-1, keepdims=True), 1e-9)


def _lines(part, points, normals, reach):
    """Where a line is drawn: round every part, where the surface steps back behind itself, and along its creases."""
    line = np.zeros(part.shape, dtype=bool)
    for axis in (0, 1):
        for way in (-reach, reach):
            other = np.roll(part, way, axis)
            step = np.einsum("...k,...k", np.roll(points, way, axis) - points, normals)
            turn = np.einsum("...k,...k", np.roll(normals, way, axis), normals)
            line |= (part >= 0) & ((other != part) | (step < -STEP) | (turn < CREASE))
    return line


def picture(axes, to_viewer, camera_colour, line_width, pixels=480, samples=2):
    """The head seen on the page: an RGBA picture and its (left, right, bottom, top) in head units around the centre.

    [axes]: the head's x (right), y (up), z (ahead) as columns, in the sketch's space (page x, page y, toward the viewer).
    [line_width]: in head units.
    [to_viewer]: the sketch's direction whose points all fall on one place of the page (its last component is 1).
    """
    axes, to_viewer = np.asarray(axes, float), np.asarray(to_viewer, float)
    size = pixels * samples
    span = REACH * 1.25
    grid = (np.arange(size) + 0.5) / size * 2 * span - span
    u, v = np.meshgrid(grid, -grid)
    page = np.stack([u, v, np.zeros_like(u)], axis=-1).reshape(-1, 3)
    length = np.linalg.norm(to_viewer)
    start = (page + 3.0 * to_viewer) @ axes
    toward = (to_viewer / length) @ axes
    far = 6.0 * length

    near = _near(start, -toward)
    depth = np.full(len(start), np.inf)
    depth[near] = _march(_solid, start[near], -toward, far)
    seen = np.isfinite(depth)
    points, normals = np.zeros((len(start), 3)), np.zeros((len(start), 3))
    points[seen] = start[seen] - depth[seen, None] * toward
    normals[seen] = _normals(_solid, points[seen])
    part = np.full(len(start), -1)
    part[seen] = _parts(points[seen]).argmin(axis=0)
    colour = np.array([FILL, BLACK, camera_colour, FILL])[part]
    square = (size, size)
    line = _lines(part.reshape(square), points.reshape(*square, 3), normals.reshape(*square, 3), samples)
    mouth = (part == 0) & (np.abs(points[:, 1] + 0.51) < 0.01) & (np.abs(points[:, 0]) < 0.17) & (points[:, 2] > 0.6)
    line = ((line.ravel() & (part == 0)) | mouth).reshape(square)
    _, pieces, stats, _ = cv2.connectedComponentsWithStats(line.astype(np.uint8), connectivity=8)
    line &= stats[pieces, cv2.CC_STAT_AREA] >= size * SPECK  # specks where a surface barely steps back
    pen = max(1, round(line_width / (2 * span) * size))
    line = cv2.dilate(line.astype(np.uint8), cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (pen, pen))).ravel() > 0
    line &= part <= 0  # never over the sunglasses or the camera
    colour[line] = INK
    alpha = (seen | line).astype(float)
    # Average the samples (colours weighted by their alpha)
    rgba = np.concatenate([colour * alpha[:, None], alpha[:, None]], axis=1).reshape(pixels, samples, pixels, samples, 4).mean(axis=(1, 3))
    rgba[..., :3] /= np.maximum(rgba[..., 3:], 1e-6)
    return np.clip(rgba, 0, 1), (-span, span, -span, span)


def draw(ax, centre, size, axes, to_viewer, camera_colour):
    """Draws the head with its centre at the page's [centre] and radius [size], leaving the axes' limits as they are."""
    image, (left, right, bottom, top) = picture(axes, to_viewer, camera_colour, LINE_WIDTH / size)
    limits, aspect = (ax.get_xlim(), ax.get_ylim()), ax.get_aspect()
    auto = ax.get_autoscalex_on(), ax.get_autoscaley_on()
    cx, cy = centre
    ax.imshow(image, extent=(cx + left * size, cx + right * size, cy + bottom * size, cy + top * size),
              interpolation="none", zorder=1, aspect=aspect)
    ax.set_xlim(limits[0], auto=auto[0])
    ax.set_ylim(limits[1], auto=auto[1])
