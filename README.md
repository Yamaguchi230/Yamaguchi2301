# Parallax Wallpaper — 3Dパララックス ライブ壁紙

端末の傾き（`TYPE_ROTATION_VECTOR`）に合わせて、背景・光・前景の3レイヤーが異なる量で動く Android ライブ壁紙です。
`WallpaperService` + Canvas で実装しており、サードパーティライブラリ（AndroidX を含む）は使っていません。

## 構成

```
ParallaxWallpaper/
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── gradlew, gradlew.bat, gradle/wrapper/          … Gradle 8.14.3
└── app/
    ├── build.gradle.kts                            … minSdk 26 / targetSdk 35、依存ライブラリなし
    └── src/main/
        ├── AndroidManifest.xml                     … 壁紙サービス＋設定画面
        ├── java/com/example/parallaxwallpaper/
        │   ├── ParallaxWallpaperService.kt         … Engine、60fps 描画ループ、表示/非表示の制御
        │   ├── ParallaxRenderer.kt                 … レイヤー・影・呼吸アニメーションの描画
        │   ├── TiltSensor.kt                       … 回転ベクトル → 傾き（ローパスフィルター付き）
        │   ├── SettingsActivity.kt                 … 奥行きスライダー（0.5〜2倍）
        │   └── WallpaperPrefs.kt                   … 設定値の保存
        └── res/
            ├── drawable/background.png, glow.png, foreground.png   … サンプル画像（差し替え可）
            ├── xml/wallpaper.xml                   … 壁紙のメタデータ
            ├── layout/activity_settings.xml
            └── values/strings.xml, themes.xml, colors.xml
```

## 動きの仕様

| レイヤー | 最大移動量（画面幅比・1倍時） | 方向 | その他 |
|---|---|---|---|
| 背景 `background.png` | 5% | 傾きと同じ | 端が見えないよう自動でオーバースキャン |
| 光 `glow.png` | 12% | 傾きと同じ | スクリーン合成、不透明度 70〜100% を4秒周期で呼吸 |
| 影（前景から自動生成） | 前景の55% | 前景と同じ | 常に少し下にずれ、傾けるほど前景から離れる |
| 前景 `foreground.png` | 25% | **逆方向** | 透過PNG |

- 約25°まで傾けると最大移動量に達します。表示を始めたときの姿勢が中心になり、持ち方を変えても約5秒で中心に戻ります。
- センサー値はローパスフィルター（指数移動平均）で平滑化し、描画側でもフレームレートに依存しない平滑化をかけています。
- 表示中は 60fps で描画し、`onVisibilityChanged(false)` でセンサーの登録解除と描画ループの停止を行います。
- 設定画面の「奥行きの強さ」を変えると、すべての移動量に倍率がかかり、壁紙にすぐ反映されます。

## ビルド手順（Android Studio）

1. **Android Studio をインストール**
   最新の安定版（Ladybug 以降）をインストールし、初回起動時のウィザードで Android SDK（API 35）を入れます。
2. **プロジェクトを開く**
   `File > Open` でこのリポジトリのルート（`settings.gradle.kts` があるフォルダ）を選びます。
3. **Gradle Sync を待つ**
   画面下のステータスバーで同期が終わるまで待ちます。初回は Gradle・Android Gradle Plugin・Kotlin のダウンロードに数分かかります。
   - 「AGP をアップグレードしますか？」と表示された場合は、そのまま使っても、Upgrade Assistant で上げても構いません。
   - JDK のエラーが出た場合は `Settings > Build, Execution, Deployment > Build Tools > Gradle > Gradle JDK` で Android Studio 付属の JDK（17 以上）を選びます。
4. **画像を差し替える（任意）**
   `app/src/main/res/drawable/` の `background.png`・`glow.png`・`foreground.png` を同じファイル名で置き換えます。
   - 縦長の端末なら 1440×2560 程度が目安です。大きい画像は自動で縮小して読み込みます。
   - `glow.png` と `foreground.png` は背景が透明な PNG にしてください。前景の形から影が自動生成されます。
5. **端末を接続する**
   実機の場合は「開発者向けオプション」で USB デバッグを有効にして接続します。
   エミュレーターでも動きますが、傾きは `Extended controls（…）> Virtual sensors > Device Pose` で操作します。
6. **実行する**
   上部ツールバーで構成が `app`、デバイスが接続した端末になっていることを確認し、▶（Run）を押します。
   インストール後に設定画面（パララックス設定）が開きます。
7. **APK だけ作る場合**
   `Build > Build App Bundle(s) / APK(s) > Build APK(s)` を選ぶと `app/build/outputs/apk/debug/app-debug.apk` が作られます。
   コマンドラインなら `./gradlew assembleDebug` です（`local.properties` に `sdk.dir` が必要ですが、Android Studio で一度開けば自動で作られます）。

## 壁紙に設定する手順

1. ランチャーから「パララックス設定」を開きます（実行直後は自動で開いています）。
2. 「奥行きの強さ」スライダーを好みの値にします（あとからでも変更できます）。
3. 「壁紙に設定する」をタップすると、この壁紙のプレビュー画面が開きます。
4. 端末を傾けて動きを確認し、「壁紙に設定」（メーカーにより「適用」など）をタップします。
5. 「ホーム画面」「ホーム画面とロック画面」のどちらにするか聞かれたら選びます。

ボタンでプレビューが開かない端末の場合：
ホーム画面を長押し →「壁紙とスタイル」（または「壁紙」）→「ライブ壁紙」→「3D Parallax」を選びます。
プレビュー画面の「設定」（歯車）アイコンからも設定画面を開けます。

## 調整したいとき

数値はすべて定数にまとめています。

- 移動量・影・呼吸アニメーション：`ParallaxRenderer.kt` の `companion object`
- 傾きの感度・ローパスの強さ・中心に戻る速さ：`TiltSensor.kt` の `MAX_TILT_RAD`、`LOW_PASS_ALPHA`、`RECENTER_ALPHA`
- フレームレート・描画側の平滑化：`ParallaxWallpaperService.kt` の `FRAME_INTERVAL_MS`、`SMOOTHING_TIME_SEC`
