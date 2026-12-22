# AuraCalib — XREAL AURA のカメラ校正

[English](README.md)

AURA のグラスのカメラ（前向き、1280×720）のレンズ（焦点距離・画像の中心・歪み）を、端末の上だけで測るアプリ。
結果は端末に保存され、**ほかのどのアプリからも読める**（PuckPhone、TekkyuAR など）。
カメラの生画像を録って PC で使う機能もある。

- パッケージ：`jp.smdlab.auracalib`（アプリ名「AURA カメラ校正」）
- 普通の 2D アプリ。AURA では空間に浮く画面として開く
- OpenCV 4.12（Maven の `org.opencv:opencv`、arm64 だけ）で ChArUco ボードを見つけ、`calibrateCamera` で解く
- 理論と実装の解説（図・参考文献付き）：[日本語](docs/theory.ja.md)（[PDF](docs/theory.ja.pdf)）・[English](docs/theory.en.md)（[PDF](docs/theory.en.pdf)）

## 必要な場合、要らない場合

**印刷した平らな絵柄や QR コードを追うだけなら、AuraCalib は要らない。** AURA の Android XR が、校正なしで追跡する
（絵柄は ARCore for Jetpack XR の `AugmentedImage`）。実装は、株式会社OnePlanet 徳山禎男さんの記事がコード全文付きで分かりやすい：
[画像トラッキング](https://1planet.co.jp/tech-blog/xreal-aura-android-xr-oneplanet-2612-22)、[QR コードトラッキング](https://1planet.co.jp/tech-blog/xreal-aura-android-xr-oneplanet-2612-21)。
AuraCalib を作るきっかけになった PuckPhone も、今は画像トラッキングを既定にしている。

**カメラ映像を自分で解析して、実世界の位置を知りたいアプリには要る。** たとえば：

- ArUco マーカーを自前のコード（OpenCV）で探す
- 物体認識や骨格推定の結果を、実物の位置に重ねる
- カメラ映像から寸法や位置を測る

## 使い方

1. ボード [docs/LensBoard_7x5_33mm.pdf](docs/LensBoard_7x5_33mm.pdf)（TekkyuAR と同じ。7×5 マス、1 マス 33 mm、DICT_5X5_100）を
   **実寸（100%）で印刷**し、平らな板に貼る（反ると誤差になる）
2. アプリを開き「始める」を押す。画面にはカメラの映像が出る。**橙のワイヤーフレーム**が、ボードを置いてほしい位置と向き
3. ボードを持って動かす。カメラが見ているボードが**青い枠**で出る。橙の枠に重なると緑になる。そのまま止めると、下の帯が伸びる。
   0.7 秒で自動でシャッターが切れ（シャッター音と白いフラッシュ）、次の位置へ進む。
   位置だけでなく**傾きと大きさ（距離）**も合わせる。合わないときは画面の上に「傾きを合わせる」「近すぎる」などと出る
4. 全 15 か所で、視野の中央・四隅・四辺と、いろいろな傾き・距離を集める。届かない位置は「この位置を飛ばす」。
   6 枚以上あれば「ここまでで計算」でも終われる
5. 終わると自動で計算し、ログに結果を出して保存する。誤差（rms）が 0.6 px 未満なら良好。
   誤差が 2 px を超える、焦点距離や画像の中心があり得ない値、のときは使わず（history にだけ残す）、前の校正のままにする

- 橙の枠は、前回の校正結果（無ければカメラ自身の値、それも無ければ画角 76° の推定）で描く。
  初回は推定なので、枠と実物が少しずれても、合格の判定は甘くしてある
- 枠が見にくいときは、ボードをカメラに近づけすぎていないか確かめる。映像を見るために頭を動かすと、カメラの向きも変わる。
  頭は止めて、ボードの方を動かす

### ボードの代わりに小さなフィルムで（「フィルムで始める」）

ボードが無いときは、ArUco マーカーを並べた小さなフィルムでもレンズを測れる：
15 mm の枠を 2.5 mm 間隔で 3 × 7 に並べたもの（全体 50 × 120 mm）。[docs/LensFilm_3x7_15mm.pdf](docs/LensFilm_3x7_15mm.pdf)（A4 に 3 枚。`tools/make_film.py` で作る）を 100 % で印刷し、硬く平らなものに貼る。
16 か所は ArUco マーカー（DICT_4X4_100、ID 50〜70 を行ごとに）で、これでレンズを測る（1 枚に 6 個以上写ればよい）。
四隅と中央（マーカー 50・52・60・68・70 の場所）は番号付きの十字：フィルム上の位置が分かった点で、アプリがカメラを手に合わせるときに指先で触れる。
1 枚で両方に使えるので、貼ったまま使い続けられる。

1. 「フィルムで始める」を押す。**フィルムを横向きに持つ**（長い辺を左右に）。橙の枠は、ボードより小さく近い（20〜40 cm）
2. 19 か所：中央の傾き 5、四隅 4、四辺 4、その間 4、遠く・近く 2。頭は止めてフィルムの方を動かす。マーカーに指をかけない
3. 計算と保存はボードと同じ。lens.json の `board` にどちらで測ったかが入り、画像は `calibrations/<日時>-film/` に残る

フィルムの角はボードのチェッカーの角ほど鋭くなく、フィルムも小さいので、誤差はボードの 3 倍くらいになる：
PC の合成画像では、フィルム 19 枚で焦点距離 0.1〜0.5 %、画像の中心 2 px 以内（ボードは 0.1 % 以内）。結果は「確認」の線画で確かめる

## 校正が合っているかの確認（「確認」ボタン）

校正したあと、「確認」を押すと、保存した校正値で今の映像を確かめられる。押すたびに
**歪み補正あり → 補正なし → 終わり** と切り替わる。

- **線画と補助線**：映像の輪郭を水色の線画で出し、白い補助線（縦横それぞれ 1/4・1/2・3/4）を重ねる。
  「補正あり」で、ドア枠・机の縁・窓枠のような実物の直線が、**視野の端まで補助線と平行にまっすぐ**なら、歪みの値は合っている。
  「補正なし」と見比べると、補正で何が変わったかがわかる
- **ボードの照合**：ボードを見せると、校正値で計算したボードの位置に橙のマス目を描き、上に次の値を出す（3 秒ごとにログにも残る）
  - **ずれ（px）**：見えた角と、校正値で計算した角の差。1 px 未満なら良い、2 px 以上なら合っていない。
    「補正なし」では、歪みを無視したときのずれも出るので、歪みの値が効いているかがわかる
  - **距離（mm）**：カメラからボードの中心まで。**巻尺で測った距離と比べる**。焦点距離が違うと、この距離がその割合で違って出る
  - **傾き（°）**：ボードの面とカメラの向き
- **目で確認**（目とカメラの位置合わせが済んでいるとき）：ボードを見ると、校正値で計算したボードの位置に、
  **橙のマス目が空間に**出る（窓の中ではない）。レンズ・目とカメラの位置合わせ・頭の追跡の 3 つが合っていれば、
  グラス越しに実物のボードにぴったり重なる。マス目の上に、ずれ・距離・傾きが出る。頭を止めて見る（動かすと追跡の遅れの分ずれる）
- 注意：ボード 1 枚の照合では、焦点距離や画像の中心が違っていても、ボードの位置が少しずれるだけで、**ずれ（px）はほとんど増えない**
  （PC の合成画像で、焦点距離 8% 違いでも 0.4 px のまま。距離は 6% 長く出た）。焦点距離は距離で、歪みは線画で確かめる

空間に描くため、アプリは**全空間（managed）**で開く（`XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED`）。
窓は起動したときの正面の、目線の少し下に置き、つかんで動かせる。
AURA はパネルの大きさを画素数で決める（約 2550 px/m、メートルで頼んだ大きさは使われない）ので、作ったあとに倍率で実寸に合わせている。

カメラの許可ダイアログが押せないときは、先に許可しておく。

```powershell
& $adb shell pm grant jp.smdlab.auracalib android.permission.CAMERA
```

## 目とカメラの位置合わせ（「目の位置合わせ」ボタン）

光学透過で、カメラが追跡した物（ボード、パック）の上に画面を重ねるには、**カメラが頭のどこに、どちら向きに付いているか**が要る。
グラスの表示は、頭の位置（AURA の追跡）から両目の見え方を描くので、カメラから頭への 4×4 の変換がわかれば、
カメラで見た物を空間のその場所に描ける。この変換を測る。

1. 先にレンズを校正しておく（レンズの値で、ボードの位置と向きを求めるため）
2. ボードを**壁に貼るなどして固定**する（測る間は動かさない）。50 cm〜1 m 離れて立つ
3. 「目の位置合わせ」を押す。画面の上の指示（「少し左を向く」「首を右にかしげる」「半歩右へ動いて…」など）に合わせて、
   **ボードを見たまま頭の向きと位置を変えて止める**。頭とボードが 0.7 秒止まると、シャッター音で 1 回分が採られる。
   前と同じ向き（6° 未満かつ 8 cm 未満の違い）では採られない
4. 16 回で自動で計算する。8 回以上あれば「ここまでで計算」でも終われる。もう一度押すと途中でやめる
5. ログに、カメラが頭の中心からどこにあるか（cm）と、**ボードの位置のばらつき**（mm、°）が出る。
   ばらつきが 5 mm 未満なら良好。次のときは使わない（history にだけ残す）：カメラが頭の中心から 15 cm 以上離れている、
   ばらつきが 15 mm 以上、**頭の回し方が 1 方向に偏っている**（左右に振るだけだと、カメラの位置が決まらないまま、ばらつきだけは小さく出る。
   2 番目に大きく回した向きの回転が 5° 未満なら使わない。上下やかしげも入れる）

- しくみ：ボードは動かないので、どの回でも「頭の位置 × カメラ→頭 × カメラから見たボード」が同じ場所になるはず。
  これを満たすカメラ→頭を、ロボットの手先カメラの校正と同じ方法（OpenCV の calibrateHandEye、Park–Martin 法）で解く。
  PC の合成データでは、予想される雑音（ボード ±2 mm・0.3°、頭 ±1 mm・0.1°）で、16 回でおよそ 5 mm・0.4° の誤差
- 頭の位置は ARCore for Jetpack XR（`ArDevice`）から読む。権限 `android.permission.HEAD_TRACKING` が要る。
  0.5 秒より古い頭の位置は使わない（止まっているのに「頭の位置が取れていない」と出続けるなら、頭の位置が更新されていない）
- ボードの向きが 2 通りに読めて決まらない画像（ボードが小さく写るとき）は使わない（IPPE の 2 つの解の誤差が 1.5 倍以内）
- 両目の位置と視野（`RenderViewpoint`）も記録に残す（自分で描くアプリ向け。Jetpack XR や Unity のアプリはシステムが描くので不要）
- 本人の目の位置（瞳孔間距離など）の違いは、AURA 本体の表示の設定に任せる。ここで測るのはカメラと頭の追跡の関係

## ほかのアプリから読む

ContentProvider `content://jp.smdlab.auracalib.lens/camera` が 1 行を返す（まだ校正していなければ 0 行）。許可は不要。

| 列 | 内容 |
|---|---|
| `json` | lens.json の全文（下） |
| `width`, `height` | 校正した画像の大きさ（px） |
| `fx`, `fy`, `cx`, `cy` | カメラ行列（その大きさの px） |
| `k1`, `k2`, `p1`, `p2`, `k3` | 歪み（OpenCV の順） |
| `rms_px`, `created_ms` | 誤差、測った時刻 |

別の大きさの画像（同じ縦横比）で使うときは、`fx, fy, cx, cy` を `新しい幅 / width` 倍する。

目とカメラの位置合わせの結果は `content://jp.smdlab.auracalib.lens/head` が 1 行で返す：
`json`（camera_to_head.json の全文）、`m00`〜`m23`（カメラ→頭の 4×4 の上 3 行、m）、`spread_mm`、`created_ms`。
カメラで見た点 p（OpenCV の向き：x 右、y 下、z 前、m）は、`頭の姿勢（ArDevice の devicePose）× カメラ→頭 × p` で世界の位置になる。

読む側の AndroidManifest.xml に、次を書く（Android 11 以降のパッケージの見え方の制限）。

```xml
<queries>
    <provider android:authorities="jp.smdlab.auracalib.lens" />
</queries>
```

Kotlin：

```kotlin
val uri = Uri.parse("content://jp.smdlab.auracalib.lens/camera")
contentResolver.query(uri, null, null, null, null)?.use { c ->
    if (c.moveToFirst()) {
        val fx = c.getDouble(c.getColumnIndexOrThrow("fx"))
        val json = c.getString(c.getColumnIndexOrThrow("json"))
    }
}
```

Unity（C#、Android 上で）：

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

Unity の `<queries>` は `Assets/Plugins/Android/*.androidlib` の AndroidManifest.xml に書く。

ファイルとしても読める：`content://jp.smdlab.auracalib.lens/lens.json`（`openFile`、読み取りのみ）。

## 端末の中のファイル

`/sdcard/Android/data/jp.smdlab.auracalib/files/` の下：

| パス | 内容 |
|---|---|
| `lens.json` | いま使われる校正（ContentProvider が返すもの） |
| `camera_to_head.json` | いま使われる目とカメラの位置合わせ |
| `history/lens-<日時>.json`、`history/head-<日時>.json` | 校正するたびの記録 |
| `calibrations/<日時>/frame_*.jpg` | 採用した画像（PC で計算し直せる） |
| `captures/<日時>/` | 「生画像の録画」：0.2 秒ごとの JPEG、`frames.csv`、`results.csv`（露出・ピント・歪み補正の有無）、`camera_info.json` |
| `captures/camera_info.json` | 「カメラ情報」：カメラ自身が持つ校正値など |

lens.json の形（PC の `tools/calibrate_lens.py`、PuckPhone の `tools/match_film.py` と同じ）：

```json
{
  "imageSize": [1280, 720],
  "cameraMatrix": [[fx, 0, cx], [0, fy, cy], [0, 0, 1]],
  "distortion": [k1, k2, p1, p2, k3],
  "rmsPx": 0.31, "views": 15, "coverage3x3": [[...], [...], [...]], "fovDeg": [w, h],
  "createdMs": 1766200000000, "device": "...", "cameraId": "0", "source": "AuraCalib", "board": "..."
}
```

## PC で

```powershell
& $adb pull /sdcard/Android/data/jp.smdlab.auracalib/files/calibrations
python tools/calibrate_lens.py calibrations/<日時>          # 端末と同じ計算を PC で。lens.json を書く
& $adb push calibrations/<日時>/lens.json /sdcard/Android/data/jp.smdlab.auracalib/files/lens.json   # PC の結果を使わせる
python tools/calibrate_lens.py calibrations/<日時>-film      # フィルムの画像（名前が -film で終わるフォルダ、または --film を付ける）
python tools/calibrate_lens.py simulate                       # スクリプトの確認（合成画像。フィルムは simulate film）
```

## まだ無いもの

- 位置合わせの結果を**目で確かめる**表示（ボードの上に枠を空間に描いて、実物に重なるか見る）。空間への描画は SceneCore が要るので、
  PuckPhone のホスト（パネルをパックに重ねる側）で確かめる
- フィルムでの目とカメラの位置合わせ（いまはボードを使う）
- 本人の目に合わせた微調整（表示の点を実物の印に合わせる SPAAM）。上の確認でずれが残るときに足す

## ビルド

```bash
./gradlew.sh -q assembleDebug :app:testDebugUnitTest      # Unity 同梱の JDK と Gradle（PuckPhone と同じ）
```

```powershell
& $adb install -r app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -n jp.smdlab.auracalib/.MainActivity
& $adb logcat -s AuraCalib
```

## ライセンス

[MIT](LICENSE)。OpenCV（Apache 2.0）など、使っているライブラリはそれぞれのライセンスに従う。
