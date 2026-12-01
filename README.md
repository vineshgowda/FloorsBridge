# FloorsBridge

A lightweight, 100% on-device Android bridge that syncs **Floors climbed** from **Samsung Health** into **Android Health Connect** (`FloorsClimbedRecord`), closing the gap where Samsung Health's built-in Health Connect sync omits floors climbed.

Built and verified on a **Samsung Galaxy S24 Ultra** (Android 14+ / One UI) using the **Samsung Health Data SDK** in Developer Mode.

## Why FloorsBridge?

Samsung Health syncs steps, heart rate, sleep, and workouts to Health Connect, but **does not write `FloorsClimbedRecord`**. FloorsBridge reads Samsung Health's deduplicated hourly floors totals (`DataTypes.FLOORS_CLIMBED.TOTAL`) and writes them into on-device Health Connect on a battery-friendly background schedule so Health Connect readers (such as Google Health) can access your floors data.

## Features

- **1-to-1 Totals, Zero Duplicates:** Queries Samsung Health's hourly `TOTAL` aggregates (so phone + Galaxy Watch climbs are already deduplicated by Samsung Health) and upserts each hour with a deterministic UTC-epoch-hour `clientRecordId` (`floors_hour_<epochHour>`) + timestamp `clientRecordVersion`.
- **DST-Safe & Clamped:** Handles DST fall-back repeated local hours with distinct UTC IDs and per-instant `ZoneOffset` values, and clamps in-progress current-hour buckets to `now`.
- **Ultra-Low Battery:** Uses AndroidX `WorkManager` periodic jobs (defaults to every **6 hours**, configurable to **2h / 6h / 12h**). No continuous sensors, no wake locks, no foreground service (~0.4s local IPC wakeup per run).
- **Backfill & Manual Sync:** Automatically backfills the **last 7 days** on first sync, uses a **48-hour sliding lookback** on routine runs (catching delayed watch uploads), and includes one-tap **Sync Now**, **Backfill 7d**, and **Backfill 30d** actions.
- **100% Private & Offline:** Runs entirely on-device. The merged APK explicitly strips `android.permission.INTERNET`—zero data ever leaves your phone.
- **Transparent Diagnostics:** Single-screen Material 3 Jetpack Compose UI with a guided setup checklist, permission status, and a persisted log of the last 20 sync runs.

## Architecture

| Module | Purpose |
|---|---|
| `:core` | Pure-Kotlin JVM module containing domain models, `SyncWindowCalculator`, `BucketMapper`, and single-flight `SyncFloorsUseCase`. Compiles and runs `./gradlew :core:test` without Android or the Samsung `.aar`. |
| `:app` | Android app (`minSdk = 29`, `targetSdk = 35`) with Jetpack Compose Material 3 dashboard, DataStore Preferences, `WorkManager` periodic scheduler, Health Connect `FloorsClimbedRecord` sink (`Metadata.autoRecorded`), and Samsung Health Data SDK adapter. |

## Prerequisites

- Android phone running Android 10+ (API 29+, tested on Galaxy S24 Ultra Android 14+) with **Samsung Health v6.30.2+** and **Health Connect**.
- JDK 17+ and Android SDK (`platforms;android-35`, `build-tools;35.0.0`).
- **Samsung Health Data SDK `.aar`** (not redistributed in this repository per Samsung's SDK license).

## Setup & Build

### 1. Download the Samsung Health Data SDK `.aar`
Samsung distributes the Samsung Health Data SDK as a local `.aar` rather than on Maven Central:
1. Visit [developer.samsung.com/health](https://developer.samsung.com/health) → **Samsung Health Data SDK** → **Download**.
2. Extract the `.aar` file (e.g., `samsung-health-data-api-1.1.0.aar`) into `app/libs/`.

### 2. Run Tests & Build Debug APK
```bash
# Run pure-Kotlin :core unit tests (works even without the .aar)
./gradlew :core:test

# Run all unit tests and build the debug APK (requires app/libs/*.aar)
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
```
*(On Windows PowerShell, use `.\gradlew.bat`.)*

### 3. Install & Enable Developer Mode on Your Phone
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On your phone (one-time setup):
1. Open **Samsung Health → Settings → About Samsung Health**.
2. Tap the **Version** line **10 times** until **Developer mode** appears.
3. Open **Developer mode**, accept the notice, and switch **Developer Mode for Data Read** **ON** *(no Access code is required for reading data)*.
4. Open **FloorsBridge**, tap **Grant** for **Samsung Health Floors Read** and **Health Connect Floors Write**.
5. Tap **Sync Now** (or **Backfill 30d**) and verify entries under **Health Connect → Data and access → Activity → Floors climbed**.

## Notes & Limitations

- **Personal / Developer Mode use:** Reading Samsung Health data without a Samsung Health Partnership approval requires keeping Samsung Health's **Developer Mode for Data Read** enabled on your device.
- **Health Connect consumer apps:** FloorsBridge guarantees your floors are written accurately to on-device Health Connect (`FloorsClimbedRecord` with `Metadata.autoRecorded`); how and when downstream apps (like Google Health) import and display third-party Health Connect floors depends on each receiving app's sync schedule and permissions.
