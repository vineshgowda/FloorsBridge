# FloorsBridge Design Document

**Date:** 2026-12-01  
**Status:** Ready for user approval  
**Project Size:** Focused single-screen personal Android utility

---

## 1. Intent & Why

Samsung Health tracks floors climbed on the user's Galaxy S24 Ultra (and any paired Galaxy wearable), but Samsung Health's built-in Health Connect integration omits floors climbed (`FloorsClimbedRecord`). Meanwhile, Google Health on the user's S24 Ultra supports reading floors climbed from Android's on-device Health Connect store.

**FloorsBridge** is a lightweight, personal-use Android utility that closes that gap automatically: it reads hourly floors-climbed totals from Samsung Health via the Samsung Health Data SDK (in Developer Mode) and writes them as `FloorsClimbedRecord` entries into on-device Health Connect on a battery-friendly 6-hour background schedule so Google Health stays up to date without manual work.

---

## 2. Goals, Non-Goals, and Anti-Goals

### Goals
- Automatically sync floors climbed from **Samsung Health** to **on-device Health Connect** (`FloorsClimbedRecord`) on a **Galaxy S24 Ultra** so **Google Health** can read and display them.
- Keep daily and hourly totals aligned 1-to-1 with Samsung Health (no double-counting across repeated syncs or across phone + watch sensors).
- Have negligible battery impact (no continuous sensors, no network calls, no persistent foreground service; brief periodic `WorkManager` wakeups defaulting to every 6 hours).
- Support both automatic periodic sync and on-demand manual sync + recent history backfill (7 days on first sync, optional 30-day backfill).
- Make one-time device setup clear and inspectable (Developer Mode instructions, permission status indicators, recent sync log with clear error reporting).

### Non-Goals
- Play Store distribution, multi-user support, or Samsung Health Partner Program production approval.
- Cloud syncing or integration with the cloud Google Health REST API (`health.googleapis.com/v4`).
- Syncing metrics other than floors climbed (steps, heart rate, sleep, workouts are already handled by Samsung Health → Health Connect).
- Writing data back into Samsung Health (read-only from Samsung Health).
- Sub-hour (minute-level) floor timestamps.

### Anti-Goals (Failure Modes Even If Sync Technically Works)
- **Double-counted floors:** Re-running syncs or syncing overlapping windows must never inflate totals in Health Connect / Google Health.
- **Noticeable battery drain or persistent notification spam:** The app must remain dormant between syncs with no always-on foreground service or wakelock.
- **Silent failure:** If Samsung Developer Mode gets reset, permissions are revoked, or One UI throttles background execution, the app's status screen and sync log must surface the exact reason clearly.

---

## 3. Target Environment & Constraints

### Device & Platform
- **Target Device:** Samsung Galaxy S24 Ultra (Android 14+ / API 34+, One UI, built-in system Health Connect).
- **Min / Target SDK (Builder Call):** `minSdk = 29` (matches Samsung Health Data SDK minimum; S24 Ultra is API 34+), `compileSdk = 35` (or latest installed), `targetSdk = 35`.
- **Language & UI (Builder Call):** Kotlin, Jetpack Compose (Material 3), Coroutines, AndroidX `WorkManager`, `androidx.health.connect:connect-client` (`1.1.0+`), DataStore Preferences for settings and lightweight sync log persistence.

### External SDK & Permission Constraints
1. **Samsung Health Data SDK (`.aar`):**
   - Samsung distributes the Samsung Health Data SDK as a local `.aar` file (e.g., `health-data-api-1.0.0.aar` or `samsung-health-data-api-1.1.0.aar`) downloaded from [Samsung Health Developers](https://developer.samsung.com/health), not on Maven Central. It also requires `com.google.code.gson:gson`.
   - **Module & Build Layout (Builder Call):** Split into two Gradle modules:
     - `:core` — pure Kotlin module containing the sync engine, hourly bucket planner, `clientRecordId` deduplication logic, and JVM unit tests. Compiles and passes tests cleanly regardless of whether the `.aar` is present yet.
     - `:app` — Android application module containing the Jetpack Compose UI, `WorkManager` worker, Health Connect sink, and Samsung Health Data SDK adapter. Configured via `fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar")))` + `gson` so any version of the Samsung `.aar` dropped into `app/libs/` works automatically, with a clear fail-fast Gradle check if `app/libs/*.aar` is absent when compiling `:app`.
   - **Developer Mode for Data Read:** Personal local reads require enabling Developer Mode in Samsung Health (*Settings → About Samsung Health → tap Version 10× → Developer mode → toggle Developer Mode for Data Read ON*). No Samsung partner access code is needed for local reads.
   - **Manifest Visibility:** `AndroidManifest.xml` must declare `<queries><package android:name="com.sec.android.app.shealth" /></queries>`.
   - **User Consent:** Request read permission for `DataTypes.FLOORS_CLIMBED` via `HealthDataStore.requestPermissions`.

2. **On-Device Health Connect (`FloorsClimbedRecord`):**
   - Requires `android.permission.health.WRITE_FLOORS_CLIMBED` declared in `AndroidManifest.xml` and granted interactively via Health Connect's `PermissionController.createRequestPermissionResultContract()`.
   - Must expose the required Health Connect permission rationale entrypoints (`androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE` and `android.intent.action.VIEW_PERMISSION_USAGE` with `android.intent.category.HEALTH_PERMISSIONS` on Android 14+).
   - Background `insertRecords(...)` calls from `WorkManager` are permitted by Health Connect without special background-read permissions.
   - Health Connect `1.1.0+` requires explicit `Metadata` recording method factories (`Metadata.autoRecorded(...)` or `Metadata.unknownRecordingMethod(...)`).

3. **Local Build Machine:**
   - JDK 21 and Android `platform-tools` (`adb`) are already installed on the user's Windows PC, while Android SDK `platforms` and `build-tools` will need to be installed during build setup (e.g., via `sdkmanager` / Android CLI / Android Studio).

---

## 4. Approaches Considered

| Approach | Summary | Tradeoffs |
|---|---|---|
| **1. Hourly Aggregate Bucket Sync (Selected)** | Query Samsung Health's `DataTypes.FLOORS_CLIMBED.TOTAL` grouped in 1-hour buckets via `aggregateData`, and upsert one Health Connect `FloorsClimbedRecord` per non-zero hour with deterministic `clientRecordId` (`WorkManager` every 6h). | Loses minute-level timestamps, *in exchange for* Samsung Health automatically deduplicating phone + watch sensors so Google Health totals match Samsung Health 1-to-1 with minimal record churn. |
| **2. Raw Interval Record Sync** | Read individual `DataTypes.FLOORS_CLIMBED` points via `readData` and map each entry 1:1 to Health Connect keyed by Samsung record UID. | Preserves exact minute timestamps, *but* risks double-counting if both S24 Ultra and a Galaxy Watch log overlapping climbs unless custom source-filtering is built. |
| **3. Quick "Spike First" Validation App** | Build a throwaway manual-sync-only APK first to verify Developer Mode + Google Health rendering, then rebuild with background scheduling. | De-risks the device pipeline first, *but* requires two separate build passes instead of delivering the scheduled bridge directly. |

**Why Approach 1 was chosen:** Google Health displays floors by hour and day rather than by minute, Samsung's `TOTAL` aggregation prevents phone-vs-watch double-counting automatically, and hourly deterministic upserts make 6-hour background syncing simple, idempotent, and ultra-low battery.

---

## 5. Architecture & Behavior

### 5.1 Sync Engine & Data Mapping
1. **Sync Windows:**
   - **First successful sync:** Backfills the **last 7 days** (from 00:00 local time 6 days ago through `now`).
   - **Routine background sync & Sync Now:** Queries a **48-hour sliding lookback** ending at `now` (aligned to start of the hour 48 hours ago). This guarantees that:
     - The current in-progress hour gets updated as more floors are climbed.
     - Delayed Galaxy Watch-to-phone syncs arriving hours later are automatically picked up.
   - **Manual Backfill:** Dedicated actions for **Backfill 7 days** and **Backfill 30 days** (note: `WRITE_FLOORS_CLIMBED` writes historical intervals freely without needing Health Connect's `READ_HEALTH_DATA_HISTORY` permission).

2. **Reading from Samsung Health:**
   - Query `DataTypes.FLOORS_CLIMBED.TOTAL` grouped by `LocalTimeGroup.of(LocalTimeGroupUnit.HOURLY, 1)` over `[windowStart, windowEnd]` in ascending order.
   - Extract each hourly bucket's `(startTime, endTime, floors)` where `floors > 0.0`.
   - Clamp each bucket's `endTime` so `endTime > startTime` and `endTime <= Instant.now()` (avoiding future timestamps for the current hour, since Health Connect rejects future `endTime` or zero-length intervals).

3. **Writing to Health Connect (Idempotent Upsert):**
   - For each non-zero hourly bucket, build a `FloorsClimbedRecord`:
     - `startTime`, `endTime`, `startZoneOffset`, `endZoneOffset` (derived from the device's `ZoneId.systemDefault().rules.getOffset(...)` for each instant so DST transitions are valid).
     - `floors`: `Double` value from Samsung Health (`> 0.0`).
     - `metadata`: `Metadata.unknownRecordingMethod(clientRecordId = bucketId, clientRecordVersion = syncTimestampMillis)` (builder call: `unknownRecordingMethod` or `autoRecorded` with phone/watch device metadata; `unknownRecordingMethod` is honest because an aggregated hourly total may combine phone and watch data).
   - **Deterministic `clientRecordId`:** `floors_hour_<UTC_EPOCH_HOUR>` (using `startTime.epochSecond / 3600` or ISO instant `floors_hour_2026-12-01T13:00:00Z`). Using UTC instant rather than bare local hour prevents collisions during autumn DST fall-back repeated hours!
   - **Version (`clientRecordVersion`):** Current epoch milliseconds (`System.currentTimeMillis()`), ensuring that when an in-progress hour's floor count grows from `2.0` to `5.0`, Health Connect cleanly overwrites the existing record in place without duplicating it.
   - Batch-write records via `healthConnectClient.insertRecords(records)` (chunked if large, e.g., 200 records per batch for 30-day backfills).

4. **Zero-Floor Buckets:**
   - Hours with `0` floors are skipped (not written as zero-value records).
   - (Builder call) No deletion tracking is needed for normal operation; if a previously non-zero bucket is ever corrected downward by Samsung Health to a smaller non-zero value, the next upsert overwrites it with the lower value automatically.

### 5.2 Background Scheduling & Battery
- Uses AndroidX `WorkManager` `PeriodicWorkRequest` (`CoroutineWorker`) scheduled via `enqueueUniquePeriodicWork("floors_bridge_periodic_sync", ExistingPeriodicWorkPolicy.UPDATE, request)`.
- **Default frequency:** **Every 6 hours** (user-decided).
- **In-app selectable frequencies (Proposal / Builder Call):** `2h`, `6h` (default), `12h`, plus an **Auto-Sync Enabled** toggle.
- **No continuous service:** No foreground service, no wake locks, no network constraint required (sync is 100% local on-device).
- **Retry policy:** Transient IPC failures return `Result.retry()` with exponential backoff (capped so it doesn't spin battery if Samsung Health is unavailable).
- **One UI Battery Note:** Do not force battery exemption on launch, but provide a one-tap shortcut to *App Battery Settings* in the setup checklist in case One UI places FloorsBridge into Deep Sleep and stops periodic work.

### 5.3 Single-Screen UI
A clean, single-screen Jetpack Compose dashboard:
1. **Header & Today Summary Card:**
   - App title (`FloorsBridge`), last sync timestamp & status badge (`Synced`, `Needs Setup`, `Error`), and today's synced floor count.
2. **Setup & Permissions Card** (collapses/subtles down once all checks pass):
   - Samsung Health installed + Developer Mode hint (expandable 4-step instructions: *Samsung Health → Settings → About Samsung Health → tap Version 10× → Developer mode → Enable Developer Mode for Data Read*).
   - Samsung Health Floors read permission status + **Grant** button.
   - Health Connect Floors write permission status + **Grant** button.
   - Optional shortcut button: **Open Health Connect** (to verify Google Health's read permission) and **Battery Settings** (if needed on One UI).
3. **Sync Controls Card:**
   - Primary **Sync Now** button (shows inline progress spinner while running).
   - **Auto-Sync** toggle + segmented interval picker (`2h` / `6h` / `12h`).
   - Secondary backfill buttons: **Backfill 7d** / **Backfill 30d**.
4. **Recent Sync Log Card:**
   - Compact list of the last 20 sync runs stored locally in DataStore/JSON: timestamp, trigger (`Auto`, `Manual`, `Backfill 7d/30d`), buckets written, total floors in window, and clear error message on failure.

### 5.4 Error Handling
- Missing Samsung Health app or Developer Mode off → catch Samsung SDK exception, surface actionable message ("Enable Developer Mode for Data Read in Samsung Health") in UI & sync log, do not retry infinitely.
- Missing Samsung or Health Connect permission → mark status `Needs Permission`, fail fast without retry loop until user grants.
- Health Connect unavailable/update required → show status banner with Health Connect check.
- Empty result (0 floors in window) → counts as a successful sync (`0 floors, 0 records written`), updates last-sync timestamp.

### 5.5 Testing & Verification Strategy
- **Unit Tests (JVM, no device required):**
  - Pure Kotlin `SyncFloorsUseCase` tested against fake `SamsungFloorsSource` and fake `HealthConnectFloorsSink`.
  - Verify: 7d first-run backfill vs 48h routine lookback, current-hour `endTime` clamping (`<= now`), zero-floor bucket filtering, UTC-based `clientRecordId` uniqueness across DST fall-back/spring-forward, strictly increasing `clientRecordVersion` on re-sync, batch chunking for 30d backfills, and error classification (permission/developer-mode vs transient retry).
- **On-Device Verification (Galaxy S24 Ultra via ADB):**
  - Install debug APK via `adb install`.
  - Verify Developer Mode read + Health Connect write via **Sync Now**.
  - Confirm records appear in **Health Connect → Data and access → Activity → Floors climbed** attributed to FloorsBridge.
  - Confirm **Google Health** displays the synced floors without duplication after pressing **Sync Now** twice in a row.
  - Trigger a WorkManager run (via `adb shell cmd jobscheduler run` or WorkManager test/logging) to verify background execution.

---

## 6. Decisions Summary

### Decided by the User
- **Target Device:** Samsung Galaxy S24 Ultra.
- **Target Destination:** On-device Android **Health Connect** (`FloorsClimbedRecord`), which Google Health reads directly (not the cloud Google Health REST API).
- **Approach:** Approach 1 — Hourly Aggregate Bucket Sync (`DataTypes.FLOORS_CLIMBED.TOTAL` grouped hourly → deterministic Health Connect upserts).
- **Default Sync Frequency:** Every **6 hours** (prioritizing minimal battery impact).

### Builder Calls (Confirmed Unless Overridden)
- Two-module Gradle structure: pure-Kotlin `:core` (sync logic + unit tests, runnable without `.aar`) and Android `:app` (UI, `WorkManager`, Health Connect sink, Samsung `.aar` adapter via `fileTree` + `gson`).
- Single-screen Kotlin + Jetpack Compose (Material 3) app, `minSdk = 29`, `targetSdk = 35`.
- Selectable sync intervals (`2h / 6h / 12h`) with `6h` default + manual **Sync Now** + **Backfill 7d / 30d**.
- 48-hour routine sliding lookback and 7-day initial backfill.
- UTC-epoch-hour `clientRecordId` (`floors_hour_<epochHour>`) + `System.currentTimeMillis()` `clientRecordVersion` + `Metadata.unknownRecordingMethod(...)`.
- DataStore Preferences for settings and last-20 sync log (no Room database overhead).

### Left to the Builder (Implementation Details)
- Exact package name (e.g., `com.floorsbridge.app`), Gradle Kotlin DSL dependency versions, and DI wiring (lightweight manual DI container vs Hilt; manual DI preferred for a tiny single-screen app).
- Exact Samsung Health Data SDK `.aar` API signatures verified against the actual downloaded `.aar` bytecode/docs when integrated.
- Exact visual styling, icons, and copy polish within the single-screen Material 3 layout.
