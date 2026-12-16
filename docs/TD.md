# Technical Design (TD)

This document is the technical source of truth. Product requirements live
in [PRD](PRD.md); layer/schema/backup-format detail is owned by
[ARCHITECTURE](ARCHITECTURE.md) and summarized, not restated, here.

## TD1 Architecture overview

Single-module Java Android app: Activities observe ViewModel `LiveData`;
ViewModels dispatch work through `AppExecutors`; DAOs own SQL against the
`AppDatabase` singleton; the `classify/` engine is pure Java. Layer map,
training pipeline, and ViewModel inventory:
[ARCHITECTURE](ARCHITECTURE.md#layers).

## TD2 Database and schema

Current schema version: `DATABASE_VERSION = 4` (DatabaseContract.java:DATABASE_VERSION). Full per-version column sets,
indexes, triggers, and the pinned Unknown seed are owned by
[ARCHITECTURE](ARCHITECTURE.md#schema). Migration and validation rules:

- Backup candidates are validated raw, read-only, against their declared
  `user_version` before any install; versions outside the supported range
  are rejected by name (`DatabaseBackup.java:validateBackupFile` in
  `data/backup/DatabaseBackup.java:validateBackupFile`).
- Triggers are recreated then asserted inside the upgrade transaction
  (`DatabaseHelper.java:ensureTriggers` in
  `app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseHelper.java:ensureTriggers`).
- Provider-id dedupe runs before the unique index, branched on column
  reality, merging trained rows
  (`DatabaseHelper.java:dedupeProviderIds` in
  `app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseHelper.java:dedupeProviderIds`).
- Foreign keys are enabled in `onOpen`
  (`DatabaseHelper.java:onOpen` in
  `app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseHelper.java:onOpen`).

## TD3 Ingest, sync, and threading

`ExternalContentBridge` reads the inbox provider outside DB transactions
and hands rows to the disk executor; provider/content-resolver reads never
run inside a transaction. The sync watermark advances only to the last
contiguously succeeded row, looping keyset batches ordered by date and id
until a short batch, bounded by the per-fetch cap `MAX_SMS_PER_SYNC = 500` (app/src/main/java/in/rahulja/groupingmessages/data/provider/ExternalContentBridge.java:MAX_SMS_PER_SYNC).
Null provider ids dedupe via a content-key existence check on
provider_id, date, address, and body.

Threading invariant: all database work runs on the single disk executor;
failures route to a main-thread error callback at the executor boundary so
callers guarantee completion (spinner hide lives in `finally` at the
ViewModel boundary)
(app/src/main/java/in/rahulja/groupingmessages/vm/AppExecutors.java:disk).
The final-tree dispatch inventory behind this invariant is recorded in
[Appendix A](#appendix-a-phase-0-baseline-records-absorbed).

## TD4 Classification and training

`SmsCategorizer` scores on-device; `TrainSms` applies corrections.
Similarity mode and threshold are per-mode preferences, not one shared
value: `key_similarity_algorithm` selects the mode, and the per-mode
threshold keys are `key_similarity_score_balanced`,
`key_similarity_score_wordsOnly`, `key_similarity_score_charactersOnly`,
and `key_similarity_score_legacyLevenshtein` — all four are `android:key`ed
in preferences
(app/src/main/res/xml/preferences.xml:key_similarity_score_wordsOnly).
The bare `key_similarity_score` is **migration-only** (the legacy single
threshold, read and removed by `TrainSms.migrateLegacyThreshold`); it is
not an `android:key` in preferences
(app/src/main/java/in/rahulja/groupingmessages/training/SmsTrainer.java:LEGACY_THRESHOLD_KEY).
A legacy single stored threshold migrates to the legacy-mode key only
before defaults dispatch. Review scoring is chunked: at most the chunk
size is scored per listener call, and the first chunk renders before the
remainder scores
(app/src/main/java/in/rahulja/groupingmessages/training/SmsTrainer.java:suggestCategoriesChunked).

## TD5 Backup and restore

Format detail (container layout, header fields, legacy compatibility) is
owned by [ARCHITECTURE](ARCHITECTURE.md#backup-format); this section owns
only the import/export sequence:

1. Counted copy of the selected document to a sibling temp
   (`.import.tmp`; plaintext scratch `.import.plain.tmp`), bounded against
   the live database size and free space snapshotted at copy start.
2. Header classification before any password use; a plaintext candidate
   must pass the SQLite header peek or abort pre-bulk.
3. Raw read-only validation of the candidate (TD2), then
   `wal_checkpoint(TRUNCATE)`; a busy or incomplete checkpoint aborts and
   leaves the live DB untouched.
4. Close, remove stale `-wal`/`-shm`, atomic rename of the sibling over
   the live file, success flag, reopen. Cleanup runs in `finally` and
   deletes both temps on `IOException` and `RuntimeException`
   (data/backup/DatabaseBackup.java:validateBackupFile).
5. Plaintext files additionally require the modal confirmation before the
   import sequence starts
   (app/src/main/java/in/rahulja/groupingmessages/SettingsFragment.java:requiresPlaintextImportConfirmation).
   Export defaults to creating a new document; overwrite needs explicit
   confirmation. The encrypted/plaintext choice persists across the
   system picker via saved state.

## TD6 CI/CD and workflows

All workflows in `.github/workflows/`:

- `ci.yml` — wrapper validation, lint, unit tests, coverage floor gate (see Verification), docs check, debug build. The Sonar scan step is gated on the
  `SONAR_TOKEN` secret being set (`.github/workflows/ci.yml:SONAR_TOKEN`).
- `instrumented.yml` — emulator matrix API 24 and API 36 (.github/workflows/instrumented.yml:api-level), API 24 leg pinned in
  TD8. Instrumented execution is CI-only; Gate L never claims it.
- `release.yml` — tag validation, tests, lint, two clean unsigned builds
  compared byte-for-byte, signing from `$RUNNER_TEMP`, signature and
  badging verification, GitHub release. Sole owner of the version
  formula implementation (`.github/workflows/release.yml:VERSION_CODE`).
- `store.yml` — Fastlane/F-Droid metadata and released-APK validation.
- `dependencies.yml` — dependency review on pull requests.
- `manual_debug.yml` — manual debug APK build, workflow artifact only.
- `codeql.yml` — CodeQL analysis (java-kotlin) on push, PR and weekly
  schedule; results to code scanning.
- `osv.yml` — OSV-Scanner dependency scan; report artifact. Advisory
  until lockfiles/baseline exist.
- `scorecard.yml` — OpenSSF Scorecard analysis (weekly + on push);
  SARIF to code scanning, results published to the Scorecard API.
- `gitleaks.yml` — secret scan of full git history (MIT binary, pinned
  version + sha256); red means a secret must be investigated.
- `master_debug_release.yml` — rolling debug APK prerelease on pushes to
  main/master and manual dispatch.

Debug APK decision: the debug APK is **not** a release asset. `dist/`
receives only the signed release APK and its checksum
(.github/workflows/release.yml:dist). Debug builds stay available via
`manual_debug.yml` and `master_debug_release.yml` above. Release
procedure and rollback: [RELEASING](RELEASING.md). Secrets are decoded
outside the checkout and deleted in an `if: always()` step.

## TD7 Versioning

Sole owner of the version formula (documentation side); the implementing
owner is `.github/workflows/release.yml:VERSION_CODE`:

`versionCode = X*10000 + Y*100 + Z` (.github/workflows/release.yml:VERSION_CODE)

`versionName` is the tag without its leading `v`.
Local defaults: versionName (build.gradle:versionName); versionCode (build.gradle:versionCode).
These exist only for developer builds. CI passes `-PversionCode` and
`-PversionName` to override them. No other SSOT document restates the
formula; they link here.

## TD8 Verification matrix

Gate L (local, never claims instrumented): unit tests, lint, debug build,
unsigned release build. Gate C (CI only): instrumented runs, external
signing, signature verification, checksums.

Pinned API 24 record (as configured in the workflow; unconfigured keys (.github/workflows/instrumented.yml:api-level)
take emulator-action defaults and are **not** pinned by this repo):
matrix API 24 and API 36, `arch: x86_64`, `disable-animations: true`, Java 21, timeout 40 min (.github/workflows/instrumented.yml:api-level).

Device performance record: chunk sweep {200,100,50,25,10,5,1} with p95
first-chunk latency ceiling 2000 ms — tighten or hold, never raise (app/src/androidTest/java/in/rahulja/groupingmessages/ReviewChunkBenchmarkTest.java:FIRST_CHUNK_CEILING_MS).
A chunk-size-1 breach escalates per the Task 9 paths instead of raising
the ceiling. Predictive-back, inset, and adaptive instrumented tests are
**records, not Gate L oracles**: compile-verified only, execution is
manual/CI (see test matrix below).

| Area | Test files |
|---|---|
| Ingest, sync, bridge | ExternalContentBridgeTest.java, CategoriesViewModelTest.java, MainActivityPermissionTest.java |
| Schema, migration, DAO | SchemaTest.java, MigrationTest.java, DaoTest.java, ModelLayerTest.java, RepositoryImportTest.java, SmsDaoPerformanceTest.java |
| Backup and restore | BackupCryptoTest.java, BackupRestoreTest.java, DatabaseBackupImportTest.java, ExportChoiceStateTest.java, ImportPlaintextConfirmationTest.java, BackupValidatorColumnsTest.java, SettingsBackupFlowTest.java, SettingsBackupControllerTest.java |
| Classification and training | SmsCategorizerTest.java, CategorizationParityTest.java, EngineCoreTest.java, TrainSmsThresholdTest.java, TrainSmsChunkedTest.java, PerformanceBenchmarkTest.java, SuggestionGoldenTest.java |
| Lists, swipe, undo | SmsListViewModelTest.java, SmsActivityPendingUndoTest.java, SmsActivityVisibleDeleteTest.java, SmsListArrayAdapterTest.java, DiffCallbackTest.java, SmsListItemHolderTest.java, SmsActivitySuggestionGenerationTest.java, SmsReviewCoordinatorTest.java |
| Settings, update check | SettingsViewModelTest.java, VersionCheckTest.java, PopupThemeDarkTest.java |
| Executors, misc unit | AppExecutorsTest.java, SmsFilterTest.java, SmsActivityExtraParseTest.java, ArchitectureBoundaryTest.java |
| Instrumented (CI/manual) | PlatformInsetsInstrumentedTest.java, ReviewChunkBenchmarkTest.java, SmsDaoPerformanceTest.java |

Docs verification: `scripts/check_docs.py` (links, anchored figures,
one-owner duplication, coverage diffs) plus its fixture tests in
`scripts/test_check_docs.py`, both wired into `ci.yml`.

Quality gates: unit line-coverage floor is 8% minimum (app/build.gradle:jacocoTestCoverageVerification), enforced in CI;
`ArchitectureBoundaryTest.java` scans main sources for executor, DAO,
repository, provider and SQL boundary rules.

## TD9 Deferred decisions

- **Room (N1)** deferred until recorded baselines justify migration.
  Entry criteria (any one, measured on a device or the instrumented
  leg, never from Robolectric query plans alone): a device query plan
  shows a full scan on a hot DAO path; the paged-refresh sort recorded
  in Task 9 dominates device timing after the composite-index option
  is weighed; the first-chunk latency ceiling in
  [TD8](#td8-verification-matrix) is breached on the instrumented leg;
  or schema evolution outgrows the hand-written validation and
  migration machinery in TD2. Recorded baseline status: no device
  first-chunk measurement exists yet (the Task 9 sweep is
  instrumented-CI/manual only), so this absence is itself the current
  record. Any eventual migration goes through the TD2 rules with a
  schema-version bump.
- **Paging / WorkManager / background sync (N2)** deferred; keyset paging
  in TD3/TD4 is the interim bound. No background-ingest promise (PRD
  non-goal). Entry criteria: for the Paging UI, device evidence that
  whole-list accumulation in `refreshList` or per-chunk whole-list
  filtering measurably hurts responsiveness at real inbox sizes; for
  WorkManager/background sync, a PRD change lifting the
  no-background-ingest non-goal, explicit opt-in, and acceptance of
  the Android 17 OTP delay recorded in [PLATFORM](PLATFORM.md) (no
  instant-categorization promise). Until then keyset pages and
  chunked scoring are the bound.
- **Toolchain patches** are recorded in
  [PLATFORM](PLATFORM.md#current-decision); bumps are sequential, one
  component per commit, with Gate L after each.
- **SQLCipher for the live DB** rejected by default; revisit trigger is a
  product requirement to protect data at rest on rooted devices.
  Rationale owned by [SECURITY](../SECURITY.md#at-rest-encryption-decision).
- **Sender rules** are a PRD non-goal, not a deferred design item.

## Appendix A Phase-0 baseline records (absorbed)

Baseline facts absorbed from the Phase-0 stub and later task records;
counts below are re-derived by formula on the final tree, not copied.

- Java sources: 34 files by formula `find app/src/main/java -name '*.java' | wc -l` (app/src/main/java/in/rahulja/groupingmessages/MainActivity.java:MainActivity).
- Static unit tests by formula `grep -rn '@Test' app/src/test | wc -l` = 317 occurrences (app/src/test/java/in/rahulja/groupingmessages/DaoTest.java:DaoTest). Executed counts are generated snapshots recorded in task reports, not pinned in checked docs.
- Unit test files by formula `find app/src/test -name '*.java' | wc -l` = 38 files (app/src/test/java/in/rahulja/groupingmessages/DaoTest.java:DaoTest). Instrumented test files by formula `find app/src/androidTest -name '*.java' | wc -l` = 3 files (app/src/androidTest/java/in/rahulja/groupingmessages/PlatformInsetsInstrumentedTest.java:PlatformInsetsInstrumentedTest). Files are enumerated in the TD8 matrix.
- Lint severities come from the generated lint report parsed at verification time; no lint count is pinned in checked docs (generated snapshot, recorded in task reports).
- Workflows: 7 files by formula `ls .github/workflows/*.yml | wc -l` (.github/workflows/ci.yml:name).
- Manifest activities: 4 by formula count of `<activity` in `app/src/main/AndroidManifest.xml` (app/src/main/AndroidManifest.xml:MainActivity).
- Dispatch inventory by formula `grep -rnE 'AppExecutors\.|ExecutorService|newSingleThreadExecutor|\.execute\(|\.submit\(' app/src/main/java | wc -l` = 52 lines (app/src/main/java/in/rahulja/groupingmessages/vm/AppExecutors.java:DISK_IO).
- Dispatch split by formula `grep -rnE 'AppExecutors\.(disk|main|network)\(' app/src/main/java | wc -l` = 47 lines: 16 call sites (disk), 30 call sites (main), 1 call sites (network) (app/src/main/java/in/rahulja/groupingmessages/vm/AppExecutors.java:DISK_IO).
- Definition lines: 5 lines inside `app/src/main/java/in/rahulja/groupingmessages/vm/AppExecutors.java` (the `ExecutorService`, `newSingleThreadExecutor`, and `.execute(` lines), so 47 + 5 = 52 (app/src/main/java/in/rahulja/groupingmessages/vm/AppExecutors.java:DISK_IO).
  The Task 1 classification at the baseline commit (disk-only DB access, zero main/direct DB sites) is preserved as the baseline fact; on the final tree there are still no `.submit(` sites and `.execute(` occurs only inside `AppExecutors` (app/src/main/java/in/rahulja/groupingmessages/vm/AppExecutors.java:DISK_IO).
- Endpoint record: opt-in `key_check_updates` (default false); HEAD to
  `R.string.latest_release_url` =
  `https://github.com/xRahul/GroupingMessages/releases/latest` with
  redirects not auto-followed and 5000 ms connect/read timeouts (app/src/main/java/in/rahulja/groupingmessages/vm/SettingsViewModel.java:CONNECT_TIMEOUT_MS).
- Allowlist record: initial endpoint must match
  `ALLOWED_UPDATE_ENDPOINT_PATH`; the single manual redirect hop must
  satisfy `ALLOWED_REDIRECT_SCHEME`, `ALLOWED_REDIRECT_HOST`, and
  `ALLOWED_REDIRECT_PATH_PREFIX` with no port, no user-info, a non-empty
  tag segment, and no dot segments (`isTrustedReleaseUrl` /
  `isAllowedUpdateEndpoint`), else the check aborts as untrusted
  (app/src/main/java/in/rahulja/groupingmessages/vm/SettingsViewModel.java:ALLOWED_REDIRECT_HOST).
  HTTP status at or above 400 now returns `VersionState.HTTP_ERROR`
  (app/src/main/java/in/rahulja/groupingmessages/vm/SettingsViewModel.java:HTTP_ERROR);
  previously declared and handled but never returned.
- API 24 pin: see TD8 (`.github/workflows/instrumented.yml:api-level`).
- Settings keys (13 keys by formula distinct `key_*` tokens under `app/src/main` (app/src/main/res/xml/preferences.xml:key_check_updates); 12 are `android:key`ed in preferences, and the bare `key_similarity_score` is migration-only, not `android:key`ed (app/src/main/java/in/rahulja/groupingmessages/training/SmsTrainer.java:LEGACY_THRESHOLD_KEY)):
  `key_version`, `key_developer`, `key_reset_model`,
  `key_reset_model_delete_cat`, `key_export_db`, `key_import_db`,
  `key_check_updates`, `key_similarity_algorithm`, `key_similarity_score`,
  `key_similarity_score_balanced`, `key_similarity_score_wordsOnly`,
  `key_similarity_score_charactersOnly`, `key_similarity_score_legacyLevenshtein`.
- Debug APK decision: see TD6. Popup theme, visible swipe equivalents,
  and the SQLCipher record are owned by TD8/TD9 and
  [SECURITY](../SECURITY.md); the plaintext-import gate is TD5 step 5.
