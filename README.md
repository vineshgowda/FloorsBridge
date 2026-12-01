# FloorsBridge

Personal Android utility for Samsung Galaxy S24 Ultra that reads hourly **Floors climbed** totals from **Samsung Health** (using the Samsung Health Data SDK in Developer Mode) and writes them as idempotent `FloorsClimbedRecord` entries into Android's on-device **Health Connect** every 6 hours so **Google Health** stays in sync.

## Architecture

- `:core` — Pure-Kotlin JVM module containing domain models, sync window calculator (7d initial backfill, 48h routine lookback, 7d/30d manual backfill), DST-safe hourly bucket mapper with deterministic UTC `clientRecordId`, and single-flight `SyncFloorsUseCase`. Always compiles and passes `./gradlew :core:test` even without the Samsung `.aar`.
- `:app` — Single-screen Jetpack Compose (Material 3) Android app with DataStore Preferences persistence (last 20 sync logs), `WorkManager` periodic sync (6h default, selectable 2h / 6h / 12h), Health Connect `FloorsClimbedRecord` sink, and Samsung Health Data SDK adapter.

## Setup

### 1. Add the Samsung Health Data SDK `.aar`
Samsung distributes the Samsung Health Data SDK as a local `.aar` rather than on Maven Central:
1. Download the **Samsung Health Data SDK** from [developer.samsung.com/health](https://developer.samsung.com/health).
2. Extract the `.aar` file (e.g., `samsung-health-data-api-1.1.0.aar` or `health-data-api-1.0.0.aar`) into `app/libs/`.

### 2. Build & Test
```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```

### 3. Install & Enable Developer Mode on Galaxy S24 Ultra
```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```
On your S24 Ultra:
1. Open **Samsung Health → Settings → About Samsung Health**.
2. Tap the **Version** line 10 times until **Developer mode** appears.
3. Open **Developer mode**, accept the notice, and toggle **Developer Mode for Data Read** ON.
4. Open **FloorsBridge**, grant Samsung Health Floors Read and Health Connect Floors Write permissions, and tap **Sync Now**.
5. Verify floors appear in **Health Connect → Data and access → Activity → Floors climbed** and in **Google Health**.
