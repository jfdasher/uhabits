# Auto CSV Export Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers-extended-cc:subagent-driven-development (recommended) or superpowers-extended-cc:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Keep `Loop Habits CSV.zip` in the user's backup folder continuously up to date: re-export 30 s after the last edit, plus once a day after midnight.

**Architecture:** Built and tested in GitHub Actions on the fork (Task 0). A `CommandRunner.Listener` (same hook `WidgetUpdater` uses) calls an `ExportScheduler` on every command. The WorkManager-backed scheduler enqueues unique one-time work with `REPLACE` + 30 s initial delay (restartable countdown that survives process death) and a unique daily periodic job. The worker refreshes "today", recomputes habits, runs the existing `HabitsCSVExporter`, and writes the zip via temp-file-then-rename into the SAF folder stored in the `publicBackupFolder` preference.

**Tech Stack:** GitHub Actions + android-emulator-runner, Kotlin, Android (minSdk 28, targetSdk 36), androidx.work (WorkManager), androidx.documentfile, kotlin-inject, JUnit4.

**Spec:** `docs/superpowers/specs/2026-12-09-auto-csv-export-design.md`

## Global Constraints

- Output filename is exactly `Loop Habits CSV.zip` (no date). Temp file name prefix is exactly `Loop Habits CSV.zip.tmp`.
- Zip content comes from `HabitsCSVExporter(habitList, habitList.toList()).writeArchive()`, unchanged; it's the same set of habits as the manual "Export CSV" (`ListHabitsBehavior.onExportCSV`).
- Destination = `publicBackupFolder` shared preference (content tree URI or file URI), resolved exactly as `AutoBackup` does. If unset/unresolvable, log and skip (no fallback location).
- Unique work names: `auto-csv-export` (debounced) and `auto-csv-export-daily` (periodic).
- Debounce delay: 30 seconds. Daily job: 24 h period, first run 5 minutes after the next start-of-day (respecting `preferences.midnightDelayHours`).
- Do not add Co-Authored-By or other self-credit lines to commits.
- **No local Android toolchain.** Never run Gradle, the SDK or an emulator locally. All building and testing happens in GitHub Actions on the fork `jfdasher/uhabits`: commit, push `feature/auto-csv-export` to `origin`, and watch the run (the "CI verify" command below). On failure: `gh run view <id> --log-failed -R jfdasher/uhabits`.
- **CI verify:** `git push -q origin feature/auto-csv-export && sleep 15 && gh run watch --exit-status $(gh run list -R jfdasher/uhabits -b feature/auto-csv-export -L1 --json databaseId -q ".[0].databaseId") -R jfdasher/uhabits`
- Application ID is `org.isoron.uhabits.jfd` (suffix `.jfd` on all variants), so the fork installs beside the store app.
- Release signing uses the existing `LOOP_KEY_ALIAS` / `LOOP_KEY_PASSWORD` / `LOOP_KEY_STORE` / `LOOP_STORE_PASSWORD` env hook in `uhabits-android/build.gradle.kts`. Fork secrets already exist: `LOOP_KEYSTORE_B64` (base64 PKCS12), `LOOP_KEY_ALIAS`, `LOOP_KEY_PASSWORD`, `LOOP_STORE_PASSWORD`.

**User decisions (already made):**
- "B" — WorkManager unique work with REPLACE as the restartable 30 s countdown.
- Dump the existing zip format, no format change.
- One canonical filename without the date string, for Syncthing.
- Defaults accepted: reuse the Settings backup folder; temp-file-then-swap; daily post-midnight refresh.
- No Tasker intent in this change.
- Build in GitHub Actions on the user's fork rather than a local dev environment; package suffix `.jfd`; signed release APK published as a run artifact.

## Review Focus

1. **No backup folder set** — the worker must succeed quietly (log only) and never crash or retry-loop. Test: `AutoCsvExporterTest.skipsWhenNoFolderConfigured` (Task 2).
2. **Stale temp file left by a killed export** — next run must still produce exactly one `Loop Habits CSV.zip` and no leftover temps, and must not produce `Loop Habits CSV (1).zip`. Test: `AutoCsvExporterTest.replacesExistingAndCleansStaleTemp` (Task 2).
3. **Burst of edits (e.g. ticking 5 habits fast, or Tasker firing several)** — exactly one export after the last edit, not one per edit. Covered by REPLACE semantics; test: `AutoExportListenerTest.everyCommandReschedules` asserts the scheduler is called per command (REPLACE does the collapsing), and Task 5 checks on-device.
4. **Day rollover with a long-lived process** — the daily export must include the new day's row and decayed scores, not yesterday's. Worker calls `setToday(computeToday(...))` and `recompute()` before exporting (Task 3); verified on device in Task 5.
5. **Folder permission revoked / SAF folder deleted** — `DocumentFile` ops return null/false; export must log and return `false`, never throw out of the worker. Test: `AutoCsvExporterTest.returnsFalseWhenFolderMissing` (Task 2).

---

### Task 0: GitHub Actions CI and side-by-side package

**Goal:** Every push to the fork builds a signed, side-by-side-installable release APK, runs JVM unit tests, and runs the targeted instrumented tests on an emulator.

**Files:**
- Create: `.github/workflows/build.yml`
- Modify: `uhabits-android/build.gradle.kts` (`applicationIdSuffix = ".jfd"` in `defaultConfig`)
- Modify: `uhabits-android/src/main/AndroidManifest.xml:282` (FileProvider `android:authorities="${applicationId}"`)
- Modify: `uhabits-android/src/main/java/org/isoron/uhabits/utils/ViewExtensions.kt:128` (authority = `context.packageName`)
- Modify: `uhabits-android/src/main/java/org/isoron/uhabits/activities/settings/SettingsFragment.kt:192` (`BackupManager.dataChanged(requireContext().packageName)`)

**Workflow decisions:**
- Triggers: `push` (all branches) and `workflow_dispatch`; `concurrency` per ref with `cancel-in-progress: true`.
- Job `build` (ubuntu-latest): `actions/checkout@v4`, `actions/setup-java@v4` (temurin 17), `gradle/actions/setup-gradle@v4`. If `secrets.LOOP_KEYSTORE_B64` is non-empty, decode it to `$RUNNER_TEMP/release.jks` and export `LOOP_KEY_STORE`, `LOOP_KEY_ALIAS`, `LOOP_KEY_PASSWORD`, `LOOP_STORE_PASSWORD` via `$GITHUB_ENV` (never export the alias without the store, since `build.gradle.kts` would call `file(null)`). Run `./gradlew :uhabits-android:testDebugUnitTest :uhabits-android:assembleRelease`. Upload `uhabits-android/build/outputs/apk/release/*.apk` with `actions/upload-artifact@v4`, name `loop-jfd-release`, plus the unit-test reports on failure.
- Job `instrumented` (ubuntu-latest, parallel to `build`): enable KVM (the standard udev rule step from the android-emulator-runner README), same Java/Gradle setup, `reactivecircus/android-emulator-runner@v2` with `api-level: 34`, `target: google_apis`, `arch: x86_64`, script `./gradlew :uhabits-android:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.package=org.isoron.uhabits.export,org.isoron.uhabits.database`. Upload `uhabits-android/build/reports/androidTests` on failure.
- Do not run upstream's full instrumented/screenshot suite or `:uhabits-core:build` (JS/karma).

**Acceptance Criteria:**
- [ ] Workflow run on `feature/auto-csv-export` concludes `success` for both jobs.
- [ ] Artifact `loop-jfd-release` contains exactly one release APK, and the `build` log shows `validateSigningRelease` / `packageRelease` ran with the keystore (signed, not `-unsigned.apk`).
- [ ] `applicationIdSuffix = ".jfd"` is in `defaultConfig`; FileProvider authority is `${applicationId}` and code uses `context.packageName`.

**Verify:** CI verify (Global Constraints) → run concludes `success`; then `gh run download <id> -R jfdasher/uhabits -n loop-jfd-release -D /tmp/claude-1000/s/332697164892/scratchpad/apk && ls /tmp/claude-1000/s/332697164892/scratchpad/apk` → one `.apk`

**Steps:**

- [ ] **Step 1:** Make the three source edits (suffix, FileProvider authority, BackupManager package).
- [ ] **Step 2:** Write `.github/workflows/build.yml` per the decisions above.
- [ ] **Step 3: Commit** — `git commit -m "Add GitHub Actions CI and .jfd application ID"`.
- [ ] **Step 4:** CI verify. Fix and re-push until green. Pre-existing upstream failures in `org.isoron.uhabits.database` tests (not AutoBackupTest) may be excluded with `notClass=` in the runner args; report any exclusion.
- [ ] **Step 5:** Download the artifact as in Verify.

```json:metadata
{"files": [".github/workflows/build.yml", "uhabits-android/build.gradle.kts", "uhabits-android/src/main/AndroidManifest.xml", "uhabits-android/src/main/java/org/isoron/uhabits/utils/ViewExtensions.kt", "uhabits-android/src/main/java/org/isoron/uhabits/activities/settings/SettingsFragment.kt"], "verifyCommand": "CI verify (see Global Constraints) then gh run download -n loop-jfd-release", "acceptanceCriteria": ["both CI jobs succeed on feature/auto-csv-export", "loop-jfd-release artifact contains a signed release APK", "applicationIdSuffix .jfd and FileProvider authority ${applicationId}"], "modelTier": "standard"}
```

---

### Task 1: Add WorkManager dependency

**Goal:** `androidx.work:work-runtime` available to `uhabits-android` (and `work-testing` for instrumented tests).

**Files:**
- Modify: `gradle/libs.versions.toml` (add `work = "2.10.1"`; libraries `work-runtime` = `androidx.work:work-runtime`, `work-testing` = `androidx.work:work-testing`)
- Modify: `uhabits-android/build.gradle.kts:109-143` (`implementation(libs.work.runtime)`, `androidTestImplementation(libs.work.testing)`)

**Acceptance Criteria:**
- [ ] CI `build` job succeeds with work-runtime on the classpath.

**Verify:** CI verify → run concludes `success`

**Steps:**

- [ ] **Step 1:** Add the version and two library entries to `libs.versions.toml`, and the two dependency lines to `uhabits-android/build.gradle.kts`, keeping the existing alphabetical-ish grouping.
- [ ] **Step 2: Commit** — `git commit -am "Add WorkManager dependency"`
- [ ] **Step 3:** CI verify → `success`. If 2.10.1 conflicts with compileSdk/AGP, use the newest 2.10.x that builds and note it in a follow-up commit.

```json:metadata
{"files": ["gradle/libs.versions.toml", "uhabits-android/build.gradle.kts"], "verifyCommand": "CI verify (see Global Constraints)", "acceptanceCriteria": ["CI build job succeeds with work-runtime on the classpath"], "modelTier": "mechanical"}
```

---

### Task 2: AutoCsvExporter with atomic write

**Goal:** A class that writes the CSV zip to `<publicBackupFolder>/Loop Habits CSV.zip` via a temp file, sharing folder resolution with `AutoBackup`.

**Files:**
- Create: `uhabits-android/src/main/java/org/isoron/uhabits/database/BackupFolder.kt`
- Modify: `uhabits-android/src/main/java/org/isoron/uhabits/database/AutoBackup.kt:36-53` (use `BackupFolder.resolve`)
- Create: `uhabits-android/src/main/java/org/isoron/uhabits/export/AutoCsvExporter.kt`
- Test: `uhabits-android/src/androidTest/java/org/isoron/uhabits/export/AutoCsvExporterTest.kt`

**Interfaces:**
- `object BackupFolder { fun resolve(context: Context): DocumentFile? }`: reads pref `publicBackupFolder`; `content` scheme → `DocumentFile.fromTreeUri`, else `DocumentFile.fromFile(File(uri.path!!))`; null if pref unset. Also returns null if the resolved dir doesn't exist or `!canWrite()`. `AutoBackup.run` keeps its private-dir fallback when this returns null.
- `class AutoCsvExporter(private val context: Context, private val habitList: HabitList)`
  - `companion object { const val FILENAME = "Loop Habits CSV.zip"; const val TMP_PREFIX = "Loop Habits CSV.zip.tmp" }`
  - `suspend fun run(): Boolean`: `false` + log if folder is null or any write step fails; `true` on success. Never throws (catch `Exception`, log via `Log.e("AutoCsvExporter", ...)`).
  - Write sequence: (1) delete every child whose name starts with `TMP_PREFIX`; (2) `dir.createFile("application/octet-stream", TMP_PREFIX)`. The provider may append an extension, so use the returned `DocumentFile` and don't look it up by name; (3) write bytes via `contentResolver.openOutputStream(tmp.uri, "wt")`; (4) `dir.findFile(FILENAME)?.delete()`; (5) `tmp.renameTo(FILENAME)`; if that returns false, fall back to creating/opening `FILENAME` directly with `"wt"`, writing the bytes, and deleting tmp.

**Acceptance Criteria:**
- [ ] With the pref set to a file URI of an empty dir, `run()` returns true and the dir contains exactly `Loop Habits CSV.zip`, a valid zip containing `Habits.csv`, `Checkmarks.csv`, `Scores.csv`.
- [ ] With an existing `Loop Habits CSV.zip` plus a stale `Loop Habits CSV.zip.tmp`, after `run()` the dir contains exactly one file, `Loop Habits CSV.zip`, with new contents.
- [ ] With the pref unset, `run()` returns false and writes nothing.
- [ ] With the pref pointing to a nonexistent dir, `run()` returns false and doesn't throw.
- [ ] `AutoBackupTest` still passes.

**Verify:** CI verify → `instrumented` job passes (all tests pass )

**Steps:**

- [ ] **Step 1: Write failing tests** in `AutoCsvExporterTest : BaseAndroidTest()`. Each test creates a fresh dir under `targetContext.cacheDir`, sets `PreferenceManager.getDefaultSharedPreferences(targetContext).edit().putString("publicBackupFolder", Uri.fromFile(dir).toString()).commit()` (or `remove(...)`), and builds the exporter with the test component's `habitList` (fixtures: create at least one habit with repetitions via `fixtures`, as other android tests do). Clear the pref in `@After`.
  - `writesCanonicalZip`: `assertTrue(runBlocking { exporter.run() })`; `assertEquals(listOf("Loop Habits CSV.zip"), dir.list()!!.toList())`; open with `java.util.zip.ZipFile` and assert entries `Habits.csv`, `Checkmarks.csv`, `Scores.csv` exist.
  - `replacesExistingAndCleansStaleTemp`: pre-create `Loop Habits CSV.zip` with bytes `"old"` and `Loop Habits CSV.zip.tmp` with `"junk"`; after run, `dir.list()` == `["Loop Habits CSV.zip"]` and its content != `"old"` (opens as a zip).
  - `skipsWhenNoFolderConfigured`: pref removed → `assertFalse(run())`.
  - `returnsFalseWhenFolderMissing`: pref = file URI of `File(cacheDir, "does-not-exist")` → `assertFalse(run())`.
- [ ] **Step 2:** (Red step is skipped: no local toolchain; CI runs tests only after implementation.)
- [ ] **Step 3:** Implement `BackupFolder.resolve` and switch `AutoBackup.run` to it (behavior unchanged). Implement `AutoCsvExporter` per the Interfaces block. Do the work in `withContext(Dispatchers.IO)`.
- [ ] **Step 4:** Commit, then CI verify → all pass.
- [ ] **Step 5: Commit** — `git add` the four files; `git commit -m "Add AutoCsvExporter writing canonical CSV zip to backup folder"`

```json:metadata
{"files": ["uhabits-android/src/main/java/org/isoron/uhabits/database/BackupFolder.kt", "uhabits-android/src/main/java/org/isoron/uhabits/database/AutoBackup.kt", "uhabits-android/src/main/java/org/isoron/uhabits/export/AutoCsvExporter.kt", "uhabits-android/src/androidTest/java/org/isoron/uhabits/export/AutoCsvExporterTest.kt"], "verifyCommand": "CI verify (see Global Constraints)", "acceptanceCriteria": ["run() writes exactly 'Loop Habits CSV.zip' containing Habits.csv, Checkmarks.csv, Scores.csv", "existing zip and stale .tmp are replaced/cleaned leaving one file", "unset pref -> false, nothing written", "missing dir -> false, no throw", "AutoBackupTest still passes"], "modelTier": "standard"}
```

---

### Task 3: Worker and WorkManager scheduler

**Goal:** A WorkManager worker that runs `AutoCsvExporter`, and a scheduler that enqueues the debounced and daily jobs.

**Files:**
- Create: `uhabits-android/src/main/java/org/isoron/uhabits/export/ExportScheduler.kt`
- Create: `uhabits-android/src/main/java/org/isoron/uhabits/export/AutoExportWorker.kt`
- Create: `uhabits-android/src/main/java/org/isoron/uhabits/export/WorkManagerExportScheduler.kt`
- Modify: `uhabits-android/src/main/java/org/isoron/uhabits/inject/HabitsApplicationComponent.kt` (provide `ExportScheduler` bound to `WorkManagerExportScheduler`, `@AppScope`)
- Test: `uhabits-android/src/androidTest/java/org/isoron/uhabits/export/WorkManagerExportSchedulerTest.kt`

**Interfaces:**
- `interface ExportScheduler { fun scheduleDebounced(); fun scheduleDaily() }`
- `class AutoExportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params)`. `doWork()`: `val c = HabitsApplication.component`; `setToday(computeToday(c.preferences.midnightDelayHours, 0))`; `for (h in c.habitList) h.recompute()`; `AutoCsvExporter(applicationContext, c.habitList).run()`; always `Result.success()` (a failed export is logged by the exporter; the next edit or daily run retries).
- `@Inject class WorkManagerExportScheduler(@AppContext context: Context, preferences: Preferences) : ExportScheduler`
  - `companion object { const val DEBOUNCE_WORK = "auto-csv-export"; const val DAILY_WORK = "auto-csv-export-daily"; val DEBOUNCE_DELAY: Duration = Duration.ofSeconds(30) }`
  - `scheduleDebounced()`: `enqueueUniqueWork(DEBOUNCE_WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<AutoExportWorker>().setInitialDelay(DEBOUNCE_DELAY).build())`
  - `scheduleDaily()`: initial delay = `DateUtils.getStartOfTomorrowWithOffset(preferences.midnightDelayHours, 0) + 5 min - System.currentTimeMillis()`; `enqueueUniquePeriodicWork(DAILY_WORK, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<AutoExportWorker>(24, TimeUnit.HOURS).setInitialDelay(...).build())`

**Acceptance Criteria:**
- [ ] Calling `scheduleDebounced()` twice leaves exactly one non-cancelled `ENQUEUED` work item under `auto-csv-export`.
- [ ] `scheduleDaily()` called twice leaves exactly one `ENQUEUED` item under `auto-csv-export-daily`.
- [ ] App builds; kotlin-inject resolves `ExportScheduler`.

**Verify:** CI verify → `instrumented` job passes (pass)

**Steps:**

- [ ] **Step 1: Write failing tests** using `WorkManagerTestInitHelper.initializeTestWorkManager(targetContext, Configuration.Builder().setExecutor(SynchronousExecutor()).build())` in `@Before`.
  - `debounceReplacesPendingWork`: call `scheduleDebounced()` twice; `val infos = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork(DEBOUNCE_WORK).get()`; assert `infos.count { it.state == WorkInfo.State.ENQUEUED } == 1`.
  - `dailyIsKeptNotDuplicated`: call `scheduleDaily()` twice; assert exactly one `ENQUEUED` info under `DAILY_WORK`, and its id equals the id after the first call.
- [ ] **Step 2:** (Red step skipped: no local toolchain.)
- [ ] **Step 3:** Implement the three classes per Interfaces, and add the `@Provides` binding in `HabitsApplicationComponent` following the existing `open fun ...` style.
- [ ] **Step 4:** Commit, then CI verify → pass.
- [ ] **Step 5: Commit** — `git commit -m "Add WorkManager worker and scheduler for auto CSV export"`

```json:metadata
{"files": ["uhabits-android/src/main/java/org/isoron/uhabits/export/ExportScheduler.kt", "uhabits-android/src/main/java/org/isoron/uhabits/export/AutoExportWorker.kt", "uhabits-android/src/main/java/org/isoron/uhabits/export/WorkManagerExportScheduler.kt", "uhabits-android/src/main/java/org/isoron/uhabits/inject/HabitsApplicationComponent.kt", "uhabits-android/src/androidTest/java/org/isoron/uhabits/export/WorkManagerExportSchedulerTest.kt"], "verifyCommand": "CI verify (see Global Constraints)", "acceptanceCriteria": ["two scheduleDebounced calls -> one ENQUEUED item under auto-csv-export", "two scheduleDaily calls -> one ENQUEUED item under auto-csv-export-daily, same id", "CI build succeeds with ExportScheduler injected"], "modelTier": "standard"}
```

---

### Task 4: Command listener and app wiring

**Goal:** Every finished command schedules the debounced export, and app start ensures the daily job exists.

**Files:**
- Create: `uhabits-android/src/main/java/org/isoron/uhabits/export/AutoExportListener.kt`
- Modify: `uhabits-android/src/main/java/org/isoron/uhabits/inject/HabitsApplicationComponent.kt` (add `abstract val autoExportListener: AutoExportListener`)
- Modify: `uhabits-android/src/main/java/org/isoron/uhabits/HabitsApplication.kt:78-95` (start listening and `scheduleDaily()` after `widgetUpdater`; stop in `onTerminate`)
- Test: `uhabits-android/src/test/java/org/isoron/uhabits/export/AutoExportListenerTest.kt`

**Interfaces:**
- `@AppScope @Inject class AutoExportListener(private val commandRunner: CommandRunner, private val scheduler: ExportScheduler) : CommandRunner.Listener` with `startListening()`, `stopListening()`, and `onCommandFinished(command) = scheduler.scheduleDebounced()`.

**Acceptance Criteria:**
- [ ] After `startListening()`, each `commandRunner.notifyListeners(cmd)` calls `scheduleDebounced()` once.
- [ ] After `stopListening()`, notifications don't call it.
- [ ] `HabitsApplication.onCreate` calls `autoExportListener.startListening()` and `exportScheduler.scheduleDaily()`.

**Verify:** CI verify → `build` job passes, with `AutoExportListenerTest` in its unit-test results

**Steps:**

- [ ] **Step 1: Write failing test** (plain JUnit4; `FakeScheduler : ExportScheduler` counting `debounced`/`daily` calls; `CommandRunner(CoroutineTaskRunner(UnconfinedTestDispatcher(), UnconfinedTestDispatcher()))`; `val cmd = object : Command { override fun run() {} }`):
  - `everyCommandReschedules`: start; notify 3×; `assertEquals(3, fake.debounced)`.
  - `stopsAfterStopListening`: start; stop; notify; `assertEquals(0, fake.debounced)`.
- [ ] **Step 2:** (Red step skipped: no local toolchain.)
- [ ] **Step 3:** Implement the listener; expose it on the component; wire into `HabitsApplication` (also add `abstract val exportScheduler: ExportScheduler` to the component for the `scheduleDaily()` call).
- [ ] **Step 4:** Commit, then CI verify → pass.
- [ ] **Step 5: Commit** — `git commit -m "Trigger debounced CSV export after every command"`

```json:metadata
{"files": ["uhabits-android/src/main/java/org/isoron/uhabits/export/AutoExportListener.kt", "uhabits-android/src/main/java/org/isoron/uhabits/inject/HabitsApplicationComponent.kt", "uhabits-android/src/main/java/org/isoron/uhabits/HabitsApplication.kt", "uhabits-android/src/test/java/org/isoron/uhabits/export/AutoExportListenerTest.kt"], "verifyCommand": "CI verify (see Global Constraints)", "acceptanceCriteria": ["each notified command calls scheduleDebounced once", "no calls after stopListening", "HabitsApplication.onCreate starts listener and calls scheduleDaily"], "modelTier": "mechanical"}
```

---

### Task 5: On-device check

**Goal:** The user confirms end-to-end behavior on their phone with the CI-built `.jfd` APK (controller hands over instructions; no agent runs this).

**Files:**
- none (manual; record results in the PR / handoff notes)

**Acceptance Criteria:**
- [ ] With a backup folder set in Settings, checking a habit and waiting ≥30 s produces `Loop Habits CSV.zip` in that folder (modification time updates).
- [ ] Checking 3 habits ~10 s apart produces one write, ≥30 s after the last tap (`adb logcat -s AutoCsvExporter WM-WorkerWrapper` shows one run).
- [ ] A Tasker-plugin or widget check with the app swiped away still produces the export.
- [ ] `adb shell dumpsys jobscheduler | grep -A3 org.isoron.uhabits` shows the daily job pending.
- [ ] No `Loop Habits CSV (1).zip` or `.tmp` files remain.

**Verify:** `adb logcat -d -s AutoCsvExporter` → shows a success line after each debounce window, no exceptions

**Steps:**

- [ ] **Step 1:** User installs the `loop-jfd-release` APK, imports a DB backup from the store app (Settings → Import), sets the backup folder in Settings.
- [ ] **Step 2:** Run through each acceptance criterion above, capturing `adb logcat` and `adb shell ls -l "<folder path>"` output.
- [ ] **Step 3:** User reports results; controller records them.

```json:metadata
{"files": [], "verifyCommand": "adb logcat -d -s AutoCsvExporter", "acceptanceCriteria": ["edit + 30s -> Loop Habits CSV.zip updated in backup folder", "burst of 3 edits -> exactly one export", "widget/Tasker edit with app swiped away still exports", "daily job visible in dumpsys jobscheduler", "no (1) or .tmp leftovers"], "modelTier": "standard"}
```
