# Technical Design (TD)

## Architecture

- Single-module Java Android app, XML views, `Activity` -> `ViewModel` -> DAO.
- `ExternalContentBridge` reads the SMS and contacts providers.
- `DatabaseHelper`/`AppDatabase` own one SQLite database; all callers use `AppDatabase.get`.
- `SmsDao`, `CategoryDao`, `ConfigDao` own SQL. User input is passed as selection args.
- `SmsCategorizer` performs on-device scoring; `TrainSms` applies corrections.
- `AppExecutors` provides one disk executor and a separate network executor.

## Database

- Schema version 4.
- `sms` has a category foreign key and a nullable `provider_id` with a unique partial
  index so repeated provider reads are ignored.
- Foreign keys are enabled in `onOpen`, after any upgrade. The v4 upgrade rebuilds the
  `sms` table, removes the historical self-referential `similar_to` constraint (the app
  uses `0` as "no exemplar"), copies all rows, repairs orphan categories and similar-to
  references, and recreates indexes and the update trigger.
- Migration v1 -> v4 and v2 -> v4 are covered by `MigrationTest`.

## Backup

- Export: checkpoint the WAL, close the live database under `synchronized
  (AppDatabase.class)`, stream the file to a user-selected SAF `OutputStream`.
  With a passphrase, write the versioned AES-256-GCM container from `BackupCrypto`.
- Import: copy to a scratch file; detect the `GMBK1` header, decrypt with the supplied
  passphrase when present, verify the SQLite header, `PRAGMA integrity_check`,
  `user_version <= DATABASE_VERSION`, and required tables, then close and atomically
  replace the live file.
- The legacy fixed-path export remains only for existing tests/backward compatibility.
- The backup is plaintext by default or encrypted when a passphrase is set. The
  passphrase is never stored; the UI warns before export.

## Network

- The update check is off by default (`key_check_updates`).
- When enabled, it runs on the network executor, uses HEAD with 5 s timeouts, follows no
  redirects itself, accepts only HTTPS GitHub release URLs for this repository, and
  normalizes a leading `v` before comparing versions.
- No other network calls exist.

## CI/CD

1. `ci.yml`: wrapper validation, lint, unit tests, debug build. The Sonar scan step
   (`ci.yml:70-75`, `Sonar Scan (gated on SONAR_TOKEN secret)`) runs only when the
   `SONAR_TOKEN` secret is set (`if: env.SONAR_TOKEN != ''`).
2. `instrumented.yml`: emulator matrix API 24 and 36.
3. `release.yml`: tag validation, tests, lint, reproducible unsigned builds, signing from
   `$RUNNER_TEMP`, APK verification, GitHub release.
4. `store.yml`: Fastlane/F-Droid metadata and released APK validation.
5. `dependencies.yml`: dependency review on pull requests.
6. `manual_debug.yml`: manual (`workflow_dispatch`) debug APK build, uploaded as a
   workflow artifact only.
7. `master_debug_release.yml`: rolling debug APK prerelease (`debug-latest`) on pushes
   to `main`/`master` and manual dispatch.

Secrets: `KEY_STORE_BASE64`, `KEY_STORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. The
keystore is decoded outside the checkout and deleted in an `if: always()` step.

## Versioning

`versionName` and `versionCode` come from the `vX.Y.Z` tag. Local defaults in
`build.gradle` are only for developer builds; CI passes `-PversionCode` and
`-PversionName`.

## Phase-0 baseline records (stub — absorb in Phase 6 restructure)

Baseline at HEAD `aca7af1` (Gate L: local unit tests, lint, and builds only; no
instrumented run claimed).

- Counts (de-conflated): `find app/src/main/java -name '*.java'` = 34 files (includes
  `db/BackupCrypto.java`). Executed unit tests from JUnit XML
  (`app/build/test-results/testDebugUnitTest/`): 18 suites, 120 tests, 0 failures,
  0 errors, 0 skipped. Static cross-check (labeled separately, not executed count):
  `grep -rn '@Test' app/src/test` = 120; `app/src/androidTest` = 2 (not run in Gate L).
  Lint (`lint-results-debug.xml`): 3 warnings, 0 errors
  (2x `AndroidGradlePluginVersion`, 1x `NewerVersionAvailable`).
  Release reproducibility: two clean unsigned `assembleRelease` builds byte-identical
  (`cmp` exit 0; SHA-256 in Task 1 report). `aapt2 dump badging` on the unsigned
  release: `in.rahulja.groupingmessages`, versionCode `10801`, versionName `1.8.1`,
  minSdk `24`, targetSdk `36`, no `application-debuggable`.
- Dispatch inventory summary (full artifact list in Task 1 report): whole-tree grep
  `AppExecutors\.|ExecutorService|newSingleThreadExecutor|\.execute\(|\.submit\(`
  over `app/src/main/java` = 52 lines = 47 `AppExecutors` call sites
  (`disk` 23, `main` 23, `network` 1) + 5 definition lines in `AppExecutors.java`.
  DB-touching classification: `disk` DB-touching 21, `disk` non-DB 2, `network`
  non-DB 1, `main` DB-touching 0, direct DB 0, other-executor DB 0. No `.submit(`
  sites; the only `.execute(` sites are the two in `AppExecutors.java`.
- Endpoint record: update check off by default (`key_check_updates`, default
  `false`). When enabled, `SettingsViewModel` runs on the network executor, opens
  `R.string.latest_release_url` = `https://github.com/xRahul/GroupingMessages/releases/latest`
  (`strings.xml:14`), sends HEAD with redirects not followed
  (`resolveRedirect`, `SettingsViewModel.java:110-120`; 5000 ms connect/read
  timeouts), reads the `Location` header, and accepts only
  `https://github.com/xRahul/GroupingMessages/releases/tag/...`
  (`isTrustedReleaseUrl`, `SettingsViewModel.java:126-136`).
- API 24 pin (from `.github/workflows/instrumented.yml` as configured): matrix
  `api-level: [24, 36]`; API 24 leg uses `reactivecircus/android-emulator-runner@v2`
  with `arch: x86_64`, `disable-animations: true`, script
  `./gradlew connectedDebugAndroidTest --stacktrace`, on `ubuntu-latest`
  (40 min timeout, Java 21 temurin). No system image, device profile, cores, or RAM
  are configured in the workflow (those `with:` keys are absent; action defaults
  apply and are not pinned in this repo).
- Settings keys (9 distinct, verified verbatim): `key_version`, `key_developer`,
  `key_reset_model`, `key_reset_model_delete_cat`, `key_export_db`, `key_import_db`
  (`SettingsFragment.java:31-36`), `key_check_updates`
  (`SettingsViewModel.java:30`), `key_similarity_algorithm`, `key_similarity_score`
  (read as literals in `TrainSms`; all 9 present as `android:key` in `preferences.xml`).
- Debug APK decision (controller ruling): the debug APK is removed from release
  assets; `release.yml` no longer builds/copies `app-debug.apk` into `dist/`.
  Debug channel remains `manual_debug.yml` and `master_debug_release.yml`.
- Task 10 records (stub — absorb in Phase 6 restructure):
  - Endpoint actual (unchanged): opt-in `key_check_updates` (default `false`);
    `SettingsViewModel.fetchLatestVersion` HEADs
    `R.string.latest_release_url` =
    `https://github.com/xRahul/GroupingMessages/releases/latest` with redirects
    not auto-followed, 5000 ms connect/read timeouts
    (`SettingsViewModel.java:resolveRedirect`).
  - Allowlist constants (`SettingsViewModel.java`): `ALLOWED_REDIRECT_SCHEME`
    = `https`, `ALLOWED_REDIRECT_HOST` = `github.com`,
    `ALLOWED_REDIRECT_PATH_PREFIX` = `/xRahul/GroupingMessages/releases/tag/`,
    `ALLOWED_UPDATE_ENDPOINT_PATH` =
    `/xRahul/GroupingMessages/releases/latest`. Enforcement: initial endpoint
    must pass `isAllowedUpdateEndpoint`; the single manual redirect hop in
    `resolveRedirect` must pass `isTrustedReleaseUrl` (scheme/host match, no
    port, no user-info, non-empty tag segment, no `.`/`..` path segments) or
    it throws `UntrustedRedirectException` → `VersionState.UNTRUSTED_URL`.
    HTTP status `>= 400` in `resolveRedirect` throws `HttpStatusException` →
    `VersionState.HTTP_ERROR` (Task 1 observation disposed: `HTTP_ERROR` is
    now returned; previously declared/handled but never returned).
  - Popup parent: `AppTheme.PopupOverlay` parent changed in
    `res/values/styles.xml` from `ThemeOverlay.MaterialComponents.Light` to
    `ThemeOverlay.MaterialComponents.Dark` (toolbar `app:popupTheme` in
    `res/layout/tool_bar.xml`), so the popup `colorSurface` resolves dark
    under the DayNight app theme (oracle: `PopupThemeDarkTest`).
  - Plaintext import: after file classification in
    `SettingsFragment.asyncImportDb(Uri)`, a plaintext file requires the
    modal from `SettingsFragment.plaintextImportWarningBuilder`
    (`setCancelable(false)`, explicit `R.string.import_plaintext_confirm`,
    gate `SettingsFragment.requiresPlaintextImportConfirmation`) before
    `asyncImportDb(uri, null)`; encrypted files keep the passphrase prompt.
  - Visible swipe equivalents (all delegate to the Task 6 M5 path
    `SmsListViewModel.swipeDelete`/`restorePendingUndo` via
    `SmsActivity.onSmsRemovedByUser`): overflow `action_sms_delete` (first
    visible row, top row as fallback before layout) and
    `action_sms_undo_delete` (visible only while `hasLiveUndo()`), in
    `res/menu/menu_sms.xml`; long-press `res/menu/menu_sms_row.xml`
    Delete/Undo/Select via `SmsActivity.showSmsRowMenu` (Select preserves
    the prior selection-mode entry). Undo overflow/row items hide when no
    snapshot lives.
  - SQLCipher decision: rejected by default for the live DB. Trigger to
    revisit: a product requirement to protect data at rest on rooted
    devices (currently an accepted risk, `SECURITY.md` Known limitations).
    Rationale: Android file-based encryption + app sandbox +
    `android:allowBackup="false"` protect the DB on a locked device;
    SQLCipher would change the DB file format, migration, backup/restore,
    and F-Droid reproducibility (see `docs/AUDIT-2026-11-20.md` at-rest
    decision). The passphrase-encrypted backup container
    (`db/BackupCrypto.java`) covers exported files; revisit only as its own
    migration project with a tested restore path.
  - Manual remainder: `PlatformInsetsInstrumentedTest` (androidTest) is
    compile-verified only; API 36 inset/predictive/adaptive execution,
    Accessibility Scanner, and TalkBack checks are manual-final / CI, never
    claimed by Gate L.
