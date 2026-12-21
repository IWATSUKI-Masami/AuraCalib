# AuraCalib の理論と実装 — 光学透過グラスのカメラ校正

[English](theory.en.md) ・ 岩月 正見（SMDLab）・ 2026 年 12 月

AuraCalib は、XREAL AURA（Android XR の光学透過型グラス）の前向きカメラを、端末の上だけで校正する Android アプリです。
次の 2 つを測り、端末に保存します。保存した値は、ほかのどのアプリからも読めます。

1. **レンズ**：焦点距離・画像の中心・歪み
2. **カメラと頭の位置関係**：カメラがグラスのどこに、どちらを向いて付いているか

この文書では、なぜこの 2 つが要るのか、それぞれをどの理論でどう求めているのか、結果が正しいことをどう確かめるのかを、図を使って説明します。
使い方の手順は [README](../README.ja.md) にあります。

---

## 1. なぜ校正が要るのか


光学透過グラスでは、現実の物はレンズ越しに目で直接見え、CG はその上に重ねて表示されます。
カメラで見つけた物（ボード、パック、マーカーなど）の上に CG をぴったり重ねるには、次の 3 つの変換が要ります。

- 物がカメラから見てどこにあるか
- カメラが頭のどこにあるか
- 頭が世界のどこにあるか

AURA では、3 つめはグラスの追跡（6DoF）が毎フレーム与え、頭から両目への描画もシステムが行います。
足りないのは前の 2 つです。

- **物がカメラから見てどこにあるか**を画像から求めるには、カメラの**レンズの値**（焦点距離・画像の中心・歪み）が要ります。
  AURA のアプリが開けるカメラ（ID 0、1280×720）は、2026 年 12 月に確かめた端末では、Camera2 API の `LENS_INTRINSIC_CALIBRATION` と `LENS_DISTORTION` を返しませんでした。そのため、自分で測る必要があります。
  なお、追跡用のカメラ（左右 2 台）はシステム専用で、アプリからは開けません。
- **カメラが頭のどこにあるか**は、どの API からも得られません。

![AuraCalib の全体像](figures/overview.ja.svg)

*図 1　AuraCalib が測るもの（① レンズ、② カメラと頭）と、それを使う側。*

---

## 2. 座標系と記法

4 つの座標系を使います（図 2）。

| 記号 | 座標系 | 軸の向き |
|---|---|---|
| $B$ | ボード（校正板） | 左上の角が原点、x は列の方向、y は行の方向、z は板の奥 |
| $C$ | カメラ（OpenCV の慣習） | x 右・y 下・z 前 |
| $H$ | 頭（Jetpack XR の `ArDevice` の姿勢） | x 右・y 上・z 後ろ |
| $W$ | 世界（追跡の原点、perception space） | y 上 |

$T_{A \to B}$ は、座標系 $A$ で表した点を座標系 $B$ で表す 4×4 の剛体変換です。

$$
T_{A \to B} = \begin{bmatrix} R & \mathbf{t} \\ \mathbf{0}^\top & 1 \end{bmatrix}, \qquad \mathbf{p}_B = R\,\mathbf{p}_A + \mathbf{t}
$$

変換は右から順にかかります。たとえば $T_{H \to W}\,T_{C \to H}$ は、カメラ → 頭 → 世界の順です。

![座標系と変換](figures/frames.ja.svg)

*図 2　座標系と変換。$T_{B \to C}$ は画像から、$T_{H \to W}$ はグラスの追跡から毎回得られる。求めたいのは $X = T_{C \to H}$。*

### 2.1 世界の点が画素になるまで

校正のすべては、**世界の 3 次元の点が、画像や表示の 2 次元の点（画素）に射影される**しくみのモデルです（図 2b）。

$$
\begin{pmatrix} u \\ v \end{pmatrix} = \pi_{K,\mathbf{d}}\!\left( X^{-1} H^{-1}\, \mathbf{p}_W \right)
$$

世界の点 $\mathbf{p}_W$ は、頭の姿勢 $H$ で頭の座標へ、カメラの位置 $X$ でカメラの座標へ移り、最後にレンズ $\pi_{K,\mathbf{d}}$（§3）で画素 $(u, v)$ になります。
3 次元から 2 次元へ移るこの最後の段で、奥行きの情報が失われます。
そのため、1 つの画素からは「その方向のどこか」しか分からず、大きさの分かっている物（ボード）を写して初めて、距離まで決まります（§6）。

グラスの表示も同じ形をしています。頭の座標の点は、目の位置 $E$ と表示の投影で、片目ずつ表示の画素になります。
カメラで見た物を表示に重ねるには、カメラへの道筋（$T_{B \to C}$、$X$）を逆にたどって頭や世界の点を求め、目と表示への道筋（$E$、$Q$）で描きます。
どこか 1 つの段の値がずれると、重ねた物がずれて見えます。

- ① レンズの校正（§4）は $K, \mathbf{d}$ を求めます。
- ② 手眼校正（§7）は $X$ を求めます。
- ③ 表示の校正は $E$ と表示の投影を求めます。AURA ではシステムが受け持ちます（§8）。

![世界の点が画素になるまで](figures/projection.ja.svg)

*図 2b　世界の点から画素まで。カメラと、グラス（右に拡大）の上の頭・目・表示。矢印 1 本が変換 1 つ（ARToolKit の説明 [16] と、Kato と Billinghurst [15] の式の形にならった）。*

カメラと目は同じボードを見ていても、見ている場所が数 cm 違います（図 2c）。
カメラの画像のままの位置に描くと、目に見えるボードからずれます。
カメラで求めたボードの位置を、$X$（カメラ → 頭）と $E$（頭 → 目）で目の位置からの見え方に直してから、$Q$ で表示に描く必要があります。
$X$ を求めるのが手眼校正（§7）、$Q\,E$ を求めるのが表示の校正（AURA ではシステム）です。

![カメラと目](figures/camera_eye.ja.svg)

*図 2c　ボードを見るカメラと自分の目（横から）。下はそれぞれに見える景色。カメラは目より上にあるので、カメラの画像ではボードが少し下に写る。*

### 2.2 行列で書く：校正とは、この式の中の値を求めること

世界の点 $(X, Y, Z)$ がカメラの画素 $(u, v)$ になるまでを、行列を省略せずに書きます（同次座標。$s$ は奥行き $Z_C$ で、割り算で消えます）。
右から順に、頭の追跡 $H^{-1}$ で世界 → 頭、カメラの位置 $X^{-1}$ で頭 → カメラ、$[\,I \mid \mathbf{0}\,]$ と $s$ での割り算で 3 次元 → 2 次元、カメラ行列 $K$ で画素、とかかります（図 2d）。

$$
s \begin{bmatrix} u \\ v \\ 1 \end{bmatrix}
= \underbrace{\begin{bmatrix} f_x & 0 & c_x \\ 0 & f_y & c_y \\ 0 & 0 & 1 \end{bmatrix}}_{K}
\underbrace{\begin{bmatrix} 1 & 0 & 0 & 0 \\ 0 & 1 & 0 & 0 \\ 0 & 0 & 1 & 0 \end{bmatrix}}_{[\,I \mid \mathbf{0}\,]}
\underbrace{\begin{bmatrix} r_{11} & r_{12} & r_{13} & t_1 \\ r_{21} & r_{22} & r_{23} & t_2 \\ r_{31} & r_{32} & r_{33} & t_3 \\ 0 & 0 & 0 & 1 \end{bmatrix}}_{X^{-1} = T_{H \to C}}
\underbrace{\begin{bmatrix} h_{11} & h_{12} & h_{13} & h_{14} \\ h_{21} & h_{22} & h_{23} & h_{24} \\ h_{31} & h_{32} & h_{33} & h_{34} \\ 0 & 0 & 0 & 1 \end{bmatrix}}_{H^{-1} = T_{W \to H}}
\begin{bmatrix} X \\ Y \\ Z \\ 1 \end{bmatrix}
$$

実際のレンズでは、割り算と $K$ の間に歪み $\mathbf{d}$（§3.2）が入るので、1 段ずつ書くと次のとおりです。

$$
\begin{bmatrix} X_C \\ Y_C \\ Z_C \\ 1 \end{bmatrix} = X^{-1} H^{-1} \begin{bmatrix} X \\ Y \\ Z \\ 1 \end{bmatrix}
\;\rightarrow\;
\begin{aligned} x &= X_C / Z_C \\ y &= Y_C / Z_C \end{aligned}
\;\rightarrow\;
(x_d, y_d) = \operatorname{dist}(x, y;\ k_1, k_2, p_1, p_2, k_3)
\;\rightarrow\;
\begin{bmatrix} u \\ v \\ 1 \end{bmatrix} = K \begin{bmatrix} x_d \\ y_d \\ 1 \end{bmatrix}
$$

表示（片目ずつ）も同じ形で、目への変換 $E$ と表示への投影 $Q$ をまとめた 3×4 の行列 $G$ で書けます [8, 15]。

$$
w \begin{bmatrix} x_s \\ y_s \\ 1 \end{bmatrix}
= \underbrace{\begin{bmatrix} g_{11} & g_{12} & g_{13} & g_{14} \\ g_{21} & g_{22} & g_{23} & g_{24} \\ g_{31} & g_{32} & g_{33} & g_{34} \end{bmatrix}}_{G = Q\,E}
\, H^{-1} \begin{bmatrix} X \\ Y \\ Z \\ 1 \end{bmatrix}
$$

この式に出てくる値を、いつ変わるかで分けると、次のとおりです。

| 行列 | 中の値 | 自由度 | いつ変わるか | どう得るか |
|---|---|---|---|---|
| $K$ | $f_x, f_y, c_x, c_y$ | 4 | 変わらない（カメラごと） | **校正 ①** レンズ（§4） |
| $\mathbf{d}$ | $k_1, k_2, p_1, p_2, k_3$ | 5 | 変わらない（カメラごと） | **校正 ①** レンズ（§4） |
| $X^{-1} = T_{H \to C}$ | $r_{ij}$（回転、自由度 3）、$t_i$（3） | 6 | 変わらない（カメラは頭に固定） | **校正 ②** 手眼校正（§7） |
| $G = Q\,E$ | $g_{ij}$（定数倍を除いて 11） | 11 | 変わらない（かけ直すと少し変わる） | **校正 ③** 表示（AURA ではシステム） |
| $H^{-1} = T_{W \to H}$ | $h_{ij}$（回転 3、平行移動 3） | 6 | 毎フレーム | 頭の追跡で**測る**（校正ではない） |
| $T_{B \to C}$（校正中のボード） | 回転 3、平行移動 3 | 6 | 写すたび | 校正の中で一緒に**推定する**（PnP、§6） |

つまり**校正とは、3 次元の点と、それが写った画素の組をたくさん集めて、この式の中で変わらない値（$K, \mathbf{d}, X$、表示なら $G$）を求めること**です。
毎回変わる値（頭の姿勢、ボードの姿勢）は、測るか、校正の中で一緒に推定します。
ボードの角は $(X, Y, Z)$ がボードの上で分かっている点なので、ボードを写すことで、この組がたくさん得られます。

![ボードの点が画素になるまで](figures/camera_model.ja.svg)

*図 2d　ボードの点 $\mathbf{p}_B$ が画素 $(u, v)$ になるまで（ARToolKit の座標系の説明 [16] にならった描き方）。(a) ボード → カメラ、(b) 理想の像の面への透視投影、(c) 歪みと $K$ で画素へ。*

---

## 3. レンズのモデル

### 3.1 ピンホール

カメラ座標の点 $P = (X, Y, Z)$ は、まず正規化した像の座標に移ります。

$$
x = X / Z, \qquad y = Y / Z
$$

歪みがなければ、画素の座標は次のとおりです。

$$
u = f_x\,x + c_x, \qquad v = f_y\,y + c_y
$$

ここで $f_x, f_y$ は焦点距離（画素単位）、$(c_x, c_y)$ は画像の中心（光軸が像の面と交わる点）です。
まとめてカメラ行列 $K$ と書きます。

$$
K = \begin{bmatrix} f_x & 0 & c_x \\ 0 & f_y & c_y \\ 0 & 0 & 1 \end{bmatrix}
$$

### 3.2 歪み（Brown のモデル）

実際のレンズは、像の端ほど直線を曲げます。AuraCalib は OpenCV と同じ 5 項のモデルを使います [2, 11]。
$r^2 = x^2 + y^2$ として、

$$
\begin{aligned}
x_d &= x\,(1 + k_1 r^2 + k_2 r^4 + k_3 r^6) + 2 p_1 x y + p_2 (r^2 + 2x^2) \\
y_d &= y\,(1 + k_1 r^2 + k_2 r^4 + k_3 r^6) + p_1 (r^2 + 2y^2) + 2 p_2 x y
\end{aligned}
$$

$$
u = f_x\,x_d + c_x, \qquad v = f_y\,y_d + c_y
$$

- $k_1, k_2, k_3$ は**放射方向**の歪みです。中心からの距離だけで決まり、樽形・糸巻き形の歪みになります。
- $p_1, p_2$ は**接線方向**の歪みです。主にレンズの要素の偏心（光軸のずれ）から生じます [2]。

この 9 個の値（$f_x, f_y, c_x, c_y, k_1, k_2, p_1, p_2, k_3$）をまとめて「レンズの値」と呼びます。

![ピンホールと歪み](figures/lens.ja.svg)

*図 3　(a) ピンホールの投影。(b) AURA のカメラで測った歪み（見やすいように 4 倍にしたもの）。歪みは像の端ほど大きい。*

多項式の歪みは、点が無かった範囲の外では当てになりません。
そのため、校正には**像の四隅と四辺の近くに写った点**が欠かせません（§4.4）。

---

## 4. レンズの校正

### 4.1 ChArUco ボード

校正には、印刷した ChArUco ボード（7×5 マス、1 マス 33 mm、マーカーは 1 マスの 7/9 の 25.7 mm、ArUco の辞書 `DICT_5X5_100`）を使います（図 4）。
ボードの PDF は [docs/LensBoard_7x5_33mm.pdf](LensBoard_7x5_33mm.pdf) にあります。実寸（100%）で印刷し、平らな板に貼ります。

- 白いマスにある ArUco マーカー [3] には、それぞれ番号があります。そのため、ボードの一部しか写っていなくても、どの角が見えたかが分かります。
- 黒いマスどうしが接する**内側の角（24 点）**を、サブピクセルの精度で求めます。マーカーの角より、チェッカーの角のほうが位置が正確です。

AuraCalib は、1 枚の画像で 10 点以上の角が見えたときだけ使います。
さらに、ボード面から画像へのホモグラフィを RANSAC で求め、3 px より外れた角は取り除きます。
平面上の点は、ホモグラフィ 1 つで画像に移ります。そのため、これに合わない角は、見つけ違いと判断できます。

![ChArUco ボード](figures/charuco.ja.svg)

*図 4　校正に使う ChArUco ボード。赤い点が内側の角（番号は OpenCV の ID）。*

### 4.2 Zhang の方法

レンズの値を求める標準的な方法は、Zhang の平面校正 [1] です。ボードの面を $Z = 0$ とすると、ボード上の点 $(X, Y)$ と画像の点 $(u, v)$ は、ホモグラフィ $\mathsf{H}$ で結ばれます。

$$
s \begin{bmatrix} u \\ v \\ 1 \end{bmatrix} = K \begin{bmatrix} \mathbf{r}_1 & \mathbf{r}_2 & \mathbf{t} \end{bmatrix} \begin{bmatrix} X \\ Y \\ 1 \end{bmatrix} = \mathsf{H} \begin{bmatrix} X \\ Y \\ 1 \end{bmatrix}
$$

$\mathbf{r}_1, \mathbf{r}_2$ は回転行列の列なので、互いに直交し、長さが等しくなります。
$\mathsf{H} = [\mathbf{h}_1\ \mathbf{h}_2\ \mathbf{h}_3]$、$\Omega = K^{-\top} K^{-1}$ とすると、ボード 1 枚から次の 2 つの式が得られます。

$$
\mathbf{h}_1^\top \Omega\, \mathbf{h}_2 = 0, \qquad \mathbf{h}_1^\top \Omega\, \mathbf{h}_1 = \mathbf{h}_2^\top \Omega\, \mathbf{h}_2
$$

$\Omega$ は対称行列で、未知数は 5 つです（スキューを 0 とすれば 4 つ）。
このため、向きの違うボードが 3 枚以上（スキューを 0 とすれば 2 枚以上）あれば、$K$ を線形に解けます [1, 10]。
OpenCV の `calibrateCamera` の初期値の求め方はこれと少し違います（画像の中心を真ん中に置いて焦点距離を推定します）が、そのあとの最小化は同じです。
ここで得た $K$ と各ボードの姿勢 $(R_i, \mathbf{t}_i)$ を初期値として、全ての角の**再投影誤差**を、歪みも含めて Levenberg–Marquardt 法で最小にします [12]。

$$
\min_{K,\,\mathbf{d},\,\{R_i, \mathbf{t}_i\}} \sum_i \sum_j \left\| \mathbf{u}_{ij} - \pi(K, \mathbf{d}, R_i, \mathbf{t}_i, \mathbf{X}_j) \right\|^2
$$

ここで $\pi$ は §3 の投影、$\mathbf{d} = (k_1, k_2, p_1, p_2, k_3)$ です。
AuraCalib は OpenCV の `calibrateCamera` でこれを解き、結果の良し悪しを RMS 再投影誤差で表します。

$$
\mathrm{rms} = \sqrt{\tfrac{1}{N} \textstyle\sum \|\mathbf{u}_{ij} - \hat{\mathbf{u}}_{ij}\|^2}
$$

### 4.3 なぜボードを傾けるのか

正面を向いたボードだけでは、焦点距離が決まりません。
ボードが像の面と平行なら、どの角も同じ奥行き $Z$ にあり、像の大きさは $f/Z$ だけで決まります。
$f$ と $Z$ を同じ割合で大きくしても、像はまったく同じです（図 5a）。
ボードを傾けると、手前と奥で奥行きが変わり、遠近の付き方が $f$ によって変わります（図 5b）。
Zhang も、全ての面が平行だと解けないことを示しています [1]。

![傾きと焦点距離](figures/tilt.ja.svg)

*図 5　(a) 正面向きでは、$(f, Z)$ と $(1.3f, 1.3Z)$ が同じ像になる。(b) 35° 傾けると像が違う（距離だけを $f$ に比例して変えた場合）。*

### 4.4 画面の案内（15 か所）

このため AuraCalib は、ボードを置いてほしい位置と向きを、カメラ映像の上に**橙の枠**で 1 つずつ示します（図 6）。

- 1–5 か所目：視野の中央で、正面と、上下左右に 35° 傾けた向き（焦点距離と画像の中心のため）
- 6–13 か所目：四隅と四辺（歪みのため）
- 14–15 か所目：遠くと近く

見えたボードの四隅が枠の四隅に重なり（位置・傾き・大きさが合い）、0.7 秒止まると、自動でその画像が採られます。
枠は、前回の校正値で描きます。初回は、画角 76° と仮定して描きます。

![15 か所の案内](figures/targets.ja.svg)

*図 6　画面に出す 15 か所の枠（初回の仮定のレンズで描いたもの）。*

### 4.5 結果の判定

- rms が 0.6 px 未満なら「良好」としています。
- 次の場合は結果を使わず、履歴にだけ残します。
  - rms が 2 px を超える
  - 焦点距離が画像の幅の 0.15〜2.5 倍の外にある
  - 画像の中心が、画像の真ん中から幅・高さの 15% より離れている
- 視野を 3×3 に分け、それぞれの区画で見つかった角の数を記録します（`coverage3x3`）。
  端の区画に角が少ないと、歪みの値はそこで当てになりません。

**実測の例**（AURA 1 台、2026-12-20）：録画から PC で解き直した値です（`tools/calibrate_lens.py`、60 枚）。

| 値 | 結果 |
|---|---|
| $f_x, f_y$ | 870.2 / 872.9 px（画角 72.7° × 44.8°） |
| $c_x, c_y$ | 632.7 / 364.6 px |
| $k_1, k_2, p_1, p_2, k_3$ | −0.031, −0.056, 0.0033, −0.0016, 0.158 |
| rms | 0.26 px |
| 3×3 の角の数 | 上段 10 / 213 / 10、中段 14 / 628 / 33、下段 0 / 268 / 10 |

四隅の角が少ないため、視野の隅の歪みには、まだ不確かさが残っています。

---

## 5. レンズが合っているかの確かめ方

「確認」の画面では、保存した値で次の 3 つを確かめます。

1. **直線**：歪みを補正した映像に、輪郭の線画と補助線を重ねます。ドア枠や机の縁が、**視野の端まで**まっすぐなら、歪みの値は合っています。
2. **再投影**：見えたボードの姿勢を求め（§6）、校正値で角を描き戻して、ずれを画素で表示します（1 px 未満なら良い）。
3. **距離**：カメラからボードまでの距離を表示し、巻尺で測った値と比べます。

2 だけでは不十分です。
焦点距離が少し違っていても、ボードの姿勢が距離をずらしてその分を吸収するので（§4.3 と同じ理由）、再投影のずれはほとんど増えません。
合成画像では、焦点距離が 8% 違っても、ずれは 0.4 px のままでした。そのかわり、距離は 6% 長く出ました。
このため、焦点距離は 3 の**距離**で確かめます。

---

## 6. ボードの姿勢：PnP と IPPE

レンズの値が分かれば、1 枚の画像からボードの姿勢 $T_{B \to C}$ を求められます（PnP 問題）。
平らなボードには、IPPE（Infinitesimal Plane-based Pose Estimation）[4] を使います。
IPPE は平面のホモグラフィから姿勢を解析的に求め、**2 つの解**を返します [4, 10]。

ボードが小さく写るときや、ほぼ正面を向いているときは、遠近の手がかりが弱くなります。
すると、視線に対して反対向きに傾いた 2 つの姿勢が、ほとんど同じ像になります（図 7）。
片方を誤って選ぶと、ボードの向きが数十度も違ってしまいます。

そこで、カメラと頭の位置合わせ（§7）に使う画像では、2 つめの解の再投影誤差が 1 つめの 1.5 倍未満なら、その画像を使いません。
使う画像では、1 つめの解を Levenberg–Marquardt 法で磨きます（`solvePnPRefineLM`）。

![IPPE の 2 つの解](figures/ippe.ja.svg)

*図 7　(a) ±25° に傾いた 2 つの姿勢。(b) その像。35 cm では見分けられるが、150 cm ではほぼ同じ。*

「確認」の画面（§5、§8.1）は、IPPE の 1 つめの解をそのまま使います。ここで向きを取り違えると、マス目が大きく外れて描かれるので、目で気づけます。

---

## 7. カメラと頭の位置合わせ：手眼校正

### 7.1 $AX = XB$

カメラは頭（グラス）に固定されています。そのため $X = T_{C \to H}$ は一定ですが、未知です。
ボードを壁に固定し、頭の向きと位置を変えながら $n$ 回撮ります。
$i$ 回目について、グラスの追跡から頭の姿勢 $H_i = T_{H \to W}^{(i)}$ が、画像から $B_i = T_{B \to C}^{(i)}$ が得られます。
ボードは動かないので、どの回でも、ボードの世界での位置は同じです。

$$
H_i\, X\, B_i = T_{B \to W} = H_j\, X\, B_j
$$

これを変形すると、ロボットの手先カメラの校正（hand-eye calibration）と同じ式になります [5, 6, 7]。

$$
A\,X = X\,B, \qquad A = H_j^{-1} H_i, \quad B = B_j\, B_i^{-1}
$$

$A$ は 2 回のあいだに頭がどう動いたか、$B$ はカメラがどう動いたか（ボードを通して見たもの）です（図 8a、8b）。
ロボットの言葉に置き換えると、頭が「手先」、世界が「土台」、ボードが「対象」にあたります。

図 8a は、この変換を場面として描いたものです。
矢印は「根元の座標の点を、矢印の先の座標で表す」変換で、ボード → カメラ（$B_i$）→ 頭（$X$）→ 世界（$H_i$）の順につながります。
頭がどこにあっても、たどり着く先は同じボード（壁に固定）なので、2 本の道筋は等しくなります。
等しいと置いた式の両辺に、左から $H_j^{-1}$、右から $B_i^{-1}$ を掛けると $AX = XB$ になります。

![手眼校正の座標変換](figures/handeye_scene.ja.svg)

*図 8a　手眼校正の座標変換。頭（とカメラ）を $i$ と $j$ の 2 か所に置いて、動かないボードを見る。*

![手眼校正](figures/handeye.ja.svg)

*図 8b　動かないボードを 2 回見ると、頭の動き $A$ とカメラの動き $B$ が $X$ で結ばれる。*

### 7.2 Park–Martin の解法

$AX = XB$ を回転と並進に分けます。

$$
R_A R_X = R_X R_B, \qquad (R_A - I)\,\mathbf{t}_X = R_X\,\mathbf{t}_B - \mathbf{t}_A
$$

回転の式の両辺の対数をとります（$\log$ は回転行列を回転ベクトルに移す写像）。回転ベクトルを $\boldsymbol{\alpha} = \log R_A$、$\boldsymbol{\beta} = \log R_B$ とすると、次の関係になります。

$$
\boldsymbol{\alpha} = R_X\, \boldsymbol{\beta}
$$

Park と Martin [5] は、多数の組について $\sum_k \| R_X \boldsymbol{\beta}_k - \boldsymbol{\alpha}_k \|^2$ を最小にする回転を、閉じた形で与えました。

$$
R_X = (M^\top M)^{-1/2} M^\top, \qquad M = \sum_k \boldsymbol{\beta}_k\, \boldsymbol{\alpha}_k^\top
$$

$R_X$ が決まれば、並進の式は $\mathbf{t}_X$ について線形なので、全ての組を並べて最小二乗で解きます。
AuraCalib は OpenCV の `calibrateHandEye`（`CALIB_HAND_EYE_PARK`）でこれを解きます。

### 7.3 解けない回し方

並進の式の係数 $(R_A - I)$ は、回転の軸 $\mathbf{a}$ について $(R_A - I)\,\mathbf{a} = \mathbf{0}$ となり、この向きに特異です。
そのため、頭を**1 つの軸のまわりだけ**で回すと、カメラがその軸に沿ってどこにあっても式を満たし、並進が決まりません（図 9）。
回転も、軸が 1 つだけでは決まりません。
Tsai と Lenz [6] も、互いに平行でない 2 つ以上の軸のまわりの回転が要ること、回転が大きいほど精度が上がることを示しています。

厄介なのは、このとき**ボードの位置のばらつきは小さく出る**ことです。そのため、ばらつきだけを見ても失敗に気づけません。
AuraCalib は、最初の回からの頭の回転ベクトルの 2 次モーメント（3×3 の行列）の固有値を求めます。
**2 番目に大きい向きの回転**（その固有値の平方根、RMS の角度）が 5° 未満なら、結果を使いません。
画面の案内も、左右だけでなく、上下・首のかしげ・半歩の移動を順に求めます（16 回）。

![1 軸だけでは決まらない](figures/axis.ja.svg)

*図 9　首を左右に振るだけでは、カメラが回転の軸に沿ってどこにあるかが決まらない。*

### 7.4 採る画像と、結果の判定

- 頭とボードが 0.7 秒止まったときに採ります。止まっているとは、頭が 4 mm・0.6° 未満、ボードが 6 mm・1° 未満しか動いていないことです。
- 前の回と、頭の向きが 6° 以上、または位置が 8 cm 以上違うときだけ採ります。
- 処理の時点で 0.5 秒より古い頭の姿勢は使いません（頭の追跡が止まっているときに採らないため）。画像と頭の時刻のずれは、止まっているときだけ採ることで避けています。
- 求めた $X$ で各回のボードの世界の位置 $H_i X B_i$ を計算し、そのばらつき（RMS）を質の目安にします。
  - 5 mm 未満なら良好です。
  - ばらつきが 15 mm を超える、カメラが頭の中心から 15 cm を超えて離れている、2 番目の回転が 5° 未満、のどれかなら使いません。

予想される雑音（ボード ±2 mm・0.3°、頭 ±1 mm・0.1°）を入れた合成データでは、16 回で、$X$ の誤差はおよそ 5 mm・0.4° でした。

**実測の例**（2026-12-20、16 回）：カメラは頭の中心から右 −0.7 cm、上 +2.2 cm、前 2.3 cm にありました。ばらつきは 6.0 mm・0.83° で、良好の基準（5 mm 未満）をわずかに超えたため、アプリは測り直しを勧めました。

---

## 8. 光学透過での表示と、残る誤差

### 8.1 物を見えた場所に描く

カメラで見た物の世界での姿勢は、3 つの変換をつなげて得られます。

$$
T_{B \to W} = T_{H \to W}\; T_{C \to H}\; T_{B \to C}
$$

この位置に置いたパネル（Jetpack XR の `PanelEntity` など）は、システムが両目の位置から描きます。
「確認」の「目で確認」は、この式でボードの上に橙のマス目を空間に描きます。
レンズ・カメラと頭の位置合わせ・頭の追跡の 3 つが合っていれば、マス目はグラス越しに実物のボードと重なって見えます。

### 8.2 何を誰が校正するのか

光学透過の表示を合わせる研究では、目とディスプレイの投影をまとめて推定する SPAAM [8] などの方法が知られています [9]。
AuraCalib は、それとは役割を分けています。

| 部分 | 校正するもの |
|---|---|
| 頭から両目への描画、瞳孔間距離 | AURA のシステムと本体の設定（工場の校正） |
| 頭の世界での位置 | AURA の追跡（毎フレーム） |
| レンズ $K, \mathbf{d}$ | AuraCalib ①（カメラごとに 1 回） |
| カメラと頭 $T_{C \to H}$ | AuraCalib ②（グラスごとに 1 回） |

### 8.3 誤差の見積もり

カメラと頭の位置合わせと、頭の動きによる分だけを見積もると、距離 $d$ にある物の見かけのずれは、おおよそ次のとおりです。

$$
\delta \approx \|\delta\mathbf{t}_X\| + d\,\delta\theta_X + d\,\omega\,\Delta t
$$

- 第 1 項：カメラの位置の誤差です。そのまま効きます。
- 第 2 項：向きの誤差です。距離に比例します。0.5 m で 0.4° なら、3.5 mm になります。
- 第 3 項：頭の角速度 $\omega$ と、画像から表示までの遅れ $\Delta t$ による誤差です。頭を止めていれば小さくなります。

このほかに、次の誤差が加わります。

- レンズの誤差：焦点距離が $\delta f / f$ だけ違うと、距離がほぼ同じ割合で違って出ます（§5）。1% なら 0.5 m で約 5 mm です。
- ボードの姿勢推定の雑音と、頭の追跡そのものの誤差。
- システムの描画の校正と、本人の目の位置との違い。

---

## 9. 関連：指で触って合わせる補正（別アプリ PuckPhone で試行中）

ボードと手眼校正の代わりに、システムの**手の追跡**を物差しにする方法も試しています。
AuraCalib の機能ではなく、同じ作者の別のアプリ（PuckPhone）での試みです。

- カメラで追跡する板（フィルム）に**印刷した印**を、人差し指の先で触ります。
- 触った位置（手の追跡で得たもの）と、印の位置（カメラの追跡と §7 の $T_{C \to H}$ で得たもの）を、3 か所で 5 点ずつ、計 15 点の対応点として集めます。
- この対応点から、頭の座標での剛体の補正を Horn の閉形式 [13] で求めます。

この補正は、カメラで追跡した位置を、**手の追跡の座標**に合わせるものです。本人の目は関与しません。
手の追跡が表示と同じ座標で描かれている（システムが描く指先が、実物の指に重なって見える）と**仮定すれば**、表示との重なりも同時に直ります。
この仮定がどこまで成り立つかは、まだ確かめていません。

SPAAM [8] が表示の点を目で実物に合わせるのに対し、この方法では目で合わせる操作がありません。また、求めるのは投影行列ではなく、6 自由度の補正だけです。

---

## 10. 限界と今後

- レンズの値は、カメラ（端末）ごとに 1 回測れば足ります。一方、カメラと頭の位置合わせは、グラスを付け替えたり強く曲げたりすると変わりうるので、測り直しが要ります。
- 歪みは、視野の隅に写った点が少ないと当てになりません。四隅を埋める案内の改善が残っています。
- 頭の追跡と画像の時刻のずれ（数十 ms）は、静止して撮ることで避けています。動いている物を追う用途では、時刻を補間する必要があります。
- 本人の目に合わせた微調整（SPAAM のような方法）は、まだありません。§9 の方法も実験段階です。

---

## 参考文献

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
11. G. Bradski, "The OpenCV Library," *Dr. Dobb's Journal of Software Tools*, 2000. OpenCV 4.12 のドキュメント（`calibrateCamera`、`solvePnP`、`calibrateHandEye`）：https://docs.opencv.org/4.x/
12. J. J. Moré, "The Levenberg–Marquardt algorithm: implementation and theory," in *Numerical Analysis*, Lecture Notes in Mathematics, vol. 630, Springer, pp. 105–116, 1978.
13. B. K. P. Horn, "Closed-form solution of absolute orientation using unit quaternions," *Journal of the Optical Society of America A*, vol. 4, no. 4, pp. 629–642, 1987.
14. Android Developers, "Jetpack XR SDK" と "CameraCharacteristics"（`LENS_INTRINSIC_CALIBRATION`、`LENS_DISTORTION`）：https://developer.android.com/develop/xr ・ https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics
15. H. Kato, M. Billinghurst, "Marker tracking and HMD calibration for a video-based augmented reality conferencing system," in *Proc. 2nd IEEE and ACM International Workshop on Augmented Reality (IWAR '99)*, pp. 85–94, 1999.
16. ARToolKit Documentation, "ARToolKit Coordinate Systems," Human Interface Technology Laboratory, University of Washington: https://www.hitl.washington.edu/artoolkit/documentation/cs.htm
