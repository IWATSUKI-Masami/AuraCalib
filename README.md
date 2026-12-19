# AuraCalib — XREAL AURA のカメラ校正

AURA のグラスのカメラ（前向き、1280×720）のレンズ（焦点距離・画像の中心・歪み）を、端末の上だけで測るアプリ。
結果は端末に保存され、**ほかのどのアプリからも読める**（PuckPhone、TekkyuAR など）。
カメラの生画像を録って PC で使う機能もある。

- パッケージ：`jp.smdlab.auracalib`（アプリ名「AURA カメラ校正」）
- 普通の 2D アプリ。AURA では空間に浮く画面として開く
- OpenCV 4.12（Maven の `org.opencv:opencv`、arm64 だけ）で ChArUco ボードを見つけ、`calibrateCamera` で解く

## 使い方

1. ボード `../AuraSandbox/Docs/TekkyuAR_LensBoard_7x5_33mm.pdf`（TekkyuAR と同じ。7×5 マス、1 マス 33 mm、DICT_5X5_100）を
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
- 注意：ボード 1 枚の照合では、焦点距離や画像の中心が違っていても、ボードの位置が少しずれるだけで、**ずれ（px）はほとんど増えない**
  （PC の合成画像で、焦点距離 8% 違いでも 0.4 px のまま。距離は 6% 長く出た）。焦点距離は距離で、歪みは線画で確かめる

カメラの許可ダイアログが押せないときは、先に許可しておく。

```powershell
& $adb shell pm grant jp.smdlab.auracalib android.permission.CAMERA
```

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
| `history/lens-<日時>.json` | 校正するたびの記録 |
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
python tools/calibrate_lens.py simulate                       # スクリプトの確認（合成画像）
```

## まだ無いもの

- カメラと**目**の位置関係（光学透過で画面を実物に重ねるのに要る）。TekkyuAR の「指先で箱の角を触る」校正にあたる。
  次の段階で、このアプリに足して同じ場所に保存する

## ビルド

```bash
./gradlew.sh -q assembleDebug :app:testDebugUnitTest      # Unity 同梱の JDK と Gradle（PuckPhone と同じ）
```

```powershell
& $adb install -r app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -n jp.smdlab.auracalib/.MainActivity
& $adb logcat -s AuraCalib
```
