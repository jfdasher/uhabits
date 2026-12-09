# Auto CSV export (design)

## Intent
Keep an always-current copy of Loop's data as a single fixed-name file on the
phone, so Syncthing can carry it to the cloud where Claude or another process
reads it. The app maintains it on its own, with no manual export and no Tasker.

## Goals
- After any edit (from the app, a widget or the Tasker plugin), export the existing
  CSV zip once 30 s have passed with no further edits. Each new edit restarts the 30 s countdown.
- Export once a day after midnight, so scores (which decay over time) stay current
  on days with no edits.
- Write to one canonical file: `Loop Habits CSV.zip` (no date in the name).

## Non-goals
- No change to the CSV/zip format (reuse `HabitsCSVExporter` as-is).
- No Tasker intent, no new settings screen.
- No exact timing guarantee: a delay of seconds to minutes under Doze is fine.

## Anti-goals
- Syncthing must never pick up a half-written zip.
- An export must not be lost because the process died while the countdown was running.

## Approaches
- **A. Countdown in app memory (Handler/coroutine).** Simple, but widget and Tasker edits
  only wake the process briefly, so Android can shut the app down before the export runs. Rejected.
- **B. WorkManager unique work, chosen.** On every edit,
  `enqueueUniqueWork(name, REPLACE, OneTimeWorkRequest with 30 s initial delay)`.
  REPLACE is the restartable countdown, and the job survives process death and reboot.
  Cost: adds the `androidx.work` dependency.
- **C. Tasker-triggered export on a schedule.** Can't react to edits. Rejected by user.

## Decided
- Trigger: a `CommandRunner.Listener` (the same hook `WidgetUpdater` uses) schedules the job.
- Destination: the existing `publicBackupFolder` (SAF tree URI from Settings).
  If it isn't set, skip the export (log only).
- Write a temp file in that folder, then replace `Loop Habits CSV.zip` with it,
  so the swap never exposes a partial file.
- Daily refresh: a periodic WorkManager job (about every 24 h, aimed just after midnight) runs the same export.

## Left to the builder
- Where the listener is registered (application component vs `HabitsApplication`).
- Exact SAF replace sequence (createFile temp → delete old → renameDocument), with a
  fallback if the provider doesn't support rename.
- Tests: a unit test for the scheduling call and for the export to a temp dir. Manual check on device.

## Build and distribution (added 2026-12-09)
- No local Android toolchain. GitHub Actions on the fork `jfdasher/uhabits` builds,
  runs unit tests, runs targeted instrumented tests on an emulator, and publishes a
  signed release APK as a run artifact.
- Application ID `org.isoron.uhabits.jfd`, so the fork installs beside the store app.
  Data moves over via the app's own DB backup/import.
- Release signing key is generated once, kept outside the repo, and supplied to CI as secrets.
