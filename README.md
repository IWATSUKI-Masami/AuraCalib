# AuraCalib — camera calibration for XREAL AURA

[日本語](README.ja.md)

An app that measures the lens of the AURA glasses' camera (front-facing, 1280×720) — focal length, image centre and distortion — entirely on the device.
The result is saved on the device and **can be read by any other app** (PuckPhone, TekkyuAR, …).
It can also record raw camera frames for use on a PC.

- Package: `jp.smdlab.auracalib` (app name "AURA カメラ校正")
- The UI is in Japanese; button names below are given in English with the Japanese label.
- An ordinary 2D app. On AURA it opens as a panel floating in space
- Finds a ChArUco board with OpenCV 4.12 (Maven `org.opencv:opencv`, arm64 only) and solves with `calibrateCamera`
- Theory and implementation, with figures and references: [English](docs/theory.en.md) ([PDF](docs/theory.en.pdf)) · [日本語](docs/theory.ja.md) ([PDF](docs/theory.ja.pdf))

## Do you need this?

**Not if you only want to follow a flat printed picture or a QR code.** Android XR on AURA tracks those itself, with no calibration
(for pictures, `AugmentedImage` in ARCore for Jetpack XR). Sadao Tokuyama of OnePlanet explains it step by step, in Japanese, with full code:
[image tracking](https://1planet.co.jp/tech-blog/xreal-aura-android-xr-oneplanet-2612-22) · [QR code tracking](https://1planet.co.jp/tech-blog/xreal-aura-android-xr-oneplanet-2612-21).
PuckPhone, which AuraCalib was first made for, now uses image tracking by default.

**Yes, if your app analyses the camera image itself** and needs to know where things are in the real world. For example:

- finding ArUco markers with your own code (OpenCV)
- placing the results of object or pose recognition over the real things
- measuring sizes or positions from the camera image

## How to use

1. Print the board [docs/LensBoard_7x5_33mm.pdf](docs/LensBoard_7x5_33mm.pdf) (the same as TekkyuAR: 7×5 squares, 33 mm squares, DICT_5X5_100)
   **at actual size (100%)** and stick it to a flat panel (a bent board causes errors).
2. Open the app and press "Start" (始める). The screen shows the camera image. The **orange wireframe** is where, and at what angle, the board should be held.
3. Hold the board and move it. The board the camera sees is drawn as a **blue frame**; it turns green when it overlaps the orange one. Hold still and the bar at the bottom fills.
   After 0.7 s the shutter fires automatically (shutter sound and a white flash) and the next pose follows.
   Match not only the position but also the **tilt and size (distance)**. When they don't match, hints such as "match the tilt" or "too close" appear at the top.
4. The 15 poses cover the centre, corners and edges of the view with various tilts and distances. Use "Skip this pose" (この位置を飛ばす) for poses you can't reach.
   With 6 or more images you can finish early with "Compute now" (ここまでで計算).
5. When done, it computes automatically, logs the result and saves it. An error (rms) under 0.6 px is good.
   If the error exceeds 2 px, or the focal length or image centre is implausible, the result is not used (it is only kept in history) and the previous calibration stays.

- The orange frame is drawn with the previous calibration (or, if none, the camera's own values; failing that, an estimate from a 76° field of view).
  The first time it is only an estimate, so the acceptance check is lenient when the frame and the real board are slightly apart.
- If the frame is hard to follow, check that the board isn't too close to the camera. Moving your head to look at the image also turns the camera.
  Keep your head still and move the board instead.

### With the small film instead of the board ("Start with film" (フィルムで始める))

The lens can also be measured with a small film of ArUco markers, for when no board is at hand:
a 3 × 7 grid of 15 mm places, 2.5 mm apart (50 × 120 mm), printed at 100 % from [docs/LensFilm_3x7_15mm.pdf](docs/LensFilm_3x7_15mm.pdf) (three copies on A4; `tools/make_film.py` makes it) and stuck flat on something stiff.
16 places are ArUco markers (DICT_4X4_100, ids 50–70 row by row), which measure the lens (each view needs 6 or more).
The corners and the centre (markers 50, 52, 60, 68, 70) are numbered crosses instead: points of known place on the film, to touch with a fingertip when an app aligns the camera to the hand.
One film does both, so it can stay stuck where it is.

1. Press "Start with film". **Hold the film sideways** (its long side left–right). The orange frames are smaller and nearer than the board's (20–40 cm).
2. 19 poses: five tilts in the middle, the four corners, the four edges, four in between, far and near. Keep your head still and move the film; keep fingers off the markers.
3. It is computed and saved as with the board. lens.json's `board` says which was used, and the images are kept in `calibrations/<time>-film/`.

The film's corners are less sharp than the board's chessboard corners, and it is smaller, so expect about three times the board's error:
on synthetic PC images, 19 views of the film found the focal length within 0.1–0.5 % and the image centre within 2 px (the board: within 0.1 %).
Check the result with the line drawing ("Check").

## Checking the calibration (the "Check" (確認) button)

After calibrating, press "Check" to test the saved values on the live image. Each press cycles
**with undistortion → without undistortion → off**.

- **Line drawing and guides**: the image edges are drawn as cyan lines, with white guide lines (at 1/4, 1/2 and 3/4, both ways) on top.
  With undistortion on, if real straight lines — door frames, desk edges, window frames — stay **straight and parallel to the guides all the way to the edge of the view**, the distortion values are right.
  Compare with undistortion off to see what the correction changes.
- **Board check**: show the board and an orange grid is drawn where the calibration predicts the board, with these values above it (also logged every 3 s):
  - **Error (px)**: the difference between the detected corners and the corners computed from the calibration. Under 1 px is good; 2 px or more means it is off.
    With undistortion off, the error when ignoring distortion is also shown, so you can see whether the distortion values matter.
  - **Distance (mm)**: from the camera to the board centre. **Compare it with a tape measure.** A wrong focal length makes this distance wrong by the same ratio.
  - **Tilt (°)**: between the board plane and the camera direction.
- **Check by eye** (once the eye–camera alignment is done): look at the board and an orange grid appears **in space** (not in the window) where the calibration puts the board.
  If the lens, the eye–camera alignment and head tracking are all right, it sits exactly on the real board through the glasses. Error, distance and tilt are shown above the grid. Keep your head still (moving adds the tracking lag).
- Note: with a single board, a wrong focal length or image centre just shifts the board's estimated pose slightly, so **the error (px) barely grows**
  (in synthetic PC images, an 8% focal length error still gave 0.4 px, while the distance came out 6% long). Check the focal length with the distance and the distortion with the line drawing.

To draw in space, the app opens in **full space (managed)** (`XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED`).
The window is placed in front of where you were facing at launch, slightly below eye level, and can be grabbed and moved.
AURA sizes panels by pixel count (about 2550 px/m; a size requested in metres is ignored), so the app rescales the panel to real size after creating it.

If you can't press the camera permission dialog, grant it beforehand:

```powershell
& $adb shell pm grant jp.smdlab.auracalib android.permission.CAMERA
```

## Eye–camera alignment (the "Align eyes" (目の位置合わせ) button)

To overlay graphics on things the camera tracks (a board, the puck) with optical see-through, you need to know **where on the head the camera sits and which way it faces**.
The glasses draw each eye's view from the head pose (AURA's tracking), so once the 4×4 camera-to-head transform is known,
anything the camera sees can be drawn at its place in space. This step measures that transform.

1. Calibrate the lens first (its values are used to find the board's position and orientation).
2. **Fix the board in place**, e.g. on a wall (don't move it while measuring). Stand 50 cm–1 m away.
3. Press "Align eyes". Follow the hints at the top ("turn slightly left", "tilt your head right", "step half a pace right and …") and,
   **while keeping the board in view, change your head's direction and position, then hold still**. When the head and board are still for 0.7 s, a shutter sound marks one sample.
   A pose too close to an earlier one (under 6° and under 8 cm apart) is not taken.
4. It computes automatically after 16 samples. With 8 or more you can finish early with "Compute now". Press the button again to cancel.
5. The log shows where the camera is relative to the head centre (cm) and the **spread of the board pose** (mm, °).
   A spread under 5 mm is good. The result is not used (only kept in history) when: the camera is 15 cm or more from the head centre;
   the spread is 15 mm or more; or **the head rotations are all about one axis** (only turning left and right leaves the camera position undetermined while the spread still looks small;
   if the second-largest rotation axis has under 5° of rotation, the result is rejected — include nodding and tilting too).

- How it works: the board doesn't move, so "head pose × camera-to-head × board seen by the camera" should give the same place every time.
  The camera-to-head transform satisfying this is solved the same way as a robot's hand-mounted camera (OpenCV `calibrateHandEye`, Park–Martin method).
  On synthetic PC data with the expected noise (board ±2 mm / 0.3°, head ±1 mm / 0.1°), 16 samples give roughly 5 mm / 0.4° error.
- The head pose is read from ARCore for Jetpack XR (`ArDevice`). It needs the permission `android.permission.HEAD_TRACKING`.
  Head poses older than 0.5 s are not used (if "head pose not available" keeps showing while you are still, the head pose isn't being updated).
- Images where the board's orientation is ambiguous (two readings, when the board appears small) are not used (the two IPPE solutions' errors are within a factor of 1.5).
- Both eyes' positions and fields of view (`RenderViewpoint`) are also recorded (for apps that render themselves; Jetpack XR and Unity apps are rendered by the system and don't need them).
- Differences in the user's own eyes (interpupillary distance etc.) are left to AURA's own display settings. What is measured here is the relation between the camera and head tracking.

## Reading from other apps

The ContentProvider `content://jp.smdlab.auracalib.lens/camera` returns one row (zero rows if not calibrated yet). No permission is needed.

| Column | Contents |
|---|---|
| `json` | The full text of lens.json (below) |
| `width`, `height` | Size of the calibrated image (px) |
| `fx`, `fy`, `cx`, `cy` | Camera matrix (in px at that size) |
| `k1`, `k2`, `p1`, `p2`, `k3` | Distortion (OpenCV order) |
| `rms_px`, `created_ms` | Error, time of measurement |

For images of another size (same aspect ratio), multiply `fx, fy, cx, cy` by `new width / width`.

The eye–camera alignment is returned as one row by `content://jp.smdlab.auracalib.lens/head`:
`json` (the full text of camera_to_head.json), `m00`–`m23` (the top three rows of the 4×4 camera-to-head transform, metres), `spread_mm`, `created_ms`.
A point p seen by the camera (OpenCV axes: x right, y down, z forward, metres) is in the world at `head pose (ArDevice devicePose) × camera-to-head × p`.

Add this to the reading app's AndroidManifest.xml (package visibility on Android 11 and later):

```xml
<queries>
    <provider android:authorities="jp.smdlab.auracalib.lens" />
</queries>
```

Kotlin:

```kotlin
val uri = Uri.parse("content://jp.smdlab.auracalib.lens/camera")
contentResolver.query(uri, null, null, null, null)?.use { c ->
    if (c.moveToFirst()) {
        val fx = c.getDouble(c.getColumnIndexOrThrow("fx"))
        val json = c.getString(c.getColumnIndexOrThrow("json"))
    }
}
```

Unity (C#, on Android):

```csharp
using var player = new AndroidJavaClass("com.unity3d.player.UnityPlayer");
using var activity = player.GetStatic<AndroidJavaObject>("currentActivity");
using var resolver = activity.Call<AndroidJavaObject>("getContentResolver");
using var uri = new AndroidJavaClass("android.net.Uri").CallStatic<AndroidJavaObject>("parse", "content://jp.smdlab.auracalib.lens/camera");
using var cursor = resolver.Call<AndroidJavaObject>("query", uri, null, null, null, null);
if (cursor != null && cursor.Call<bool>("moveToFirst"))
{
    string json = cursor.Call<string>("getString", cursor.Call<int>("getColumnIndexOrThrow", "json"));
    double fx = cursor.Call<double>("getDouble", cursor.Call<int>("getColumnIndexOrThrow", "fx"));
}
cursor?.Call("close");
```

In Unity, put the `<queries>` in the AndroidManifest.xml of an `Assets/Plugins/Android/*.androidlib`.

It can also be read as a file: `content://jp.smdlab.auracalib.lens/lens.json` (`openFile`, read-only).

## Files on the device

Under `/sdcard/Android/data/jp.smdlab.auracalib/files/`:

| Path | Contents |
|---|---|
| `lens.json` | The calibration in use (what the ContentProvider returns) |
| `camera_to_head.json` | The eye–camera alignment in use |
| `history/lens-<time>.json`, `history/head-<time>.json` | A record of every calibration |
| `calibrations/<time>/frame_*.jpg` | The images used (can be recomputed on a PC) |
| `captures/<time>/` | "Record raw frames" (生画像の録画): a JPEG every 0.2 s, `frames.csv`, `results.csv` (exposure, focus, whether distortion correction was on), `camera_info.json` |
| `captures/camera_info.json` | "Camera info" (カメラ情報): the camera's own calibration values etc. |

The format of lens.json (the same as the PC's `tools/calibrate_lens.py` and PuckPhone's `tools/match_film.py`):

```json
{
  "imageSize": [1280, 720],
  "cameraMatrix": [[fx, 0, cx], [0, fy, cy], [0, 0, 1]],
  "distortion": [k1, k2, p1, p2, k3],
  "rmsPx": 0.31, "views": 15, "coverage3x3": [[...], [...], [...]], "fovDeg": [w, h],
  "createdMs": 1766200000000, "device": "...", "cameraId": "0", "source": "AuraCalib", "board": "..."
}
```

## On a PC

```powershell
& $adb pull /sdcard/Android/data/jp.smdlab.auracalib/files/calibrations
python tools/calibrate_lens.py calibrations/<time>          # the device's computation on a PC; writes lens.json
& $adb push calibrations/<time>/lens.json /sdcard/Android/data/jp.smdlab.auracalib/files/lens.json   # make the device use the PC's result
python tools/calibrate_lens.py calibrations/<time>-film     # the film's images (a folder named *-film, or add --film)
python tools/calibrate_lens.py simulate                       # self-test of the script (synthetic images; "simulate film" for the film)
```

## Not yet available

- A display to **check the alignment by eye** (draw a frame in space on the board and see whether it overlaps the real one). Drawing in space needs SceneCore, so this is
  checked in the PuckPhone host (the side that overlays a panel on the puck).
- Eye–camera alignment with the film (it uses the board).
- Fine-tuning to the user's own eyes (SPAAM: aligning displayed points with real marks). To be added if the check above still shows an offset.

## Build

```bash
./gradlew.sh -q assembleDebug :app:testDebugUnitTest      # uses the JDK and Gradle bundled with Unity (same as PuckPhone)
```

```powershell
& $adb install -r app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -n jp.smdlab.auracalib/.MainActivity
& $adb logcat -s AuraCalib
```

## License

[MIT](LICENSE). Libraries used, such as OpenCV (Apache 2.0), are under their own licenses.
