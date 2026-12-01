# FloorsBridge Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build **FloorsBridge**, a personal single-screen Android app for Galaxy S24 Ultra that reads hourly floors-climbed aggregates from Samsung Health (Developer Mode) and upserts them into on-device Health Connect (`FloorsClimbedRecord`) every 6 hours so Google Health stays up to date without duplicates or battery drain.

**Architecture:** Two Gradle modules: `:core` is a pure-Kotlin JVM module containing all domain models, sync window calculation, hourly bucket mapping/deduplication, and `SyncFloorsUseCase` behind narrow source/sink/store interfaces (compiles and runs unit tests without Android or the Samsung `.aar`). `:app` is the Android module containing the Jetpack Compose Material 3 dashboard, `WorkManager` periodic scheduler, DataStore Preferences persistence, Health Connect sink, and Samsung Health Data SDK `.aar` adapter.

**Tech Stack:** Kotlin 2.1, Gradle Kotlin DSL, Coroutines, JUnit 5 / Kotlin Test, AndroidX Jetpack Compose (Material 3), `androidx.work:work-runtime-ktx`, `androidx.datastore:datastore-preferences`, `androidx.health.connect:connect-client:1.1.0+`, `com.google.code.gson:gson`, Samsung Health Data SDK local `.aar` (`app/libs/*.aar`).

**Spec:** [2026-12-01-floors-bridge-design.md](file:///c:/Users/vines/Projects/FloorsBridge/docs/superpowers/specs/2026-12-01-floors-bridge-design.md)

## Global Constraints

- Target device: Samsung Galaxy S24 Ultra (Android 14+ / API 34+, built-in Health Connect); `minSdk = 29`, `compileSdk = 35`, `targetSdk = 35`.
- Target destination: On-device Health Connect `FloorsClimbedRecord` (`android.permission.health.WRITE_FLOORS_CLIMBED`) — no cloud API, no network permissions.
- Samsung Health Data SDK is a local `.aar` under `app/libs/` loaded via `fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar")))` plus `com.google.code.gson:gson`. `:core:test` must always compile and pass even when `app/libs/*.aar` is absent.
- `AndroidManifest.xml` must declare `<queries><package android:name="com.sec.android.app.shealth" /></queries>`, Health Connect permission rationale (`androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE`), and Android 14+ `VIEW_PERMISSION_USAGE` with `HEALTH_PERMISSIONS` category.
- Sync strategy: `DataTypes.FLOORS_CLIMBED.TOTAL` grouped in 1-hour buckets (`LocalTimeGroupUnit.HOURLY`), 7-day initial backfill, 48-hour routine sliding lookback, manual 7d/30d backfill.
- Deduplication: `clientRecordId = "floors_hour_<utcEpochHour>"`, `clientRecordVersion = syncTimestampMillis`, `Metadata.unknownRecordingMethod(...)`, batch writes chunked to max 200 records.
- Scheduling: `WorkManager` unique periodic work `"floors_bridge_periodic_sync"`, default interval `6h`, selectable `2h / 6h / 12h`, auto-sync toggle, no foreground service or wake locks.
- Sync log: DataStore Preferences storing settings and the 20 most recent sync log entries (no Room DB).

## Review Focus

1. **DST fall-back repeated local hour** (e.g., `2026-10-25 02:00` occurring at `+02:00` then `+01:00` in `Europe/Berlin`): Both buckets must emit distinct UTC-based `clientRecordId` values and distinct zone offsets without colliding. *(Pinned in Task 2)*
2. **Future or zero-length current-hour bucket** (`endTime > now` or `startTime >= now`): `endTime` must clamp to `now`, and buckets with clamped `endTime <= startTime` must be dropped rather than crashing Health Connect. *(Pinned in Task 2)*
3. **Zero, negative, or non-finite floor values** (`0.0`, `-1.0`, `Double.NaN`, `Double.POSITIVE_INFINITY`): Must be filtered out cleanly while positive whole and fractional values (`> 0.0`) pass through. *(Pinned in Task 2)*
4. **Concurrent sync invocations** (periodic `WorkManager` firing while the user taps **Sync Now** or **Backfill**): Single-flight `Mutex` must skip/coalesce overlapping runs instead of racing on writes or duplicate log entries. *(Pinned in Task 3)*
5. **Corrupt JSON or >20 entries in DataStore sync log**: Deserialization must recover safely to an empty list without crashing app launch, and appending must retain only the 20 newest entries. *(Pinned in Task 4)*

---

## File Structure

```text
FloorsBridge/
├── .gitignore
├── README.md
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradle/
│   ├── libs.versions.toml
│   └── wrapper/
├── core/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/kotlin/com/floorsbridge/core/
│       │   ├── model/FloorsModels.kt
│       │   ├── ports/SyncPorts.kt
│       │   └── sync/
│       │       ├── SyncWindowCalculator.kt
│       │       ├── BucketMapper.kt
│       │       └── SyncFloorsUseCase.kt
│       └── test/kotlin/com/floorsbridge/core/sync/
│           ├── SyncWindowCalculatorTest.kt
│           ├── BucketMapperTest.kt
│           └── SyncFloorsUseCaseTest.kt
└── app/
    ├── build.gradle.kts
    ├── libs/                                   # User drops Samsung Health Data SDK *.aar here
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── res/values/strings.xml
        │   └── kotlin/com/floorsbridge/app/
        │       ├── FloorsBridgeApplication.kt
        │       ├── MainActivity.kt
        │       ├── PermissionsRationaleActivity.kt
        │       ├── di/AppContainer.kt
        │       ├── data/
        │       │   ├── DataStoreSyncStateStore.kt
        │       │   ├── HealthConnectFloorsSinkImpl.kt
        │       │   └── SamsungFloorsSourceImpl.kt
        │       ├── work/
        │       │   ├── FloorsSyncWorker.kt
        │       │   └── SyncScheduler.kt
        │       └── ui/
        │           ├── FloorsBridgeViewModel.kt
        │           └── DashboardScreen.kt
        └── test/kotlin/com/floorsbridge/app/
            ├── data/DataStoreSyncStateStoreTest.kt
            ├── work/FloorsSyncWorkerPolicyTest.kt
            └── ui/FloorsBridgeViewModelTest.kt
```

---

### Task 1: Repository Setup, Gradle Wrapper, `:core` Module & Domain Contracts

**Files:**
- Create: `.gitignore`, `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`, `gradlew`, `gradlew.bat`
- Create: `core/build.gradle.kts`
- Create: `core/src/main/kotlin/com/floorsbridge/core/model/FloorsModels.kt`
- Create: `core/src/main/kotlin/com/floorsbridge/core/ports/SyncPorts.kt`
- Test: `core/src/test/kotlin/com/floorsbridge/core/model/FloorsModelsTest.kt`

**Interfaces:**
- Produces (`com.floorsbridge.core.model`):
  - `data class HourlyFloorsBucket(val startTime: Instant, val endTime: Instant, val floors: Double)`
  - `data class HealthConnectFloorsRecord(val startTime: Instant, val endTime: Instant, val startZoneOffset: ZoneOffset, val endZoneOffset: ZoneOffset, val floors: Double, val clientRecordId: String, val clientRecordVersion: Long)`
  - `enum class SyncTrigger { AUTO, MANUAL, BACKFILL_7D, BACKFILL_30D }`
  - `enum class SyncIntervalHours(val hours: Long) { TWO(2), SIX(6), TWELVE(12) }`
  - `enum class SyncFailureKind { DEVELOPER_MODE_DISABLED, SAMSUNG_NOT_INSTALLED, SAMSUNG_PERMISSION_DENIED, HEALTH_CONNECT_UNAVAILABLE, HEALTH_CONNECT_PERMISSION_DENIED, TRANSIENT, UNKNOWN }`
  - `sealed interface SyncResult { data class Success(val bucketsWritten: Int, val totalFloorsInWindow: Double, val todayFloors: Double, val timestamp: Instant) : SyncResult; data object SkippedAlreadyRunning : SyncResult; data class Failure(val kind: SyncFailureKind, val message: String, val timestamp: Instant) : SyncResult }`
  - `data class SyncLogEntry(val timestampEpochMillis: Long, val trigger: SyncTrigger, val success: Boolean, val bucketsWritten: Int, val totalFloors: Double, val errorKind: SyncFailureKind? = null, val errorMessage: String? = null)`
  - `data class SyncPreferencesState(val autoSyncEnabled: Boolean = true, val interval: SyncIntervalHours = SyncIntervalHours.SIX, val hasCompletedInitialSync: Boolean = false, val lastSuccessEpochMillis: Long? = null, val lastTodayFloors: Double = 0.0, val recentLogs: List<SyncLogEntry> = emptyList())`
- Produces (`com.floorsbridge.core.ports`):
  - `interface SamsungFloorsSource { suspend fun readHourlyTotals(windowStart: Instant, windowEnd: Instant, zoneId: ZoneId): List<HourlyFloorsBucket> }`
  - `interface HealthConnectFloorsSink { suspend fun upsertFloors(records: List<HealthConnectFloorsRecord>) }`
  - `interface SyncStateStore { suspend fun readState(): SyncPreferencesState; suspend fun recordSyncSuccess(timestamp: Instant, todayFloors: Double, logEntry: SyncLogEntry); suspend fun recordSyncFailure(logEntry: SyncLogEntry) }`
  - `fun interface ClockProvider { fun now(): Instant }`
  - `class SyncSourceException(val kind: SyncFailureKind, message: String, cause: Throwable? = null) : Exception(message, cause)`

- [ ] **Step 1: Initialize git repo and `.gitignore`**

Initialize git (`git init`), ignore `.gradle/`, `build/`, `local.properties`, `.idea/`, `*.iml`, `app/libs/*.aar` (keep `app/libs/.gitkeep`), and commit the approved spec and this plan.

- [ ] **Step 2: Scaffold Gradle wrapper, version catalog, root build files, and `:core` module**

Include `:core` (and `:app` stub or conditionally register `:app` in Task 4—register `:core` now, add `:app` in Task 4 so `./gradlew :core:test` works immediately with zero Android SDK dependency). Use Kotlin `2.1.x`, Gradle `8.11.x`, JUnit 5, `kotlinx-coroutines-core` & `kotlinx-coroutines-test`.

- [ ] **Step 3: Write failing model smoke test in `core/src/test/kotlin/com/floorsbridge/core/model/FloorsModelsTest.kt`**

```kotlin
class FloorsModelsTest {
    @Test
    fun `default preferences enable auto sync every 6 hours`() {
        val state = SyncPreferencesState()
        assertTrue(state.autoSyncEnabled)
        assertEquals(SyncIntervalHours.SIX, state.interval)
        assertEquals(6L, state.interval.hours)
        assertFalse(state.hasCompletedInitialSync)
    }
}
```

- [ ] **Step 4: Run test to verify it fails**

Run: `.\gradlew.bat :core:test`
Expected: FAIL (`Unresolved reference: SyncPreferencesState`).

- [ ] **Step 5: Implement `FloorsModels.kt` and `SyncPorts.kt`**

Create the exact types listed in the **Interfaces** block above.

- [ ] **Step 6: Run test to verify it passes**

Run: `.\gradlew.bat :core:test`
Expected: PASS (`FloorsModelsTest` green).

- [ ] **Step 7: Commit**

```bash
git add .gitignore settings.gradle.kts build.gradle.kts gradle.properties gradle gradlew gradlew.bat core docs
git commit -m "chore: bootstrap Gradle :core module and domain contracts"
```

---

### Task 2: Sync Window Calculator & Hourly Bucket Mapper (TDD in `:core`)

**Files:**
- Create: `core/src/main/kotlin/com/floorsbridge/core/sync/SyncWindowCalculator.kt`
- Create: `core/src/main/kotlin/com/floorsbridge/core/sync/BucketMapper.kt`
- Test: `core/src/test/kotlin/com/floorsbridge/core/sync/SyncWindowCalculatorTest.kt`
- Test: `core/src/test/kotlin/com/floorsbridge/core/sync/BucketMapperTest.kt`

**Interfaces:**
- Consumes: `HourlyFloorsBucket`, `HealthConnectFloorsRecord`, `SyncTrigger` from Task 1.
- Produces (`com.floorsbridge.core.sync`):
  - `data class SyncWindow(val start: Instant, val end: Instant)`
  - `object SyncWindowCalculator { fun compute(trigger: SyncTrigger, hasCompletedInitialSync: Boolean, now: Instant, zoneId: ZoneId): SyncWindow; fun todayWindow(now: Instant, zoneId: ZoneId): SyncWindow }`
  - `object BucketMapper { const val MAX_BATCH_SIZE: Int = 200; fun clientRecordIdFor(startTime: Instant): String; fun mapBuckets(buckets: List<HourlyFloorsBucket>, now: Instant, zoneId: ZoneId, version: Long): List<HealthConnectFloorsRecord>; fun chunk(records: List<HealthConnectFloorsRecord>, batchSize: Int = MAX_BATCH_SIZE): List<List<HealthConnectFloorsRecord>> }`

- [ ] **Step 1: Write failing tests in `SyncWindowCalculatorTest.kt`**

Assert:
- `firstRunManualOrAutoUses7DayWindow`: when `hasCompletedInitialSync = false` and trigger is `AUTO` or `MANUAL`, `start` equals `now.atZone(zoneId).toLocalDate().minusDays(6).atStartOfDay(zoneId).toInstant()` and `end == now`.
- `routineSyncUses48HourLookbackAlignedToHour`: when `hasCompletedInitialSync = true` and trigger is `AUTO` or `MANUAL`, `start` equals `now.minus(Duration.ofHours(48)).truncatedTo(ChronoUnit.HOURS)` and `end == now`.
- `backfill7dAnd30dHonorExplicitDays`: `BACKFILL_7D` starts 6 days ago at 00:00 local; `BACKFILL_30D` starts 29 days ago at 00:00 local; `end == now`.
- `todayWindowStartsAtLocalMidnight`: `todayWindow` returns `[local 00:00, now]`.

- [ ] **Step 2: Write failing tests in `BucketMapperTest.kt` (including Review Focus #1, #2, #3)**

Assert:
- `mapsPositiveBucketWithUtcEpochHourIdAndVersion`: `2026-12-01T13:00:00Z` → `clientRecordId == "floors_hour_${startTime.epochSecond / 3600}"`, `clientRecordVersion == version`, `floors == 4.0`.
- `dstFallBackProducesDistinctIdsAndOffsets` *(Review Focus #1)*: in `ZoneId.of("Europe/Berlin")` on `2026-10-25`, the two 02:00–03:00 local hours (`2026-10-25T00:00:00Z` at `+02:00` and `2026-10-25T01:00:00Z` at `+01:00`) map to two distinct `clientRecordId` values with offsets `+02:00` and `+01:00`.
- `clampsFutureEndTimeAndDropsZeroOrNegativeDuration` *(Review Focus #2)*: bucket `[14:00, 15:00]` at `now = 14:23` clamps `endTime` to `14:23`; bucket `[14:23, 15:00]` or `[15:00, 16:00]` is dropped.
- `filtersZeroNegativeAndNonFiniteFloors` *(Review Focus #3)*: buckets with `0.0`, `-2.0`, `Double.NaN`, `Double.POSITIVE_INFINITY` are dropped; `0.5` and `3.0` are retained.
- `chunksIntoBatchesOf200`: 450 records split into sizes `[200, 200, 50]`.

- [ ] **Step 3: Run tests to verify they fail**

Run: `.\gradlew.bat :core:test`
Expected: FAIL (`Unresolved reference: SyncWindowCalculator` / `BucketMapper`).

- [ ] **Step 4: Implement `SyncWindowCalculator.kt` and `BucketMapper.kt`**

Implement exact signatures from **Interfaces**. Use `zoneId.rules.getOffset(instant)` separately for `startTime` and `endTime` so DST boundaries emit accurate offsets.

- [ ] **Step 5: Run tests to verify they pass**

Run: `.\gradlew.bat :core:test`
Expected: PASS (all tests in `SyncWindowCalculatorTest` and `BucketMapperTest`).

- [ ] **Step 6: Commit**

```bash
git add core/src
git commit -m "feat(core): add sync window calculator and hourly bucket mapper"
```

---

### Task 3: `SyncFloorsUseCase` Orchestrator (TDD in `:core`)

**Files:**
- Create: `core/src/main/kotlin/com/floorsbridge/core/sync/SyncFloorsUseCase.kt`
- Test: `core/src/test/kotlin/com/floorsbridge/core/sync/SyncFloorsUseCaseTest.kt`

**Interfaces:**
- Consumes: All Task 1 models/ports + Task 2 `SyncWindowCalculator` and `BucketMapper`.
- Produces (`com.floorsbridge.core.sync`):
  - `class SyncFloorsUseCase(private val samsungSource: SamsungFloorsSource, private val healthConnectSink: HealthConnectFloorsSink, private val stateStore: SyncStateStore, private val clock: ClockProvider = ClockProvider { Instant.now() }, private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() })`
  - `suspend fun execute(trigger: SyncTrigger): SyncResult`

- [ ] **Step 1: Write failing tests in `SyncFloorsUseCaseTest.kt` (including Review Focus #4)**

Build lightweight in-memory fakes for `SamsungFloorsSource`, `HealthConnectFloorsSink`, and `SyncStateStore`. Assert:
- `initialSyncReads7DaysWritesMappedRecordsAndMarksInitialSyncDone`: verifies window passed to `samsungSource`, chunked calls to `healthConnectSink` (test 250 buckets → 2 upsert calls of 200 and 50), `todayFloors` sums only buckets whose `startTime >= localMidnight`, and `stateStore.recordSyncSuccess` receives matching `SyncLogEntry`.
- `emptyWindowSucceedsWithZeroRecordsAndDoesNotCallSink`: 0 buckets returns `SyncResult.Success(bucketsWritten = 0, totalFloorsInWindow = 0.0, todayFloors = 0.0, ...)` without invoking `healthConnectSink.upsertFloors`, and still records success.
- `reSyncingSameHourUsesSameClientRecordIdWithHigherVersion`: two consecutive runs at `t1 < t2` emit identical `clientRecordId` with `v2 > v1`.
- `classifiesSyncSourceExceptionAndRecordsFailure`: throwing `SyncSourceException(SyncFailureKind.DEVELOPER_MODE_DISABLED, ...)` returns `SyncResult.Failure(DEVELOPER_MODE_DISABLED, ...)` and persists a failure `SyncLogEntry`.
- `classifiesUnexpectedRuntimeExceptionAsTransient`: generic `RuntimeException` maps to `SyncFailureKind.TRANSIENT` and logs failure.
- `concurrentCallsCoalesceViaSingleFlightMutex` *(Review Focus #4)*: suspending first call inside `samsungSource` while launching a second `execute(SyncTrigger.MANUAL)` causes the second call to return `SyncResult.SkippedAlreadyRunning` immediately without double-reading or double-logging.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :core:test`
Expected: FAIL (`Unresolved reference: SyncFloorsUseCase`).

- [ ] **Step 3: Implement `SyncFloorsUseCase.kt`**

Use a `Mutex` with `tryLock()` (unlocking in `finally`) so overlapping invocations return `SyncResult.SkippedAlreadyRunning`. Map buckets via `BucketMapper`, chunk via `BucketMapper.chunk`, call `healthConnectSink.upsertFloors` per chunk when non-empty, compute `todayFloors` over buckets with `startTime >= todayWindow.start`, and record success/failure in `stateStore`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :core:test`
Expected: PASS (all `:core` tests green).

- [ ] **Step 5: Commit**

```bash
git add core/src
git commit -m "feat(core): add single-flight SyncFloorsUseCase orchestrator"
```

---

### Task 4: Android SDK Setup, `:app` Scaffold, DataStore Persistence & WorkManager Scheduling

**Files:**
- Modify: `settings.gradle.kts`, `gradle/libs.versions.toml`
- Create: `app/build.gradle.kts`, `app/libs/.gitkeep`
- Create: `app/src/main/AndroidManifest.xml`, `app/src/main/res/values/strings.xml`
- Create: `app/src/main/kotlin/com/floorsbridge/app/data/DataStoreSyncStateStore.kt`
- Create: `app/src/main/kotlin/com/floorsbridge/app/work/FloorsSyncWorker.kt`
- Create: `app/src/main/kotlin/com/floorsbridge/app/work/SyncScheduler.kt`
- Test: `app/src/test/kotlin/com/floorsbridge/app/data/DataStoreSyncStateStoreTest.kt`
- Test: `app/src/test/kotlin/com/floorsbridge/app/work/FloorsSyncWorkerPolicyTest.kt`

**Interfaces:**
- Consumes: `:core` models, `SyncStateStore`, `SyncFloorsUseCase`, `SyncFailureKind`, `SyncIntervalHours`.
- Produces (`com.floorsbridge.app.data`, `com.floorsbridge.app.work`):
  - `class DataStoreSyncStateStore(private val dataStore: DataStore<Preferences>, private val gson: Gson = Gson()) : SyncStateStore` plus:
    - `val stateFlow: Flow<SyncPreferencesState>`
    - `suspend fun setAutoSyncEnabled(enabled: Boolean)`
    - `suspend fun setInterval(interval: SyncIntervalHours)`
    - `companion object { const val MAX_LOG_ENTRIES: Int = 20 }`
  - `interface SyncUseCaseProvider { val syncFloorsUseCase: SyncFloorsUseCase }`
  - `object WorkerResultMapper { const val MAX_RETRY_ATTEMPTS: Int = 3; fun map(result: SyncResult, runAttemptCount: Int): ListenableWorker.Result }`
  - `class FloorsSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params)`
  - `interface SyncScheduler { fun applySchedule(enabled: Boolean, interval: SyncIntervalHours) }`
  - `class WorkManagerSyncScheduler(private val workManager: WorkManager) : SyncScheduler` (unique work name `"floors_bridge_periodic_sync"`, `ExistingPeriodicWorkPolicy.UPDATE`, exponential backoff `30L` minutes).

- [ ] **Step 1: Ensure Android SDK platform 35 & build-tools 35.0.0 are installed on this PC**

Check if `C:\Users\vines\AppData\Local\Android\Sdk\platforms\android-35` exists; if not, install `android` CLI (per `android-cli` skill) and run `android sdk install platforms/android-35 build-tools/35.0.0`, and configure `local.properties` (`sdk.dir=C\:\\Users\\vines\\AppData\\Local\\Android\\Sdk`).

- [ ] **Step 2: Configure `:app` Gradle module and `AndroidManifest.xml`**

In `app/build.gradle.kts`:
- `namespace = "com.floorsbridge.app"`, `compileSdk = 35`, `minSdk = 29`, `targetSdk = 35`, Compose enabled.
- Dependencies: `implementation(project(":core"))`, `implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))`, `implementation(libs.gson)`, Compose BOM + Material 3, Health Connect `1.1.0`, WorkManager, DataStore Preferences, Lifecycle ViewModel Compose, Coroutines Android.
- Add a Gradle preflight task `verifySamsungSdkAar` attached to `preBuild` (only when `SamsungFloorsSourceImpl.kt` exists or controlled so Task 4 unit tests run cleanly even before the `.aar` is added, and when compiling `:app:assembleDebug` without `app/libs/*.aar`, emits a clear message pointing to `https://developer.samsung.com/health` and `app/libs/`).
In `AndroidManifest.xml`:
- `<uses-permission android:name="android.permission.health.WRITE_FLOORS_CLIMBED" />`
- `<queries>` for `com.sec.android.app.shealth` and `com.google.android.apps.healthdata`
- `MainActivity`, `PermissionsRationaleActivity` with `androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE`, and `activity-alias` `ViewPermissionUsageActivity` with `android.intent.action.VIEW_PERMISSION_USAGE` + `android.intent.category.HEALTH_PERMISSIONS` + `android:permission="android.permission.START_VIEW_PERMISSION_USAGE"`.

- [ ] **Step 3: Write failing tests in `DataStoreSyncStateStoreTest.kt` (Review Focus #5) and `FloorsSyncWorkerPolicyTest.kt`**

`DataStoreSyncStateStoreTest` (using `PreferenceDataStoreFactory.create` with JUnit `@TempDir`):
- `persistsAutoSyncAndIntervalAndInitialSyncFlags`
- `capsRecentLogsTo20NewestEntriesInReverseChronologicalOrder` *(Review Focus #5)*: append 25 entries, assert `recentLogs.size == 20` and newest entry is first.
- `recoversGracefullyFromCorruptLogJson` *(Review Focus #5)*: write `"{not valid json"` to the logs preference key, assert `readState().recentLogs` is `emptyList()` without throwing.

`FloorsSyncWorkerPolicyTest`:
- `successAndSkippedMapToWorkerSuccess`
- `transientFailureRetriesUntilAttempt3ThenFails` (attempt 0, 1, 2 → `Result.retry()`, attempt 3 → `Result.failure()`)
- `developerModeAndPermissionFailuresFailImmediatelyWithoutRetry`

- [ ] **Step 4: Run `:app` unit tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest`
Expected: FAIL (`Unresolved reference: DataStoreSyncStateStore` / `WorkerResultMapper`).

- [ ] **Step 5: Implement `DataStoreSyncStateStore.kt`, `FloorsSyncWorker.kt`, and `SyncScheduler.kt`**

Implement exact signatures from **Interfaces**. `FloorsSyncWorker` resolves `SyncFloorsUseCase` from `(applicationContext as FloorsBridgeApplication).container.syncFloorsUseCase` (wired in Task 5; use a clean provider interface `SyncUseCaseProvider` on Application so Task 4 compiles cleanly now).

- [ ] **Step 6: Run tests to verify they pass**

Run: `.\gradlew.bat :core:test :app:testDebugUnitTest`
Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add settings.gradle.kts gradle/libs.versions.toml app
git commit -m "feat(app): add Android module, DataStore persistence, and WorkManager scheduler"
```

---

### Task 5: Health Connect Sink, Samsung Health Data SDK Adapter & DI Container

**Files:**
- Create: `app/src/main/kotlin/com/floorsbridge/app/data/HealthConnectFloorsSinkImpl.kt`
- Create: `app/src/main/kotlin/com/floorsbridge/app/data/SamsungFloorsSourceImpl.kt`
- Create: `app/src/main/kotlin/com/floorsbridge/app/di/AppContainer.kt`
- Create: `app/src/main/kotlin/com/floorsbridge/app/FloorsBridgeApplication.kt`
- Test: `app/src/test/kotlin/com/floorsbridge/app/data/HealthConnectRecordConverterTest.kt`

**Interfaces:**
- Consumes: `:core` ports/models, `DataStoreSyncStateStore`, `WorkManagerSyncScheduler`, `SyncUseCaseProvider`.
- Produces (`com.floorsbridge.app.data`, `com.floorsbridge.app.di`):
  - `object HealthConnectRecordConverter { fun toSdkRecord(record: HealthConnectFloorsRecord): FloorsClimbedRecord }`
  - `interface HealthConnectGateway : HealthConnectFloorsSink { fun isAvailable(): Boolean; suspend fun hasWritePermission(): Boolean; fun requiredPermissions(): Set<String> }`
  - `class HealthConnectFloorsSinkImpl(private val context: Context) : HealthConnectGateway`
  - `interface SamsungHealthGateway : SamsungFloorsSource { fun isSamsungHealthInstalled(): Boolean; suspend fun hasReadPermission(): Boolean; suspend fun requestReadPermission(activity: Activity): Boolean }`
  - `class SamsungFloorsSourceImpl(private val context: Context) : SamsungHealthGateway`
  - `class AppContainer(context: Context)` exposing `stateStore: DataStoreSyncStateStore`, `healthConnectGateway: HealthConnectGateway`, `samsungHealthGateway: SamsungHealthGateway`, `syncScheduler: SyncScheduler`, `syncFloorsUseCase: SyncFloorsUseCase`.
  - `class FloorsBridgeApplication : Application(), SyncUseCaseProvider` exposing `lateinit var container: AppContainer` and `override val syncFloorsUseCase: SyncFloorsUseCase`.

- [ ] **Step 1: Verify Samsung Health Data SDK `.aar` presence and inspect exact API signatures**

Check `app/libs/*.aar`. If not yet dropped by the user, pause and ask the user to drop the downloaded Samsung Health Data SDK `.aar` from `https://developer.samsung.com/health` into `c:\Users\vines\Projects\FloorsBridge\app\libs\`. Once present, inspect `FloorsClimbedType`, `DataTypes`, `LocalTimeFilter`, `LocalTimeGroup`, `LocalTimeGroupUnit`, `HealthDataStore`, and `Permission` via `javap` on `classes.jar` inside the `.aar` so every call compiles against the exact SDK version (`1.0.0` or `1.1.0`).

- [ ] **Step 2: Write failing unit test `HealthConnectRecordConverterTest.kt`**

Assert `HealthConnectRecordConverter.toSdkRecord(...)` preserves `startTime`, `endTime`, `startZoneOffset`, `endZoneOffset`, `floors`, sets `metadata.recordingMethod == Metadata.RECORDING_METHOD_UNKNOWN`, `metadata.clientRecordId == record.clientRecordId`, and `metadata.clientRecordVersion == record.clientRecordVersion`.

- [ ] **Step 3: Run test to verify it fails**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "*HealthConnectRecordConverterTest*"`
Expected: FAIL (`Unresolved reference: HealthConnectRecordConverter`).

- [ ] **Step 4: Implement `HealthConnectFloorsSinkImpl.kt`, `SamsungFloorsSourceImpl.kt`, `AppContainer.kt`, and `FloorsBridgeApplication.kt`**

- `HealthConnectFloorsSinkImpl`: uses `HealthConnectClient.getSdkStatus(context)` for availability, `permissionController.getGrantedPermissions()` for `HealthPermission.getWritePermission(FloorsClimbedRecord::class)`, and `client.insertRecords(...)` mapping `SecurityException` → `SyncSourceException(HEALTH_CONNECT_PERMISSION_DENIED, ...)` and unavailable status → `HEALTH_CONNECT_UNAVAILABLE`.
- `SamsungFloorsSourceImpl`: checks package `com.sec.android.app.shealth` installation, uses `HealthDataService.getStore(context)`, builds hourly `DataTypes.FLOORS_CLIMBED.TOTAL` aggregate request (`LocalTimeGroup.of(LocalTimeGroupUnit.HOURLY, 1)`, `Ordering.ASC`), converts returned buckets into `List<HourlyFloorsBucket>`, and maps Samsung SDK authorization/developer-mode/permission error codes into `SyncFailureKind.DEVELOPER_MODE_DISABLED`, `SAMSUNG_PERMISSION_DENIED`, `SAMSUNG_NOT_INSTALLED`, or `TRANSIENT`.
- Register `FloorsBridgeApplication` in `AndroidManifest.xml` (`android:name=".FloorsBridgeApplication"`).

- [ ] **Step 5: Run tests and debug build to verify compilation against real `.aar`**

Run: `.\gradlew.bat :core:test :app:testDebugUnitTest :app:compileDebugKotlin`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add app/src
git commit -m "feat(app): implement Health Connect sink and Samsung Health SDK adapter"
```

---

### Task 6: Single-Screen Compose Dashboard, Permissions Flow, README & S24 Ultra Verification

**Files:**
- Create: `app/src/main/kotlin/com/floorsbridge/app/ui/FloorsBridgeViewModel.kt`
- Create: `app/src/main/kotlin/com/floorsbridge/app/ui/DashboardScreen.kt`
- Create: `app/src/main/kotlin/com/floorsbridge/app/MainActivity.kt`
- Create: `app/src/main/kotlin/com/floorsbridge/app/PermissionsRationaleActivity.kt`
- Create: `README.md`
- Test: `app/src/test/kotlin/com/floorsbridge/app/ui/FloorsBridgeViewModelTest.kt`

**Interfaces:**
- Consumes: `AppContainer`, `SyncFloorsUseCase`, `DataStoreSyncStateStore`, `HealthConnectGateway`, `SamsungHealthGateway`, `SyncScheduler`.
- Produces (`com.floorsbridge.app.ui`):
  - `data class SetupStatus(val samsungInstalled: Boolean, val samsungPermissionGranted: Boolean, val healthConnectAvailable: Boolean, val healthConnectPermissionGranted: Boolean) { val allReady: Boolean }`
  - `data class DashboardUiState(val setup: SetupStatus, val prefs: SyncPreferencesState, val isSyncing: Boolean = false, val statusBanner: String? = null)`
  - `class FloorsBridgeViewModel(...) : ViewModel()` exposing `val uiState: StateFlow<DashboardUiState>`, `fun refreshPermissions()`, `fun syncNow()`, `fun backfill7Days()`, `fun backfill30Days()`, `fun onAutoSyncToggled(enabled: Boolean)`, `fun onIntervalSelected(interval: SyncIntervalHours)`.

- [ ] **Step 1: Write failing unit tests in `FloorsBridgeViewModelTest.kt`**

Assert:
- `initialRefreshComputesSetupAllReadyAndAppliesSchedule`
- `onIntervalSelectedPersistsAndReschedulesWorkManager`
- `onAutoSyncToggledFalseCancelsSchedule`
- `syncNowRunsManualTriggerAndClearsIsSyncing`
- `backfill7And30InvokeRespectiveTriggers`
- `failureSurfacesActionableBannerMessage`

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "*FloorsBridgeViewModelTest*"`
Expected: FAIL (`Unresolved reference: FloorsBridgeViewModel`).

- [ ] **Step 3: Implement `FloorsBridgeViewModel.kt`, `DashboardScreen.kt`, `MainActivity.kt`, `PermissionsRationaleActivity.kt`, and `README.md`**

`DashboardScreen` Material 3 single-screen layout:
1. **Today Summary Card:** App title `FloorsBridge`, status badge (`Synced` / `Needs Setup` / `Error`), today's synced floor count, last sync timestamp.
2. **Setup & Permissions Card** (collapsible once `setup.allReady == true`):
   - Expandable 4-step Samsung Developer Mode guide (*Samsung Health → Settings → About Samsung Health → tap Version 10× → Developer mode → Enable Developer Mode for Data Read*).
   - Samsung Health Floors read permission row + **Grant** button.
   - Health Connect Floors write permission row + **Grant** button.
   - Shortcuts: **Open Health Connect** (`ACTION_HEALTH_CONNECT_SETTINGS`) and **Battery Settings** (`ACTION_APPLICATION_DETAILS_SETTINGS`).
3. **Sync Controls Card:** Primary **Sync Now** button (with progress indicator while `isSyncing`), **Auto-Sync** switch, segmented `2h` / `6h` / `12h` interval picker (default `6h`), secondary **Backfill 7d** and **Backfill 30d** buttons.
4. **Recent Sync Log Card:** Last 20 runs showing timestamp, trigger label, buckets written, total floors, and inline error reason if failed.

`MainActivity`: hosts `DashboardScreen`, wires Health Connect's `PermissionController.createRequestPermissionResultContract()` and Samsung Health's `requestReadPermission(activity)`, refreshes permission state in `onResume`.

`README.md`: concise setup & sideloading instructions (downloading `.aar` from `https://developer.samsung.com/health` into `app/libs/`, enabling Samsung Developer Mode, building & installing via ADB on Galaxy S24 Ultra).

- [ ] **Step 4: Run full unit test suite and assemble debug APK**

Run: `.\gradlew.bat :core:test :app:testDebugUnitTest :app:assembleDebug`
Expected: PASS, outputting `app/build/outputs/apk/debug/app-debug.apk`.

- [ ] **Step 5: Commit**

```bash
git add app/src README.md
git commit -m "feat(app): add single-screen Compose dashboard, permissions flow, and README"
```

- [ ] **Step 6: On-device Galaxy S24 Ultra verification checklist (when S24 Ultra is connected via ADB)**

1. Install APK: `adb install -r app\build\outputs\apk\debug\app-debug.apk`
2. Enable Samsung Health Developer Mode for Data Read on phone.
3. Open FloorsBridge, grant Samsung Health read + Health Connect write permissions, tap **Sync Now**.
4. Verify records in **Health Connect → Data and access → Activity → Floors climbed** attributed to **FloorsBridge**.
5. Tap **Sync Now** a second time and verify total floors in Health Connect and **Google Health** do **not** double-count.
6. Verify WorkManager job is enqueued (`adb shell dumpsys jobscheduler | findstr floorsbridge`).
