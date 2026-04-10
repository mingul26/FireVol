# FireVol — Fire TV Volume Controller

Runs as a persistent foreground service on your Amazon Fire TV Stick, intercepting remote
`Vol+` / `Vol-` key events and remapping them to a configurable number of app-visible steps
instead of a long 0-200 style spectrum.

---

## How the configurable range works

Fire OS exposes `STREAM_MUSIC` as integer steps **0–15** (15 total steps).

FireVol lets you pick a `maxSteps` value from **5 to 50**. The default is **30**.
FireVol spreads the full underlying Fire TV volume range across that many user-visible
steps. When you choose more steps than Fire TV exposes natively, the app keeps the same
0→max volume span and uses EQ attenuation to fill in the in-between presses.

Examples:

| maxSteps | Steps to go 0→max | Each step covers |
|----------|-------------------|------------------|
| 30       | 30                | 0.50 internal    |
| 25       | 25                | 0.60 internal    |
| 15       | 15 (stock-like)   | 1.00 internal    |
| 5        | 5                 | 3.00 internal    |

Because Fire TV only has about 15 real media-volume levels, ranges like 25 or 30 give you a
larger on-screen range while still covering the same full system-volume span. Each `Vol+` / `Vol-`
press moves one configured app step, and FireVol smooths the extra sub-steps between Fire OS's
coarser built-in media-volume buckets.

---

## Build the APK

### Option A — Android Studio (recommended)

1. Open this folder in Android Studio (File → Open).
2. Let Gradle sync.
3. Run **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. APK lands at `app/build/outputs/apk/debug/app-debug.apk`.

### Option B — Command line

The Gradle wrapper is checked into the repo, so you can build directly:

```bash
./gradlew assembleDebug
```

If you ever need to refresh the wrapper itself, regenerate it with a local Gradle install:

```bash
gradle wrapper --gradle-version 9.3.1
```

---

## Sideload onto Fire Stick via ADB

1. On the Fire Stick: **Settings → My Fire TV → Developer Options → ADB Debugging ON**,
   **Apps from Unknown Sources ON**.

2. Find your Fire Stick IP: **Settings → My Fire TV → About → Network**.

3. Connect and install:

```bash
adb connect <firestick-ip>:5555
adb install app/build/outputs/apk/debug/app-debug.apk
```

Or install and launch the app in one step:

```bash
./gradlew installDebugAndLaunch
```

---

## First-time setup

1. Launch **FireVol** from the Fire TV home screen (it appears in the launcher row).
2. If the overlay permission status shows "required", press **Grant Overlay Permission**.
   FireVol first tries the system overlay page; on Fire TV builds that hide it, the button
   opens FireVol's app settings instead. Enable **Display over other apps** / **Appear on top**
   there if the toggle is available.
3. Navigate back to FireVol and press **Enable Service**.
4. Use `−` / `+` to set your desired Max Steps. `25` or `30` is a good starting point.

The service auto-starts on reboot once enabled. If your Fire TV build never exposes the
overlay toggle, FireVol still works and falls back to toast-based feedback instead of the HUD.

---

## Project structure

```
app/src/main/
  java/com/manish/firevol/
    ui/MainActivity.kt          Leanback settings screen
    service/VolumeService.kt    Foreground service + key interceptor + HUD overlay
    service/BootReceiver.kt     Auto-start on boot
    util/VolumePrefs.kt         SharedPreferences wrapper + mapping formula
  res/
    layout/activity_main.xml    TV settings UI
    layout/overlay_volume.xml   Volume HUD shown on every key press
    values/colors.xml           #0A0A0A bg, #00E5FF accent
    drawable/ic_launcher.xml    Vector launcher/banner icon
```
