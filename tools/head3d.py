"""A head wearing glasses, for the figures: a smooth solid (a signed distance field), shaded softly as a picture.

The head's own units: its radius is 1; x right, y up, z ahead; the origin is the head's centre.
"""
import numpy as np

EYE = np.array([0.35, 0.12, 0.82])  # the right eye; the left one has x negated
DISPLAY = np.array([0.37, 0.07, 1.06])
CAMERA = np.array([0.0, 0.27, 1.12])
LENS_HALF = np.array([0.28, 0.21])
SKIN, HAIR, FRAME, LENS, LIP = (np.array(c) / 255 for c in
                                ((250, 224, 204), (205, 190, 178), (44, 46, 50), (50, 64, 80), (222, 160, 146)))
LENS_ALPHA = 0.6
WRAP = 0.22  # how far the lenses curve back toward the temples
OUTLINE = np.array([120, 84, 66]) / 255
BOTTOM, REACH = -1.55, 1.75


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
    d = _join(d, _ellipsoid(p, (0, -0.47, 0.84), (0.2, 0.045, 0.1)), 0.05)
    d = _join(d, _ellipsoid(p, (0, -0.565, 0.82), (0.16, 0.05, 0.1)), 0.05)
    d = _join(d, _capsule(p, (0, -0.4, -0.25), (0, -1.9, -0.42), 0.46, 0.5), 0.18)
    ear = _ellipsoid(q, (0.84, 0.0, -0.08), (0.07, 0.25, 0.15))
    ear = _carve(ear, _ellipsoid(q, (0.92, 0.02, -0.04), (0.06, 0.15, 0.08)), 0.03)
    return np.maximum(_join(d, ear, 0.05), BOTTOM - p[..., 1])


def _hair(p):
    line = np.interp(p[..., 2], [-0.7, -0.3, -0.12, 0.12, 0.3, 0.55, 0.8], [-0.5, -0.35, 0.22, 0.25, 0.42, 0.74, 0.86])
    cap = _join(_ellipsoid(p, (0, 0.43, -0.12), (0.87, 0.94, 1.07)), _ellipsoid(p, (0, -0.1, -0.5), (0.6, 0.6, 0.5)), 0.2)
    return np.maximum(cap, (line - p[..., 1]) * 0.55)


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


def _lens(q):
    rim, depth = _lens_outline(q)
    return 0.8 * np.maximum(rim, depth - 0.012)


def _parts(p, camera_colour):
    q = p.copy()
    q[..., 0] = np.abs(q[..., 0])
    return [(_skin(p, q), SKIN), (_hair(p), HAIR), (_frame(q), FRAME),
            (_box(p, CAMERA, (0.1, 0.07, 0.05), 0.02), camera_colour)]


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


def _shade(colour, n, light, toward, gloss):
    lit = np.clip(n @ light, 0, 1)
    shine = np.clip(n @ ((light + toward) / np.linalg.norm(light + toward)), 0, 1) ** 40
    return np.clip(colour * (0.76 + 0.26 * lit)[..., None] + (gloss * shine)[..., None], 0, 1)


def picture(axes, to_viewer, camera_colour, pixels=400, samples=2):
    """The head seen on the page: an RGBA picture and its (left, right, bottom, top) in head units around the centre.

    [axes]: the head's x (right), y (up), z (ahead) as columns, in the sketch's space (page x, page y, toward the viewer).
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

    def solid(p):
        return np.min([d for d, _ in _parts(p, camera_colour)], axis=0)

    def glass(p):
        q = p.copy()
        q[..., 0] = np.abs(q[..., 0])
        return _lens(q)

    light = np.array([-0.45, 0.75, 0.75]) @ axes
    light /= np.linalg.norm(light)
    near = _near(start, -toward)
    depth = np.full(len(start), np.inf)
    depth[near] = _march(solid, start[near], -toward, far)
    colour, alpha = np.zeros((len(start), 3)), np.zeros(len(start))
    seen = np.isfinite(depth)
    p = start[seen] - depth[seen, None] * toward
    distances = _parts(p, camera_colour)
    which = np.argmin([d for d, _ in distances], axis=0)
    base = np.array([c for _, c in distances])[which]
    lips = (which == 0) & (np.abs(p[:, 0]) < 0.2) & (np.abs(p[:, 1] + 0.515) < 0.085 * (1 - (p[:, 0] / 0.2) ** 2)) & (p[:, 2] > 0.7)
    base[lips] = LIP
    brow = (which == 0) & (np.abs(np.abs(p[:, 0]) - 0.35) < 0.19) & (np.abs(p[:, 1] - 0.41 + 0.6 * (np.abs(p[:, 0]) - 0.33) ** 2) < 0.028) & (p[:, 2] > 0.4)
    base[brow] = 0.6 * HAIR
    colour[seen] = _shade(base, _normals(solid, p), light, toward, np.array([0.05, 0.05, 0.3, 0.1])[which])
    alpha[seen] = 1
    # A thin line where the surface steps back (nose against cheek, jaw against neck) and around the head
    z = np.where(seen, depth, far).reshape(size, size)
    reach = samples
    step = np.zeros_like(z)
    for axis in (0, 1):
        for way in (-reach, reach):
            step = np.maximum(step, np.roll(z, way, axis) - z)
    edge = (step > 0.12).reshape(-1) & seen
    colour[edge] = 0.35 * colour[edge] + 0.65 * OUTLINE * np.where(which == 0, 1.0, 0.5)[edge[seen]][:, None]
    # The lenses, seen through
    glass_depth = np.full(len(start), np.inf)
    glass_depth[near] = _march(glass, start[near], -toward, far)
    front = glass_depth < depth
    g = start[front] - glass_depth[front, None] * toward
    tint = _shade(np.tile(LENS, (len(g), 1)), _normals(glass, g), light, toward, 0.25)
    sheen = np.clip(1 - np.abs((np.abs(g[:, 0]) - 0.28) - (g[:, 1] - 0.1) * 0.7) / 0.05, 0, 1) * 0.16
    tint = np.clip(tint + sheen[:, None], 0, 1)
    new_alpha = LENS_ALPHA + alpha[front] * (1 - LENS_ALPHA)
    colour[front] = (LENS_ALPHA * tint + ((1 - LENS_ALPHA) * alpha[front])[:, None] * colour[front]) / new_alpha[:, None]
    alpha[front] = new_alpha
    # Average the samples (colours weighted by their alpha)
    rgba = np.concatenate([colour * alpha[:, None], alpha[:, None]], axis=1).reshape(pixels, samples, pixels, samples, 4).mean(axis=(1, 3))
    rgba[..., :3] /= np.maximum(rgba[..., 3:], 1e-6)
    return np.clip(rgba, 0, 1), (-span, span, -span, span)


def draw(ax, centre, size, axes, to_viewer, camera_colour):
    """Draws the head with its centre at the page's [centre] and radius [size], leaving the axes' limits as they are."""
    image, (left, right, bottom, top) = picture(axes, to_viewer, camera_colour)
    limits, aspect = (ax.get_xlim(), ax.get_ylim()), ax.get_aspect()
    auto = ax.get_autoscalex_on(), ax.get_autoscaley_on()
    cx, cy = centre
    ax.imshow(image, extent=(cx + left * size, cx + right * size, cy + bottom * size, cy + top * size),
              interpolation="none", zorder=1, aspect=aspect)
    ax.set_xlim(limits[0], auto=auto[0])
    ax.set_ylim(limits[1], auto=auto[1])
