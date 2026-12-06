[English](#gesish) | [日本語](#gesish-1)

## Gesish

An edge-gesture app — a prototype I built for a sub device, so the feature set is small. It places thin strips only along the edges of the screen and detects gestures that start in them — nothing is overlaid anywhere else.

### Zones and gestures

- The left, right and bottom edges are each split into 3 zones: 9 zones in total.
- Each zone has 3 gesture kinds — Swipe, Swipe and hold, and Hold — for 27 assignment slots.
- Assignable actions: Back, Forward, Home, App drawer, Close, Recents, Last app, Split screen, Launch an app, and None.

### How actions run

- Back, Home and Recents run through the Accessibility Service. Split screen and App drawer also use it where the Android version provides the API.
- Everything else — and anything the Accessibility Service declines — runs through a persistent root shell. Root is required.
- The app is always on: it starts at boot (it can start before the device is unlocked) and stays active until you turn it off in the settings.

### Settings

- Strip width per area (left / right / bottom): 8–48 dp.
- Swipe distance: 10–60 dp. Hold time: 200–1500 ms.
- Center label on/off. Vibration still fires when the label is off.
- Follow rotation (rebuilds the strips when the screen rotates): off by default.
- An optional Magisk module hides the navigation bar with a framework overlay (RRO). Installing or removing it takes effect after a reboot.

### Default assignments

Only three slots are assigned out of the box, all on the bottom edge with Swipe: left = Back, center = Home, right = Recents. Everything else is None — add only what you use.

### Requirements

- Android 8.0 (API 27) or later
- Overlay permission ("Display over other apps")
- The app's accessibility service enabled (without it, every action falls back to root)
- Root

### Disclaimer

This app is provided "as is", without any warranty. Use it
at your own risk. The author takes no responsibility for any
damage or malfunction caused by using this app.

## Gesish

画面端のジェスチャーアプリ（サブ端末用に試作したので機能少な目）です。当たり判定は画面端の細い帯だけに置き、それ以外の場所には何も重ねません。

### ゾーンとジェスチャー

- 左端・右端・下端をそれぞれ3分割した、合計9ゾーンです。
- 各ゾーンに「スワイプ」「スワイプホールド」「ホールド」の3種別があり、割り当ては27枠あります。
- 割り当てられる動作は、戻る・進む・ホーム・ドロワー・閉じる・リセント・ラストアプリ・画面分割・アプリを起動・なし、です。

### 動作の実行

- 戻る・ホーム・リセントはユーザー補助サービスで実行します。画面分割とドロワーも、Android のバージョンが API を提供している場合はユーザー補助を使います。
- それ以外、およびユーザー補助で実行できなかった場合は、常駐の root シェルで実行します。root が必要です。
- 常時ONです。起動時に自動で始まり（ロック解除前でも起動します）、設定で無効にするまで動き続けます。

### 設定

- 帯の幅はエリア別（左端／右端／下端）に 8〜48dp で変えられます。
- スワイプの距離は 10〜60dp、ホールドの時間は 200〜1500ms です。
- 中央ラベルの表示は ON／OFF でき、OFF でもバイブは鳴ります。
- 回転に追従（画面の回転で帯を作り直す）スイッチがあり、初期値は OFF です。
- ナビバーを消す Magisk モジュール（framework オーバーレイ / RRO）を任意で設置できます。設置と解除は再起動後に反映されます。

### 初期の割り当て

初期状態で割り当てがあるのは下端のスワイプ3つだけです。左＝戻る、中央＝ホーム、右＝リセント。あとは全部「なし」なので、使う分だけ自分で足します。

### 動作要件

- Android 8.0（API 27）以上
- オーバーレイ許可（「他のアプリの上に表示」）
- 本アプリのユーザー補助サービスの有効化（無効の場合は全ての動作が root 経由になります）
- root

### 免責事項

使用は自己責任でお願いします。
本アプリの使用によって生じた不具合・損害に
ついて、作者は責任を負いません。
