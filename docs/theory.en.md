# AuraCalib: Theory and Implementation — Camera Calibration for Optical See-Through Glasses

[日本語](theory.ja.md) · Masami Iwatsuki (SMDLab) · December 2026

AuraCalib is an Android app that calibrates the forward-facing camera of XREAL AURA, an optical see-through Android XR headset, on the device itself.
It measures two things and stores them on the device, where any other app can read them:

1. **The lens**: focal length, image centre and distortion.
2. **The camera's place on the head**: where on the glasses the camera sits, and which way it faces.

This document explains, with figures, why both are needed, the theory used to estimate each, and how the results are checked.
For step-by-step use, see the [README](../README.md) (in Japanese).

---

## 1. Why calibrate

With optical see-through glasses, the user sees the real world directly through the optics, and graphics are drawn on top of it.
To lay graphics exactly over something the camera finds (a board, the compute puck, a marker), three transforms are needed:

- Where the thing is, seen from the camera.
- Where the camera is on the head.
- Where the head is in the world.

On AURA, the glasses' 6DoF tracking gives the third every frame, and the system renders from the head to each eye.
The first two are missing:

- **Where the thing is, seen from the camera** is computed from the image, so it needs the camera's **lens parameters** (focal length, image centre, distortion).
  On the unit checked in December 2026, the camera that apps can open on AURA (ID 0, 1280×720) did not report `LENS_INTRINSIC_CALIBRATION` or `LENS_DISTORTION` through the Camera2 API, so we have to measure them.
  The two tracking cameras are reserved for the system, and apps cannot open them.
- **Where the camera is on the head** is not given by any API.

![What AuraCalib measures](figures/overview.en.svg)

*Figure 1. What AuraCalib measures (① the lens, ② the camera on the head) and who uses it.*

---

## 2. Frames and notation

The method uses four coordinate frames (Figure 2).

| Symbol | Frame | Axes |
|---|---|---|
| $B$ | Board (calibration target) | Origin at the top-left corner; x along the columns, y down the rows, z into the board |
| $C$ | Camera (OpenCV convention) | x right, y down, z ahead |
| $H$ | Head (the pose of Jetpack XR's `ArDevice`) | x right, y up, z back |
| $W$ | World (the tracking origin, perception space) | y up |

$T_{A \to B}$ is the 4×4 rigid transform that maps a point expressed in frame $A$ to frame $B$:

$$
T_{A \to B} = \begin{bmatrix} R & \mathbf{t} \\ \mathbf{0}^\top & 1 \end{bmatrix}, \qquad \mathbf{p}_B = R\,\mathbf{p}_A + \mathbf{t}
$$

Transforms apply from right to left. For example, $T_{H \to W}\,T_{C \to H}$ goes from camera to head, then from head to world.

![Frames and transforms](figures/frames.en.svg)

*Figure 2. Frames and transforms. $T_{B \to C}$ comes from each image and $T_{H \to W}$ from the glasses' tracking. The unknown is $X = T_{C \to H}$.*

### 2.1 From a point in the world to a pixel

All of calibration is a model of how **a 3-D point in the world is projected to a 2-D point (a pixel) in an image or on a display** (Figure 2b).

$$
\begin{pmatrix} u \\ v \end{pmatrix} = \pi_{K,\mathbf{d}}\!\left( X^{-1} H^{-1}\, \mathbf{p}_W \right)
$$

A point in the world $\mathbf{p}_W$ goes to the head's axes by the head's pose $H$, to the camera's axes by the camera's place $X$, and last to the pixel $(u, v)$ by the lens $\pi_{K,\mathbf{d}}$ (§3).
This last step, from 3-D to 2-D, loses the depth.
So one pixel only says "somewhere along this direction"; the distance is known only from a thing of known size in view, such as the board (§6).

The glasses' display has the same form: a point in the head's axes becomes a pixel on the display, for each eye, through the eye's place $E$ and the display's projection.
To overlay what the camera sees, walk the path to the camera ($T_{B \to C}$, $X$) back to the point in the head or the world, then draw it by the path to the eye and display ($E$, $Q$).
If any one step is off, the overlay is off.

- ① Lens calibration (§4) finds $K, \mathbf{d}$.
- ② Hand–eye calibration (§7) finds $X$.
- ③ Display calibration finds $E$ and the display's projection. On AURA the system does it (§8).

![From a point in the world to a pixel](figures/projection.en.svg)

*Figure 2b. From a point in the world to a pixel: the camera, and the head, eye and display on the glasses (enlarged right). One arrow, one transform (after ARToolKit's explanation [16] and the form of Kato and Billinghurst's equation [15]).*

The camera and the eye look at the same board from places a few cm apart (Figure 2c).
Drawn where the camera's image has it, the overlay misses the board the eye sees.
The board's place found by the camera has to be moved to the eye's view by $X$ (camera → head) and $E$ (head → eye), then drawn on the display by $Q$.
Finding $X$ is hand–eye calibration (§7); finding $Q\,E$ is display calibration (the system's on AURA).

![The camera and the eye](figures/camera_eye.en.svg)

*Figure 2c. The camera and your eye looking at the board (from the side), and below, what each sees. The camera is above the eye, so in its image the board sits a little lower.*

### 2.2 In matrices: calibration finds the values in this equation

From a point in the world $(X, Y, Z)$ to the camera's pixel $(u, v)$, with no matrix left out (homogeneous coordinates; $s$ is the depth $Z_C$, divided out).
From the right: head tracking $H^{-1}$ takes the world to the head, the camera's place $X^{-1}$ the head to the camera, $[\,I \mid \mathbf{0}\,]$ and the division by $s$ 3-D to 2-D, and the camera matrix $K$ to pixels (Figure 2d).

$$
s \begin{bmatrix} u \\ v \\ 1 \end{bmatrix}
= \underbrace{\begin{bmatrix} f_x & 0 & c_x \\ 0 & f_y & c_y \\ 0 & 0 & 1 \end{bmatrix}}_{K}
\underbrace{\begin{bmatrix} 1 & 0 & 0 & 0 \\ 0 & 1 & 0 & 0 \\ 0 & 0 & 1 & 0 \end{bmatrix}}_{[\,I \mid \mathbf{0}\,]}
\underbrace{\begin{bmatrix} r_{11} & r_{12} & r_{13} & t_1 \\ r_{21} & r_{22} & r_{23} & t_2 \\ r_{31} & r_{32} & r_{33} & t_3 \\ 0 & 0 & 0 & 1 \end{bmatrix}}_{X^{-1} = T_{H \to C}}
\underbrace{\begin{bmatrix} h_{11} & h_{12} & h_{13} & h_{14} \\ h_{21} & h_{22} & h_{23} & h_{24} \\ h_{31} & h_{32} & h_{33} & h_{34} \\ 0 & 0 & 0 & 1 \end{bmatrix}}_{H^{-1} = T_{W \to H}}
\begin{bmatrix} X \\ Y \\ Z \\ 1 \end{bmatrix}
$$

A real lens adds its distortion $\mathbf{d}$ (§3.2) between the division and $K$; step by step:

$$
\begin{bmatrix} X_C \\ Y_C \\ Z_C \\ 1 \end{bmatrix} = X^{-1} H^{-1} \begin{bmatrix} X \\ Y \\ Z \\ 1 \end{bmatrix}
\;\rightarrow\;
\begin{aligned} x &= X_C / Z_C \\ y &= Y_C / Z_C \end{aligned}
\;\rightarrow\;
(x_d, y_d) = \operatorname{dist}(x, y;\ k_1, k_2, p_1, p_2, k_3)
\;\rightarrow\;
\begin{bmatrix} u \\ v \\ 1 \end{bmatrix} = K \begin{bmatrix} x_d \\ y_d \\ 1 \end{bmatrix}
$$

The display (each eye) has the same form, with one 3×4 matrix $G$ that combines the eye's place $E$ and the projection to the display $Q$ [8, 15].

$$
w \begin{bmatrix} x_s \\ y_s \\ 1 \end{bmatrix}
= \underbrace{\begin{bmatrix} g_{11} & g_{12} & g_{13} & g_{14} \\ g_{21} & g_{22} & g_{23} & g_{24} \\ g_{31} & g_{32} & g_{33} & g_{34} \end{bmatrix}}_{G = Q\,E}
\, H^{-1} \begin{bmatrix} X \\ Y \\ Z \\ 1 \end{bmatrix}
$$

The values in these equations, by when they change:

| Matrix | Values | Degrees of freedom | Changes | Found by |
|---|---|---|---|---|
| $K$ | $f_x, f_y, c_x, c_y$ | 4 | never (per camera) | **calibration ①**, the lens (§4) |
| $\mathbf{d}$ | $k_1, k_2, p_1, p_2, k_3$ | 5 | never (per camera) | **calibration ①**, the lens (§4) |
| $X^{-1} = T_{H \to C}$ | $r_{ij}$ (a turn, 3), $t_i$ (3) | 6 | never (the camera is fixed on the head) | **calibration ②**, hand–eye (§7) |
| $G = Q\,E$ | $g_{ij}$ (11, up to scale) | 11 | never (a little each time the glasses are put on) | **calibration ③**, the display (the system's on AURA) |
| $H^{-1} = T_{W \to H}$ | $h_{ij}$ (a turn 3, a shift 3) | 6 | every frame | **measured** by head tracking (not calibration) |
| $T_{B \to C}$ (the board, while calibrating) | a turn 3, a shift 3 | 6 | every view | **estimated** along with the calibration (PnP, §6) |

So **calibration collects many pairs of a 3-D point and the pixel it lands on, and finds the values in this equation that do not change ($K, \mathbf{d}, X$, and $G$ for the display)**.
The values that change every time (the head's pose, the board's pose) are measured, or estimated along the way.
A board gives many such pairs, because the $(X, Y, Z)$ of its corners on the board are known.

![From a point of the board to a pixel](figures/camera_model.en.svg)

*Figure 2d. From a point of the board $\mathbf{p}_B$ to the pixel $(u, v)$, drawn after ARToolKit's page on its coordinate systems [16]. (a) board → camera, (b) perspective onto the ideal image plane, (c) distortion and $K$ to pixels.*

---

## 3. The lens model

### 3.1 Pinhole

A point $P = (X, Y, Z)$ in camera coordinates first goes to normalised image coordinates:

$$
x = X / Z, \qquad y = Y / Z
$$

Without distortion, its pixel coordinates are:

$$
u = f_x\,x + c_x, \qquad v = f_y\,y + c_y
$$

Here $f_x, f_y$ are the focal lengths in pixels, and $(c_x, c_y)$ is the image centre (where the optical axis meets the image plane).
Together they form the camera matrix $K$:

$$
K = \begin{bmatrix} f_x & 0 & c_x \\ 0 & f_y & c_y \\ 0 & 0 & 1 \end{bmatrix}
$$

### 3.2 Distortion (Brown's model)

A real lens bends straight lines, more so towards the edges of the image.
AuraCalib uses OpenCV's five-term model [2, 11]. With $r^2 = x^2 + y^2$:

$$
\begin{aligned}
x_d &= x\,(1 + k_1 r^2 + k_2 r^4 + k_3 r^6) + 2 p_1 x y + p_2 (r^2 + 2x^2) \\
y_d &= y\,(1 + k_1 r^2 + k_2 r^4 + k_3 r^6) + p_1 (r^2 + 2y^2) + 2 p_2 x y
\end{aligned}
$$

$$
u = f_x\,x_d + c_x, \qquad v = f_y\,y_d + c_y
$$

- $k_1, k_2, k_3$ give **radial** distortion. It depends only on the distance from the centre, and produces barrel or pincushion shapes.
- $p_1, p_2$ give **tangential** distortion. It comes mainly from decentred lens elements [2].

These nine values ($f_x, f_y, c_x, c_y, k_1, k_2, p_1, p_2, k_3$) are what we call the lens parameters.

![Pinhole and distortion](figures/lens.en.svg)

*Figure 3. (a) Pinhole projection. (b) The distortion measured on an AURA camera, exaggerated four times so that it can be seen. The distortion grows towards the edges.*

A distortion polynomial cannot be trusted outside the range where it had points.
So calibration needs **points near the corners and edges of the image** (§4.4).

---

## 4. Calibrating the lens

### 4.1 The ChArUco board

The target is a printed ChArUco board: 7×5 squares of 33 mm, markers 7/9 of a square (25.7 mm), ArUco dictionary `DICT_5X5_100` (Figure 4).
The board is in [docs/LensBoard_7x5_33mm.pdf](LensBoard_7x5_33mm.pdf). Print it at 100% and mount it on something flat.

- Each ArUco marker [3] in a white square carries an ID. So even when only part of the board is visible, we know which corners we are seeing.
- The **24 inner corners**, where black squares touch, are located with sub-pixel accuracy. Checkerboard corners are more precise than marker corners.

AuraCalib uses an image only when at least 10 corners are found in it.
It also fits a homography from the board plane to the image with RANSAC, and drops corners more than 3 px off.
Every point on a plane maps to the image through one homography, so a corner that does not fit it has been found in the wrong place.

![ChArUco board](figures/charuco.en.svg)

*Figure 4. The ChArUco board used for calibration. Red dots are the inner corners, numbered by their OpenCV ID.*

### 4.2 Zhang's method

The standard way to estimate the lens parameters is Zhang's planar calibration [1].
Take the board plane as $Z = 0$. A board point $(X, Y)$ and its image $(u, v)$ are then related by a homography $\mathsf{H}$:

$$
s \begin{bmatrix} u \\ v \\ 1 \end{bmatrix} = K \begin{bmatrix} \mathbf{r}_1 & \mathbf{r}_2 & \mathbf{t} \end{bmatrix} \begin{bmatrix} X \\ Y \\ 1 \end{bmatrix} = \mathsf{H} \begin{bmatrix} X \\ Y \\ 1 \end{bmatrix}
$$

$\mathbf{r}_1$ and $\mathbf{r}_2$ are columns of a rotation matrix, so they are orthogonal and of equal length.
Write $\mathsf{H} = [\mathbf{h}_1\ \mathbf{h}_2\ \mathbf{h}_3]$ and $\Omega = K^{-\top} K^{-1}$. Each board view then gives two equations:

$$
\mathbf{h}_1^\top \Omega\, \mathbf{h}_2 = 0, \qquad \mathbf{h}_1^\top \Omega\, \mathbf{h}_1 = \mathbf{h}_2^\top \Omega\, \mathbf{h}_2
$$

$\Omega$ is symmetric with five unknowns (four with zero skew).
So three or more views of the board at different orientations (two with zero skew) determine $K$ linearly [1, 10].
OpenCV's `calibrateCamera` initialises slightly differently (it fixes the image centre at the middle and estimates the focal length), but the minimisation that follows is the same.
Starting from that $K$ and each view's pose $(R_i, \mathbf{t}_i)$, the **reprojection error** of all corners is then minimised, distortion included, with the Levenberg–Marquardt method [12]:

$$
\min_{K,\,\mathbf{d},\,\{R_i, \mathbf{t}_i\}} \sum_i \sum_j \left\| \mathbf{u}_{ij} - \pi(K, \mathbf{d}, R_i, \mathbf{t}_i, \mathbf{X}_j) \right\|^2
$$

Here $\pi$ is the projection of §3, and $\mathbf{d} = (k_1, k_2, p_1, p_2, k_3)$.
AuraCalib solves this with OpenCV's `calibrateCamera`, and reports quality as the RMS reprojection error:

$$
\mathrm{rms} = \sqrt{\tfrac{1}{N} \textstyle\sum \|\mathbf{u}_{ij} - \hat{\mathbf{u}}_{ij}\|^2}
$$

### 4.3 Why the board must be tilted

Views of a board facing the camera cannot fix the focal length.
When the board is parallel to the image plane, all its corners are at the same depth $Z$, so the size of the image depends only on $f/Z$.
Scaling $f$ and $Z$ by the same factor gives exactly the same image (Figure 5a).
When the board is tilted, its near and far sides are at different depths, and how strong the perspective looks depends on $f$ (Figure 5b).
Zhang also shows that views of parallel planes leave the problem unsolvable [1].

![Tilt and focal length](figures/tilt.en.svg)

*Figure 5. (a) Facing the camera, $(f, Z)$ and $(1.3f, 1.3Z)$ give the same image. (b) Tilted 35°, the images differ (with only the distance scaled with $f$).*

### 4.4 On-screen guidance: fifteen places

So AuraCalib shows, one at a time, where and how to hold the board, as an **orange wireframe** over the camera image (Figure 6):

- Places 1–5: the middle of the view, facing the camera and tilted 35° up, down, left and right (for the focal length and image centre).
- Places 6–13: the four corners and four edges (for the distortion).
- Places 14–15: far and near.

When the board's four corners lie on the wireframe's corners (position, tilt and size all match) and stay still for 0.7 s, the frame is taken automatically.
The wireframes are drawn with the previous calibration. On the first run, a 76° field of view is assumed.

![Fifteen places](figures/targets.en.svg)

*Figure 6. The fifteen wireframes, drawn with the first-run guess of the lens.*

### 4.5 Accepting a result

- An rms below 0.6 px is reported as good.
- A result is not used, and is kept only in the history, when:
  - the rms is over 2 px;
  - a focal length is outside 0.15–2.5 times the image width; or
  - the image centre is more than 15% of the width or height from the middle of the image.
- The image is split into 3×3 cells, and the number of corners found in each is recorded (`coverage3x3`).
  Where an edge cell has few corners, the distortion cannot be trusted there.

**Example measurement** (one AURA unit, 2026-12-20): solved again on a PC from a recording (`tools/calibrate_lens.py`, 60 views).

| Value | Result |
|---|---|
| $f_x, f_y$ | 870.2 / 872.9 px (field of view 72.7° × 44.8°) |
| $c_x, c_y$ | 632.7 / 364.6 px |
| $k_1, k_2, p_1, p_2, k_3$ | −0.031, −0.056, 0.0033, −0.0016, 0.158 |
| rms | 0.26 px |
| Corners per 3×3 cell | top 10 / 213 / 10, middle 14 / 628 / 33, bottom 0 / 268 / 10 |

Few corners were found in the four corner cells, so the distortion near the corners of the view is still uncertain.

---

## 5. Checking the lens

The Check screen tests the stored parameters in three ways:

1. **Straight lines**: an edge drawing of the undistorted image is shown with guide lines. If door frames and desk edges stay straight **all the way to the edges of the view**, the distortion is right.
2. **Reprojection**: the pose of a visible board is estimated (§6), its corners are projected back with the calibration, and the offset is shown in pixels (below 1 px is good).
3. **Distance**: the distance from the camera to the board is shown, to be compared with a tape measure.

Check 2 alone is not enough.
If the focal length is slightly wrong, the board's pose absorbs the error by moving the board closer or farther (the same reason as in §4.3), and the reprojection error hardly grows.
In synthetic images, an 8% error in focal length still gave 0.4 px of reprojection error, while the distance came out 6% too long.
So the focal length is checked by **distance**, check 3.

---

## 6. Board pose: PnP and IPPE

Given the lens, the board's pose $T_{B \to C}$ can be computed from one image (the PnP problem).
For a flat board, AuraCalib uses IPPE (Infinitesimal Plane-based Pose Estimation) [4].
IPPE solves the pose analytically from the plane's homography and returns **two solutions** [4, 10].

When the board is small in the image, or nearly faces the camera, there is little perspective to go on.
Two poses tilted opposite ways about the line of sight then give almost the same image (Figure 7).
Picking the wrong one turns the board by tens of degrees.

So, for the frames used in the camera-to-head calibration (§7), a frame is dropped when the second solution's reprojection error is less than 1.5 times the first's.
For the frames it keeps, it refines the first solution with Levenberg–Marquardt (`solvePnPRefineLM`).

![IPPE's two solutions](figures/ippe.en.svg)

*Figure 7. (a) Two poses, tilted ±25°. (b) Their images: they can be told apart at 35 cm, but are nearly the same at 150 cm.*

The Check screen (§5, §8.1) uses IPPE's first solution as it is. If it picks the wrong pose, the grid is drawn far off, which the user can see.

---

## 7. Camera to head: hand–eye calibration

### 7.1 $AX = XB$

The camera is fixed to the head (the glasses), so $X = T_{C \to H}$ is constant but unknown.
With the board fixed on a wall, the user takes $n$ views while changing the head's direction and position.
For view $i$, the glasses' tracking gives the head pose $H_i = T_{H \to W}^{(i)}$, and the image gives $B_i = T_{B \to C}^{(i)}$.
The board does not move, so its place in the world is the same in every view:

$$
H_i\, X\, B_i = T_{B \to W} = H_j\, X\, B_j
$$

Rearranged, this is the equation of robot hand–eye calibration [5, 6, 7]:

$$
A\,X = X\,B, \qquad A = H_j^{-1} H_i, \quad B = B_j\, B_i^{-1}
$$

$A$ is how the head moved between the two views, and $B$ is how the camera moved, as seen through the board (Figures 8a and 8b).
In robot terms, the head is the "gripper", the world the "base", and the board the "target".

Figure 8a draws these transforms as a scene.
Each arrow maps points in its tail's axes to its head's: board → camera ($B_i$) → head ($X$) → world ($H_i$).
Wherever the head is, the path ends at the same board, fixed to the wall, so the two paths are equal.
Multiplying both sides by $H_j^{-1}$ on the left and $B_i^{-1}$ on the right gives $AX = XB$.

![The transforms of hand–eye calibration](figures/handeye_scene.en.svg)

*Figure 8a. The transforms of hand–eye calibration. The head (and the camera) at two places, $i$ and $j$, looking at a board that stands still.*

![Hand–eye calibration](figures/handeye.en.svg)

*Figure 8b. Two views of a board that stands still tie the head's motion $A$ to the camera's motion $B$ through $X$.*

### 7.2 Park and Martin's solution

Split $AX = XB$ into rotation and translation:

$$
R_A R_X = R_X R_B, \qquad (R_A - I)\,\mathbf{t}_X = R_X\,\mathbf{t}_B - \mathbf{t}_A
$$

Take logarithms of the rotation equation ($\log$ maps a rotation matrix to its rotation vector). With rotation vectors $\boldsymbol{\alpha} = \log R_A$ and $\boldsymbol{\beta} = \log R_B$:

$$
\boldsymbol{\alpha} = R_X\, \boldsymbol{\beta}
$$

Park and Martin [5] gave, in closed form, the rotation that minimises $\sum_k \| R_X \boldsymbol{\beta}_k - \boldsymbol{\alpha}_k \|^2$ over many pairs of views:

$$
R_X = (M^\top M)^{-1/2} M^\top, \qquad M = \sum_k \boldsymbol{\beta}_k\, \boldsymbol{\alpha}_k^\top
$$

With $R_X$ known, the translation equation is linear in $\mathbf{t}_X$, so all pairs are stacked and solved by least squares.
AuraCalib uses OpenCV's `calibrateHandEye` with `CALIB_HAND_EYE_PARK`.

### 7.3 Motions that cannot be solved

The coefficient $(R_A - I)$ in the translation equation is singular along the axis of rotation $\mathbf{a}$: $(R_A - I)\,\mathbf{a} = \mathbf{0}$.
So if the head turns about **one axis only**, any camera position along that axis satisfies the equations, and the translation is not determined (Figure 9).
The rotation is not determined either, with a single axis.
Tsai and Lenz [6] also show that rotations about at least two non-parallel axes are needed, and that larger rotations give better accuracy.

The trap is that **the spread of the board's position still comes out small** in this case, so the spread alone cannot reveal the failure.
AuraCalib computes the eigenvalues of the 3×3 second-moment matrix of the head's rotation vectors, taken from the first view.
If the rotation about the **second largest direction** (the square root of that eigenvalue, an RMS angle) is under 5°, the result is not used.
The on-screen hints ask, in turn, for turns left and right, up and down, head tilts and half-steps sideways (16 views).

![One axis is not enough](figures/axis.en.svg)

*Figure 9. Only shaking the head leaves the camera's position along the axis of turn undecided.*

### 7.4 Taking views and accepting a result

- A view is taken when the head and the board have stayed still for 0.7 s. Still means the head moved less than 4 mm and 0.6°, and the board less than 6 mm and 1°.
- A view is taken only if the head is turned at least 6°, or moved at least 8 cm, from every earlier view.
- Head poses more than 0.5 s old when processed are not used (so no view is taken while head tracking has stopped). The time offset between image and head pose is avoided by taking views only while still.
- With the solved $X$, the board's world pose $H_i X B_i$ is computed for every view, and its RMS spread measures quality:
  - below 5 mm is good;
  - the result is not used if the spread is over 15 mm, if the camera is over 15 cm from the head's centre, or if the second rotation is under 5°.

In synthetic data with the expected noise (board ±2 mm and 0.3°, head ±1 mm and 0.1°), 16 views estimated $X$ to within about 5 mm and 0.4°.

**Example measurement** (2026-12-20, 16 views): the camera was 0.7 cm left of, 2.2 cm above and 2.3 cm in front of the head's centre. The spread was 6.0 mm and 0.83°, just over the 5 mm threshold for good, so the app recommended measuring again.

---

## 8. Drawing on optical see-through glasses, and the errors left

### 8.1 Drawing a thing where it is

The world pose of something the camera sees is the chain of three transforms:

$$
T_{B \to W} = T_{H \to W}\; T_{C \to H}\; T_{B \to C}
$$

A panel placed there (a Jetpack XR `PanelEntity`, for example) is rendered by the system for each eye.
The Check screen's "check by eye" uses this equation to draw an orange grid in the air over the board.
If the lens, the camera-to-head calibration and the head tracking are all right, the grid lies on the real board as seen through the glasses.

### 8.2 Who calibrates what

Research on optical see-through displays has methods such as SPAAM [8], which estimate the eye and display projection together [9].
AuraCalib splits the work instead:

| Part | Calibrated by |
|---|---|
| Rendering from head to each eye, interpupillary distance | The AURA system and its settings (factory calibration) |
| The head's place in the world | AURA's tracking (every frame) |
| Lens $K, \mathbf{d}$ | AuraCalib ① (once per camera) |
| Camera to head $T_{C \to H}$ | AuraCalib ② (once per glasses) |

### 8.3 Error budget

Counting only the camera-to-head calibration and head motion, the apparent offset of a thing at distance $d$ is roughly:

$$
\delta \approx \|\delta\mathbf{t}_X\| + d\,\delta\theta_X + d\,\omega\,\Delta t
$$

- The first term is the error in the camera's position. It carries over one to one.
- The second is the error in its direction, which grows with distance: 0.4° at 0.5 m gives 3.5 mm.
- The third comes from the head's angular speed $\omega$ and the delay $\Delta t$ from image to display. It is small while the head is still.

Other errors add to these:

- Lens error: a focal length off by $\delta f / f$ makes distances off by about the same fraction (§5). 1% at 0.5 m is about 5 mm.
- Noise in the board's pose, and the error of the head tracking itself.
- The system's rendering calibration, and the difference between the user's eyes and the system's assumption.

---

## 9. Related: alignment by touch (being tried in a separate app, PuckPhone)

We are also trying the system's **hand tracking** as the ruler, in place of the board and the hand–eye calibration.
This is not part of AuraCalib; it is being tried in another app by the same author (PuckPhone).

- The user touches **marks printed** on a camera-tracked plate (a film) with the tip of the index finger.
- Each touch pairs the touched position (from hand tracking) with the mark's position (from camera tracking and $T_{C \to H}$ of §7): five marks at each of three places, fifteen pairs in all.
- From these pairs, a rigid correction in head coordinates is computed with Horn's closed-form solution [13].

This correction brings camera-tracked positions into line with **the hand tracking's frame**; the user's eyes play no part.
**If** the hand tracking is drawn in the same frame as the display (the fingertips the system draws lie on the real fingers as the user sees them), the overlay with the display is corrected too.
How far that assumption holds has not yet been checked.

Whereas SPAAM [8] has the user align displayed points with real ones by eye, this method has no alignment by eye, and estimates only a 6-DoF correction, not a projection matrix.

---

## 10. Limits and future work

- The lens needs to be measured only once per camera (per device). The camera-to-head transform may change if the glasses are swapped or bent hard, and must then be measured again.
- The distortion cannot be trusted where few points were seen near the corners of the view. The guidance to fill the corners can still be improved.
- The time offset between head tracking and images (tens of milliseconds) is avoided by taking views while still. Tracking moving objects would need interpolation in time.
- There is no fine-tuning to the user's own eyes (SPAAM-like methods) yet. The method in §9 is still experimental.

---

## References

1. Z. Zhang, "A flexible new technique for camera calibration," *IEEE Trans. Pattern Analysis and Machine Intelligence*, vol. 22, no. 11, pp. 1330–1334, 2000.
2. D. C. Brown, "Decentering distortion of lenses," *Photogrammetric Engineering*, vol. 32, no. 3, pp. 444–462, 1966.
3. S. Garrido-Jurado, R. Muñoz-Salinas, F. J. Madrid-Cuevas, M. J. Marín-Jiménez, "Automatic generation and detection of highly reliable fiducial markers under occlusion," *Pattern Recognition*, vol. 47, no. 6, pp. 2280–2292, 2014.
4. T. Collins, A. Bartoli, "Infinitesimal plane-based pose estimation," *International Journal of Computer Vision*, vol. 109, no. 3, pp. 252–286, 2014.
5. F. C. Park, B. J. Martin, "Robot sensor calibration: solving AX = XB on the Euclidean group," *IEEE Trans. Robotics and Automation*, vol. 10, no. 5, pp. 717–721, 1994.
6. R. Y. Tsai, R. K. Lenz, "A new technique for fully autonomous and efficient 3D robotics hand/eye calibration," *IEEE Trans. Robotics and Automation*, vol. 5, no. 3, pp. 345–358, 1989.
7. Y. C. Shiu, S. Ahmad, "Calibration of wrist-mounted robotic sensors by solving homogeneous transform equations of the form AX = XB," *IEEE Trans. Robotics and Automation*, vol. 5, no. 1, pp. 16–29, 1989.
8. M. Tuceryan, N. Navab, "Single point active alignment method (SPAAM) for optical see-through HMD calibration for AR," in *Proc. IEEE and ACM International Symposium on Augmented Reality (ISAR 2000)*, pp. 149–158, 2000.
9. J. Grubert, Y. Itoh, K. Moser, J. E. Swan II, "A survey of calibration methods for optical see-through head-mounted displays," *IEEE Trans. Visualization and Computer Graphics*, vol. 24, no. 9, pp. 2649–2662, 2018.
10. R. Hartley, A. Zisserman, *Multiple View Geometry in Computer Vision*, 2nd ed., Cambridge University Press, 2004.
11. G. Bradski, "The OpenCV Library," *Dr. Dobb's Journal of Software Tools*, 2000. OpenCV 4.12 documentation (`calibrateCamera`, `solvePnP`, `calibrateHandEye`): https://docs.opencv.org/4.x/
12. J. J. Moré, "The Levenberg–Marquardt algorithm: implementation and theory," in *Numerical Analysis*, Lecture Notes in Mathematics, vol. 630, Springer, pp. 105–116, 1978.
13. B. K. P. Horn, "Closed-form solution of absolute orientation using unit quaternions," *Journal of the Optical Society of America A*, vol. 4, no. 4, pp. 629–642, 1987.
14. Android Developers, "Jetpack XR SDK" and "CameraCharacteristics" (`LENS_INTRINSIC_CALIBRATION`, `LENS_DISTORTION`): https://developer.android.com/develop/xr · https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics
15. H. Kato, M. Billinghurst, "Marker tracking and HMD calibration for a video-based augmented reality conferencing system," in *Proc. 2nd IEEE and ACM International Workshop on Augmented Reality (IWAR '99)*, pp. 85–94, 1999.
16. ARToolKit Documentation, "ARToolKit Coordinate Systems," Human Interface Technology Laboratory, University of Washington: https://www.hitl.washington.edu/artoolkit/documentation/cs.htm
