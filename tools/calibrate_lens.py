"""Calibrates the glasses' camera on a PC, from frames of TekkyuAR's ChArUco lens board or of the small
film of ArUco markers. The AuraCalib app does this on the device; this redoes it from saved frames, to check or tune.

    python tools/calibrate_lens.py <folder>           # frame_*.jpg: the app's calibrations/<time> or captures/<time>
    python tools/calibrate_lens.py <folder> --film    # frames of the film (a folder named *-film is read so anyway)
    python tools/calibrate_lens.py simulate [film]    # check the script on made-up views of the board (or film)

The board: docs/LensBoard_7x5_33mm.pdf printed at 100 % (7 x 5 squares of 33 mm, 5x5_100 markers).
The film: docs/LensFilm_3x7_15mm.pdf printed at 100 % (a 3 x 7 grid of 15 mm places, 2.5 mm apart, as the app's
FilmLayout.kt: ArUco markers 4x4_100, ids 50-70, except the FILM_TOUCH_IDS places, which are crosses). Writes lens.json (the app's format) and undistorted.jpg into the folder.
If the folder has camera_info.json, the camera's own calibration is scaled to the frames and compared.
To make the app (and every app reading it) use this result instead:

    adb push <folder>/lens.json /sdcard/Android/data/jp.smdlab.auracalib/files/lens.json
"""
import argparse
import glob
import json
import os

import cv2
import numpy as np

SQUARES = (7, 5)
SQUARE_MM = 33.0
MARKER_MM = SQUARE_MM * 7 / 9
MIN_CORNERS = 10  # of the 24 inner corners, for a view to count
MAX_VIEWS = 60  # calibrateCamera slows down past this; spread over the recording

# The film, as FilmLayout.kt: printed 3 across and 7 down, ids row by row; calibrated held sideways (turned a quarter)
FILM_MARKER_MM = 15.0
FILM_GAP_MM = 2.5
FILM_FIRST_ID = 50
FILM_PRINTED = (3, 7)
FILM_SIZE_MM = (FILM_PRINTED[1] * FILM_MARKER_MM + (FILM_PRINTED[1] - 1) * FILM_GAP_MM,
                FILM_PRINTED[0] * FILM_MARKER_MM + (FILM_PRINTED[0] - 1) * FILM_GAP_MM)  # as held: 120 x 50
FILM_MIN_MARKERS = 6
# The printed film (docs/LensFilm_3x7_15mm.pdf) has numbered crosses, to touch with a fingertip, in these markers'
# places: its corners and centre. The other 16 markers find the film.
FILM_TOUCH_IDS = (FILM_FIRST_ID, FILM_FIRST_ID + 2, FILM_FIRST_ID + 10, FILM_FIRST_ID + 18, FILM_FIRST_ID + 20)


def board() -> cv2.aruco.CharucoBoard:
    return cv2.aruco.CharucoBoard(SQUARES, SQUARE_MM, MARKER_MM, cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_5X5_100))


def film_corners(marker_id: int) -> np.ndarray | None:
    """The marker's corners (ArUco's order) on the film as held, mm; None if it is not on the film."""
    index = marker_id - FILM_FIRST_ID
    if not 0 <= index < FILM_PRINTED[0] * FILM_PRINTED[1]:
        return None
    pitch = FILM_MARKER_MM + FILM_GAP_MM
    left, top = (index % FILM_PRINTED[0]) * pitch, (index // FILM_PRINTED[0]) * pitch
    m = FILM_MARKER_MM
    printed = [(left, top), (left + m, top), (left + m, top + m), (left, top + m)]
    return np.array([(y, FILM_SIZE_MM[1] - x) for x, y in printed], np.float32)


def film_view(corners: list, ids: np.ndarray | None) -> tuple[np.ndarray, np.ndarray] | None:
    """One view's film points (mm, px), or None when it cannot fix a view: fewer than FILM_MIN_MARKERS, or all in
    one row or column of the film. An id seen twice (a false detection) is dropped."""
    if ids is None:
        return None
    flat = [int(i) for i in ids.ravel()]
    obj, img, cells = [], [], set()
    for c, marker_id in zip(corners, flat):
        mm = film_corners(marker_id)
        if mm is None or flat.count(marker_id) > 1:
            continue
        obj.append(mm)
        img.append(c.reshape(4, 2))
        index = marker_id - FILM_FIRST_ID
        cells.add((index % FILM_PRINTED[0], index // FILM_PRINTED[0]))
    spans = len({col for col, _ in cells}) > 1 and len({row for _, row in cells}) > 1
    if len(obj) < FILM_MIN_MARKERS or not spans:
        return None
    return (np.c_[np.concatenate(obj), np.zeros(4 * len(obj))].astype(np.float32).reshape(-1, 1, 3),
            np.concatenate(img).astype(np.float32).reshape(-1, 1, 2))


def detect_film(images: list[np.ndarray]) -> tuple[list[np.ndarray], list[np.ndarray], list[int]]:
    """The film's points in each image that shows enough of it, and which images those were."""
    params = cv2.aruco.DetectorParameters()
    params.cornerRefinementMethod = cv2.aruco.CORNER_REFINE_SUBPIX
    detector = cv2.aruco.ArucoDetector(cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_4X4_100), params)
    objects, points, used = [], [], []
    for i, grey in enumerate(images):
        corners, ids, _ = detector.detectMarkers(grey)
        view = film_view(corners, ids)
        if view is None:
            continue
        objects.append(view[0])
        points.append(view[1])
        used.append(i)
    return objects, points, used


def detect(images: list[np.ndarray]) -> tuple[list, list, list[int]]:
    b = board()
    detector = cv2.aruco.CharucoDetector(b)
    objects, points, used = [], [], []
    for i, grey in enumerate(images):
        corners, ids, _, _ = detector.detectBoard(grey)
        if ids is None or len(ids) < MIN_CORNERS:
            continue
        obj, img = b.matchImagePoints(corners, ids)
        objects.append(obj)
        points.append(img)
        used.append(i)
    return objects, points, used


def spread(n: int, k: int) -> list[int]:
    return sorted(set(np.linspace(0, n - 1, min(n, k)).round().astype(int).tolist()))


def coverage(points: list, size: tuple[int, int]) -> np.ndarray:
    """Corners found in each of 3 x 3 parts of the frame: the edges need some too."""
    grid = np.zeros((3, 3), int)
    w, h = size
    for p in points:
        for x, y in p.reshape(-1, 2):
            grid[min(2, int(3 * y / h)), min(2, int(3 * x / w))] += 1
    return grid


def calibrate(images: list[np.ndarray], film: bool = False) -> dict:
    h, w = images[0].shape[:2]
    print("sheet:", "film" if film else "board")
    objects, points, used = (detect_film if film else detect)(images)
    if len(objects) < 5:
        raise SystemExit(f"only {len(objects)} views show the {'film' if film else 'board'} well enough (need 5+, better 20+)")
    keep = spread(len(objects), MAX_VIEWS)
    objects = [objects[i] for i in keep]
    points = [points[i] for i in keep]
    rms, k, dist, rvecs, tvecs = cv2.calibrateCamera(objects, points, (w, h), None, None)
    per_view = []
    for o, p, r, t in zip(objects, points, rvecs, tvecs):
        proj, _ = cv2.projectPoints(o, r, t, k, dist)
        per_view.append(float(np.sqrt(np.mean(np.sum((proj - p) ** 2, axis=2)))))
    return {
        "imageSize": [w, h],
        "cameraMatrix": k.tolist(),
        "distortion": dist.ravel().tolist(),  # k1, k2, p1, p2, k3 (OpenCV order)
        "rmsPx": float(rms),
        "views": len(objects),
        "viewsFound": len(used),
        "frames": len(images),
        "worstViewPx": max(per_view),
        "coverage3x3": coverage(points, (w, h)).tolist(),
        "fovDeg": [float(np.degrees(2 * np.arctan(w / 2 / k[0, 0]))), float(np.degrees(2 * np.arctan(h / 2 / k[1, 1])))],
        "board": "ArUco film 3x7, 15 mm markers 2.5 mm apart, DICT_4X4_100, ids 50-70" if film
                 else "TekkyuAR ChArUco 7x5, 33 mm squares, DICT_5X5_100",
    }


def camera_says(folder: str, size: tuple[int, int]) -> dict | None:
    """The camera's own intrinsics, moved from its sensor array to the saved frames (crop, then scale)."""
    path = os.path.join(folder, "camera_info.json")
    if not os.path.exists(path):
        return None
    info = json.load(open(path, encoding="utf-8"))
    cam = next((c for c in info["cameras"] if c["id"] == info.get("chosen")), None)
    if not cam or "intrinsics" not in cam or "activeArray" not in cam:
        return {"note": "the camera gives no intrinsics"}
    fx, fy, cx, cy, _ = cam["intrinsics"]
    left, top, aw, ah = cam["activeArray"]
    w, h = size
    # The stream is the middle of the active array at the frames' aspect, scaled down
    if aw / ah > w / h:
        cw, ch = ah * w / h, ah
    else:
        cw, ch = aw, aw * h / w
    ox, oy = left + (aw - cw) / 2, top + (ah - ch) / 2
    s = w / cw
    k1, k2, k3, p1, p2 = cam.get("distortion", [0, 0, 0, 0, 0])
    return {
        "cameraMatrix": [[fx * s, 0, (cx - ox) * s], [0, fy * s, (cy - oy) * s], [0, 0, 1]],
        "distortion": [k1, k2, p1, p2, k3],
        "note": "scaled from the sensor array, assuming a centred crop",
    }


def report(result: dict, own: dict | None) -> None:
    k = np.array(result["cameraMatrix"])
    print(f"views {result['views']} (of {result['viewsFound']} showing it, {result['frames']} frames)")
    print(f"error rms {result['rmsPx']:.3f} px, worst view {result['worstViewPx']:.3f} px  (under 0.5 is good)")
    print(f"fx {k[0, 0]:.1f}  fy {k[1, 1]:.1f}  cx {k[0, 2]:.1f}  cy {k[1, 2]:.1f}   fov {result['fovDeg'][0]:.1f} x {result['fovDeg'][1]:.1f} deg")
    print("distortion k1 k2 p1 p2 k3:", " ".join(f"{d:+.4f}" for d in result["distortion"]))
    print("corners per part of the frame (want every part > 0):")
    for row in result["coverage3x3"]:
        print("   ", " ".join(f"{c:5d}" for c in row))
    if own and "cameraMatrix" in own:
        o = np.array(own["cameraMatrix"])
        print(f"camera's own: fx {o[0, 0]:.1f}  fy {o[1, 1]:.1f}  cx {o[0, 2]:.1f}  cy {o[1, 2]:.1f}  ({own['note']})")
    elif own:
        print("camera's own:", own["note"])


def run(folder: str, film: bool) -> None:
    files = sorted(glob.glob(os.path.join(folder, "frame_*.jpg")))
    if not files:
        raise SystemExit(f"no frame_*.jpg in {folder}")
    images = [cv2.imread(f, cv2.IMREAD_GRAYSCALE) for f in files]
    result = calibrate(images, film)
    h, w = images[0].shape
    own = camera_says(folder, (w, h))
    if own:
        result["cameraOwn"] = own
    with open(os.path.join(folder, "lens.json"), "w", encoding="utf-8") as f:
        json.dump(result, f, indent=2)
    report(result, own)
    sample = cv2.imread(files[len(files) // 2])
    k, dist = np.array(result["cameraMatrix"]), np.array(result["distortion"])
    cv2.imwrite(os.path.join(folder, "undistorted.jpg"), np.hstack([sample, cv2.undistort(sample, k, dist)]))
    print("wrote lens.json and undistorted.jpg (left: as taken, right: corrected)")


# --- made-up views, to check the script

def film_art(px_per_mm: float, margin: float) -> np.ndarray:
    """The printed film as held (sideways), white around its markers, [margin] mm all round. The touch points'
    places are left white: a cross is not a marker, so it adds nothing to the fit."""
    fw, fh = FILM_SIZE_MM
    art = np.full((round((fh + 2 * margin) * px_per_mm), round((fw + 2 * margin) * px_per_mm)), 255, np.uint8)
    dictionary = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_4X4_100)
    side = 240  # px of the marker drawn before it is placed: well above its size in the art
    for marker_id in range(FILM_FIRST_ID, FILM_FIRST_ID + FILM_PRINTED[0] * FILM_PRINTED[1]):
        if marker_id in FILM_TOUCH_IDS:
            continue
        marker = cv2.aruco.generateImageMarker(dictionary, marker_id, side)
        src = np.float32([[0, 0], [side, 0], [side, side], [0, side]])
        dst = (film_corners(marker_id) + margin) * px_per_mm
        warp = cv2.getPerspectiveTransform(src, dst.astype(np.float32))
        placed = cv2.warpPerspective(marker, warp, (art.shape[1], art.shape[0]), flags=cv2.INTER_LINEAR, borderValue=255)
        mask = cv2.warpPerspective(np.full_like(marker, 255), warp, (art.shape[1], art.shape[0]))
        art[mask > 127] = placed[mask > 127]
    return art


def synthesize(k: np.ndarray, dist: np.ndarray, size: tuple[int, int], n: int, seed: int = 3, film: bool = False) -> list[np.ndarray]:
    """Views of the board (or film) through a lens with this distortion, from many places and tilts."""
    rng = np.random.default_rng(seed)
    margin = 4.0 if film else 10.0
    if film:
        px_per_mm = 10.0
        bw, bh = FILM_SIZE_MM
        art = film_art(px_per_mm, margin)
        tilt, near, far = 40, 180, 400
    else:
        px_per_mm = 4.0
        bw, bh = SQUARES[0] * SQUARE_MM, SQUARES[1] * SQUARE_MM
        art = board().generateImage((round((bw + 2 * margin) * px_per_mm), round((bh + 2 * margin) * px_per_mm)), marginSize=round(margin * px_per_mm))
        tilt, near, far = 35, 350, 650
    w, h = size
    xs, ys = np.meshgrid(np.arange(w, dtype=np.float32), np.arange(h, dtype=np.float32))
    pix = np.stack([xs.ravel(), ys.ravel()], axis=1)[:, None, :]
    normal = cv2.undistortPoints(pix, k, dist).reshape(-1, 2)  # where each pixel looks, undistorted
    views = []
    for _ in range(n):
        r = np.radians(rng.uniform([-tilt, -tilt, -30], [tilt, tilt, 30]))
        rot = cv2.Rodrigues(r)[0]
        z = rng.uniform(near, far)
        t = np.array([rng.uniform(-0.45, 0.45) * z * w / k[0, 0] / 2, rng.uniform(-0.45, 0.45) * z * h / k[1, 1] / 2, z])
        centre = np.array([bw / 2, bh / 2, 0])
        # board mm (x, y, 0) -> camera: rot @ (p - centre) + t ; plane homography in normalized coords
        hom = np.column_stack([rot[:, 0], rot[:, 1], t - rot @ centre])
        inv = np.linalg.inv(hom)
        q = np.c_[normal, np.ones(len(normal))] @ inv.T
        mm = q[:, :2] / q[:, 2:3]
        mx = ((mm[:, 0] + margin) * px_per_mm).reshape(h, w).astype(np.float32)
        my = ((mm[:, 1] + margin) * px_per_mm).reshape(h, w).astype(np.float32)
        img = cv2.remap(art, mx, my, cv2.INTER_LINEAR, borderValue=90)
        img = cv2.GaussianBlur(img, (0, 0), 0.8)
        img = np.clip(img + rng.normal(0, 3, img.shape), 0, 255).astype(np.uint8)
        views.append(img)
    return views


def simulate(film: bool = False) -> None:
    size = (1280, 720)
    k = np.array([[820.0, 0, 652.0], [0, 818.0, 351.0], [0, 0, 1]])
    dist = np.array([-0.21, 0.06, 0.001, -0.0007, -0.008])
    if film:
        check_film_layout()
    images = synthesize(k, dist, size, 40, film=film)
    result = calibrate(images, film)
    report(result, None)
    got = np.array(result["cameraMatrix"])
    print(f"truth: fx {k[0, 0]}  fy {k[1, 1]}  cx {k[0, 2]}  cy {k[1, 2]};  k1 {dist[0]:+.4f} k2 {dist[1]:+.4f}")
    err = np.abs(got - k)[[0, 1, 0, 1], [0, 1, 2, 2]]
    print("errors fx fy cx cy:", " ".join(f"{e:.2f}" for e in err), "px")
    # The film is small and its corners less sharp: about three times the board's error (0.6 % of fx)
    assert err.max() < (5.0 if film else 3.0), "the calibration is off"


def check_film_layout() -> None:
    """film_corners as FilmLayout.kt has them (FilmTargetsTest pins the same): the made-up views are drawn from
    film_corners, so they cannot catch a wrong layout by themselves."""
    first = film_corners(FILM_FIRST_ID)
    assert np.allclose(first, [(0, 50), (0, 35), (15, 35), (15, 50)]), first
    last = film_corners(FILM_FIRST_ID + FILM_PRINTED[0] * FILM_PRINTED[1] - 1)
    assert np.allclose(last[2], (120, 0)), last
    assert film_corners(FILM_FIRST_ID - 1) is None


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("target", help='a folder of frame_*.jpg, or "simulate"')
    parser.add_argument("sheet", nargs="?", choices=["film"], help='with "simulate": made-up views of the film')
    parser.add_argument("--film", action="store_true", help="the frames show the film (a folder named *-film does anyway)")
    args = parser.parse_args()
    film = args.film or args.sheet == "film"
    if args.target == "simulate":
        simulate(film)
    else:
        run(args.target, film or os.path.basename(os.path.normpath(args.target)).lower().endswith("-film"))


if __name__ == "__main__":
    main()
