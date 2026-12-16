# Architecture

This document describes the actual code. The current schema version is
owned by `DatabaseContract` (see [Schema](#schema)); this document stays
version-free.

## Layers

```
┌─────────────────────────────────────────────────────────────────────┐
│ Root components: MainActivity, SmsActivity, SettingsActivity,       │
│     ChangeCategoryActivity, SettingsFragment                       │
├─────────────────────────────────────────────────────────────────────┤
│ UI (ui/): adapters/holders, DiffUtil callbacks, SwipeUtil,          │
│     AddCategoryFragment, SettingsBackupController,                  │
│     SmsReviewCoordinator                                            │
├─────────────────────────────────────────────────────────────────────┤
│ ViewModel (vm/): CategoriesViewModel, SmsListViewModel,             │
│     SettingsViewModel; dispatch through AppExecutors                │
├─────────────────────────────────────────────────────────────────────┤
│ Domain/classify/training: domain/Suggestion (pure), classify/       │
│     pure engine, training/SmsTrainer                                │
├─────────────────────────────────────────────────────────────────────┤
│ Data seams: data/repository (SmsRepository, CategoryRepository),    │
│     data/provider (SmsProviderGateway, AndroidSmsProviderGateway)   │
├─────────────────────────────────────────────────────────────────────┤
│ Persistence/backup/mapping: data/db (AppDatabase, DatabaseHelper,   │
│     DatabaseContract, DAOs), data/backup (DatabaseBackup,           │
│     BackupCrypto, BackupRepository), data/mapping (mappers)         │
├─────────────────────────────────────────────────────────────────────┤
│ Android-free model/util: model/ records (Sms, Category, ConfigEntry),│
│     util/SmsFilter                                                  │
└─────────────────────────────────────────────────────────────────────┘
```

- **Root package** — manifest-bound entry points (`MainActivity`, `SmsActivity`,
  `SettingsActivity`, `ChangeCategoryActivity`) plus `SettingsFragment`.
  Activities observe `LiveData` and render lists with `ListAdapter` + `DiffUtil`
  callbacks; product flows are owned by [PRD](PRD.md).
- **ui/** — non-entry UI: adapters and holders, `DiffUtil` callbacks
  (`CategoryDiffCallback`, `SmsDiffCallback`), `SwipeUtil`, `AddCategoryFragment`,
  `SettingsBackupController` (Settings backup dialog/picker/disk orchestration),
  and `SmsReviewCoordinator` (review load/merge/generation-guard orchestration).
- **vm/** — `AndroidViewModel`s exposing `MutableLiveData`; they push disk work
  onto `AppExecutors.disk()` and post results back with `AppExecutors.main()`.
  `AppExecutors` also owns the separate `network()` executor used by the opt-in
  update check.
- **training/** — `SmsTrainer` owns Android `Context`/`SharedPreferences` training
  orchestration and the migration-only `LEGACY_THRESHOLD_KEY`.
- **domain/** — Android-free value types (`Suggestion`); **classify/** — pure-Java
  categorization engine, no Android dependencies (unit-testable without
  Robolectric).
- **data/** — persistence and external seams:
  - `data/db/` — static-style DAOs (`CategoryDao`, `SmsDao` facade with
    package-private `SmsDaoQueries`/`SmsDaoMutations`/`SmsDaoInbox`, `ConfigDao`)
    operating on `SQLiteDatabase` obtained from the `AppDatabase` singleton, which
    delegates to `DatabaseHelper`. `DatabaseContract` is the schema/validator/map
    vocabulary; the schema is unchanged (see [Schema](#schema)).
  - `data/backup/` — raw SQLite export/import (`DatabaseBackup`), encrypted
    container (`BackupCrypto`), and `BackupRepository` stream wrapper; backup
    files are read/written under `Context.getExternalFilesDir(null)` using
    `BACKUP_DB_PATH`
    (`app/src/main/java/in/rahulja/groupingmessages/data/backup/DatabaseBackup.java:BACKUP_DB_PATH`),
    and the swap contract is unchanged
    (`app/src/main/java/in/rahulja/groupingmessages/data/db/AppDatabase.java:get`).
  - `data/mapping/` — cursor/`ContentValues` mappers (`SmsMapper`,
    `CategoryMapper`, `ConfigEntryMapper`) using `DatabaseContract` constants.
  - `data/provider/` — read-only `SmsProviderGateway` port and
    `AndroidSmsProviderGateway` over `ExternalContentBridge` (inbox batches,
    contact names); no provider writes/deletes or watermark persistence.
  - `data/repository/` — `SmsRepository`/`CategoryRepository` interfaces and
    `*Impl` delegates consumed by ViewModels/coordinators. Repositories fetch
    `AppDatabase.get(context)` per operation through the static DAOs and never
    cache a `SQLiteDatabase` handle.
- **model/** — Android-free plain data records (`Sms`, `Category`, `ConfigEntry`)
  with no outgoing project dependencies.
- **util/** — `SmsFilter` search filter over `model.Sms` and contact names.

## Threading model

`AppExecutors` (vm/AppExecutors.java) provides:

- `disk(Runnable)` / `disk(Runnable, onError)` — a single-threaded executor
  serializing bulk/pipeline work (inbox sync, training, review scoring,
  backup/import). Serial execution means pipelined work never overlaps; do not
  add new database or provider work on the UI thread, and do not add new
  executors outside `AppExecutors`. The overload routes any failure (including
  a rejected submission) to the main-thread error callback, so callers
  guarantee completion in one place instead of spreading try/catch
  (app/src/main/java/in/rahulja/groupingmessages/vm/AppExecutors.java:disk).
- `main(Runnable)` — posts to the main-looper handler so ViewModels can call
  `setValue(...)` on `LiveData`.
- `network(Runnable)` — the separate single-thread executor used only by
  the opt-in update check.

Large ID selections are chunked below SQLite's bind-variable limit with a
900-variable cap (app/src/main/java/in/rahulja/groupingmessages/data/db/SmsDao.java:MAX_SQL_VARIABLES):
queries built from user selections (batch move/read/delete, retrain sets)
split their `IN (...)` lists into groups under the cap instead of
growing one statement without bound.

Flow example (`CategoriesViewModel.syncLatestSms`): disk thread reads inbox batches
through the provider gateway → trains with `SmsTrainer` → stores through the
repository/DAO → main thread updates LiveData → Activity re-renders via DiffUtil.

Database backup/export additionally serialize against all other access by holding
`synchronized (AppDatabase.class)` for the whole file swap; this swap contract
(`app/src/main/java/in/rahulja/groupingmessages/data/db/AppDatabase.java:get`) is
unchanged, and sequence rules are owned by [TD5](TD.md#td5-backup-and-restore).

## Training & classification pipeline

Everything below runs locally. Entry points:

1. **Import new inbox messages** — the read-only provider gateway
   (`data/provider/AndroidSmsProviderGateway` over `ExternalContentBridge`) fetches
   bounded inbox batches newer than the stored `lastSmsTime` config value;
   `CategoriesViewModel.syncLatestSms` hands each batch plus the *exemplar* set to
   `SmsTrainer.getTrainedListOfSms`, stores it through `SmsRepository`, and
   persists the watermark after the batches.
2. **Exemplars** — self-trained messages: stored SMS where `_id == similar_to` and
   `sim_score = 1.0` (created when the user moves a message into a category).
3. **Retrain propagation** — when a message is trained,
   `SmsTrainer.retrainExistingSms` re-scores every stored SMS against the new exemplar
   and moves those scoring at/above threshold (and better than their current score)
   into the same category.

### Preprocessing

`SmsTrainer.cleanString`: lowercase, digits collapsed to `'1'`, punctuation stripped
(single-pass char loop), WordNet-derived stop words removed. Cleaning applies to
`address + " "` + body unless a cleaned text already exists.

### Categorization engine (classify/)

1-nearest-exemplar scoring over the user's exemplar corpus:

- **Word model** — `TextVectorizer`: TF-IDF vectors over normalized tokens.
  `tf = count(term) / tokens`, `idf = ln((N+1)/(df+1))` where `N` = corpus size and
  `df` = number of exemplars containing the term. Similarity = cosine between query
  and exemplar vectors.
- **Character model** — `CharTrigramProfile`: counts of character trigrams over the
  normalized text padded with `_` at both ends; similarity = Dice coefficient
  `2·|A∩B| / (|A|+|B|)` using multiset intersection minima.
- **Hybrid blend** — `SmsCategorizer.Batch` precomputes per-exemplar TF-IDF vectors
  and trigram profiles once per pass, then scores each query:

  | Mode | Score |
  |---|---|
  | `balanced` (default) | `0.6 · wordCosine + 0.4 · charDice` |
  | `wordsOnly` | word cosine only |
  | `charactersOnly` | char Dice only |
  | `legacyLevenshtein` | whole-string simmetrics Levenshtein (historical pipeline semantics) |

  Mode selection comes from the `key_similarity_algorithm` preference via
  `resolveMode`: legacy stored values `levenshtein`/`jaroWinkler` map to
  `legacyLevenshtein`; unset or unknown values map to `balanced`.
  The simmetrics library is retained only for `legacyLevenshtein`.

### Threshold & fallback

- Per-mode threshold preferences (`key_similarity_score_balanced`,
  `key_similarity_score_wordsOnly`, `key_similarity_score_charactersOnly`,
  `key_similarity_score_legacyLevenshtein`) store a percent. The bare
  `key_similarity_score` is migration-only (legacy single threshold; see
  `SmsTrainer.migrateLegacyThreshold`), not a preference key. Default depends on mode:
  **25%** for balanced-family modes (hybrid scores live on a lower absolute scale than whole-string similarity) (app/src/main/java/in/rahulja/groupingmessages/classify/SmsCategorizer.java:defaultThresholdPercent), **80%** for `legacyLevenshtein` (the historical default) (app/src/main/java/in/rahulja/groupingmessages/classify/SmsCategorizer.java:defaultThresholdPercent).
- A new SMS takes its best-scoring exemplar's category if the score ≥ threshold;
  ties go to the first exemplar in pipeline order. Otherwise it falls back to the
  built-in **Unknown category (id 1)** with `similar_to = 0`, `sim_score = 0`.

## Schema

SQLite database managed by `DatabaseHelper` (singleton). Current schema
version: `DATABASE_VERSION = 4` (app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseContract.java:DATABASE_VERSION).
Per-version column sets (derived from the `CREATE_TABLE` history in
`DatabaseContract` and cross-checked by `MigrationTest` fixtures):

- **config** (unchanged in every version): `_id, name, value, created_at,
  updated_at` (app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseContract.java:Config).
- **category** (unchanged in every version): `_id, name, color, visibility,
  created_at, updated_at`
  (app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseContract.java:Category).
- **sms v1**: `_id, date, person, read, seen, subject, address, body,
  category_id, similar_to, similarity_score, created_at, updated_at`
  (app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseContract.java:Sms).
- **sms v2**: v1 plus `cleaned_sms, visibility, sender_type` (the three
  ALTERs) (app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseContract.java:CHANGES_V2_COLUMNS).
- **sms v3**: identical columns to v2 — v3 changed indexes only
  (app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseContract.java:KEY_ARRAY_V2).
- **sms v4**: v2/v3 plus `provider_id`, nullable, with a unique partial
  index; the upgrade rebuilds the table (dropping the historical
  self-referential `similar_to` constraint; `0` means no exemplar),
  repairs orphans, and recreates indexes and the update trigger
  (app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseContract.java:DATABASE_VERSION).

A backup validator requires the declared version's column set to match the
candidate's actual columns exactly; both missing and extra columns are
rejected with `IOException`
(app/src/main/java/in/rahulja/groupingmessages/data/backup/DatabaseBackup.java:validateBackupFile).

- **config** — key/value store (`name` unique, `value`); seeded with `lastSmsTime`.
- **category** — columns above; seeded with the white **Unknown**
  category, pinned at `_ID = 1` by verify-first plus `INSERT OR IGNORE`
  so an existing row is never overwritten
  (app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseHelper.java:ensureUnknownCategory).
  `_ID = 1` can never be deleted or hidden.
- **sms** — current columns per the v4 set above; `category_id` references
  category(`_ID`) with enforced foreign keys; `provider_id` unique-partial
  index makes repeated provider reads ignored.

> SQLite foreign-key enforcement is **ON** — `DatabaseHelper.onOpen` calls
> `setForeignKeyConstraintsEnabled(true)` after any upgrade, and the v4
> migration repairs orphan category and `similar_to` references before
> the indexes are recreated
> (app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseHelper.java:onOpen).

All three tables carry `created_at`/`updated_at` defaults plus `updated_at` triggers (recreate-then-assert on upgrade, `app/src/main/java/in/rahulja/groupingmessages/data/db/DatabaseHelper.java:ensureTriggers`).

Indexes (v3 + v4):

```sql
CREATE INDEX IF NOT EXISTS idx_sms_category   ON sms(category_id);
CREATE INDEX IF NOT EXISTS idx_sms_date       ON sms(date);
CREATE INDEX IF NOT EXISTS idx_sms_visibility ON sms(visibility);
CREATE UNIQUE INDEX IF NOT EXISTS idx_sms_provider_id
    ON sms(provider_id) WHERE provider_id IS NOT NULL;
```

These back the hot paths: per-category visible listings, `lastSmsTime` date scans,
and visibility-filtered count queries.

## Backup format

This section owns the backup format and swap/location facts. Other SSOT documents
link here instead of restating container details; sequence rules live in
[TD5](TD.md#td5-backup-and-restore).

`data/backup/DatabaseBackup` copies the raw SQLite database file — not SQL dumps.
Plaintext is the default export; a passphrase writes the encrypted
container from `data/backup/BackupCrypto` instead of plaintext SQLite.
`data/backup/BackupRepository` wraps the stream entry points (`exportTo`,
`exportEncryptedTo`, `importFrom`) for `ui/SettingsBackupController`.

Container facts (current writes are the v-next format):

- Magic `GMBK2` for new writes; legacy `GMBK1` is import-only
  (app/src/main/java/in/rahulja/groupingmessages/data/backup/BackupCrypto.java:MAGIC_V2).
- Header layout: magic, big-endian iteration count, an 8-byte big-endian
  total container length, a 16-byte salt, and a 12-byte GCM IV — the
  full header, length field included, is GCM additional authenticated
  data (app/src/main/java/in/rahulja/groupingmessages/data/backup/BackupCrypto.java:V2_HEADER_LENGTH).
- Length classification happens before any password check: a short
  stream is classified truncated, trailing bytes corrupt-length, both
  distinct from a wrong passphrase on a correctly sized container
  (app/src/main/java/in/rahulja/groupingmessages/data/backup/BackupCrypto.java:TruncatedBackupException).
- Key derivation is PBKDF2WithHmacSHA256 at 600000 iterations with
  per-file salt, AES-256-GCM with a 128-bit tag
  (app/src/main/java/in/rahulja/groupingmessages/data/backup/BackupCrypto.java:ITERATIONS).
- Legacy `GMBK1` has no length field; its failures keep the
  truncated-or-corrupt wording at the import layer.

Sequence and failure rules are owned by [TD5](TD.md#td5-backup-and-restore);
the swap/serialization contract remains in `data/db/AppDatabase.java:get`.

- The legacy fixed-path `exportDb`/`importDb` helpers remain in
  `getExternalFilesDir(null)` for backward compatibility and tests; the
  Settings UI no longer uses them.
- Both operations hold `synchronized (AppDatabase.class)` for the swap; an
  orphan sweep at startup removes leftovers
  (`data/backup/DatabaseBackup.java:sweepImportOrphans`).
- The passphrase is never stored. Restoring across schema versions relies on
  `SQLiteOpenHelper`'s upgrade path after import.

## ViewModel inventory

| ViewModel | LiveData exposed | Commands |
|---|---|---|
| `CategoriesViewModel` | categories list, unread/read counts per category, newly-added-SMS count, added-category name | `refresh`, `syncLatestSms`, `addCategory`, `deleteCategory` (guarded: Unknown id 1 never deleted), one-shot events consumed via `consume...()` |
| `SmsListViewModel` | sms list for the open category | `refresh(categoryId)`, `swipeDelete` (snapshot/delete via repository; self-trained rows hidden, untrained rows deleted by `data/db/SmsDaoMutations.java:deleteSmsByIds`), `markRead(ids)`, `moveToCategory(ids, targetId)` |
| `SettingsViewModel` | `VersionState` (`UP_TO_DATE`/`OUTDATED`/`ERROR`/`DISABLED`/`UNTRUSTED_URL`/`HTTP_ERROR`) | `checkLatestVersion()` — reads the opt-in preference, runs on the network executor, resolves the GitHub releases redirect without following it, accepts only the allowlisted HTTPS GitHub release URLs for this repository, normalizes a leading `v` (app/src/main/java/in/rahulja/groupingmessages/vm/SettingsViewModel.java:resolveRedirect) |

## Network surface

The only outbound request in the app is `SettingsViewModel.fetchLatestVersion()`:
an HTTP HEAD of `https://github.com/xRahul/GroupingMessages/releases/latest` with
redirects disabled, reading the `Location` header to compare versions. It runs only
when the user enables "Check for updates". The redirect hop must pass the
code allowlist (`ALLOWED_REDIRECT_HOST` and friends); anything else aborts
as untrusted, and HTTP status at or above 400 aborts as `HTTP_ERROR`
(app/src/main/java/in/rahulja/groupingmessages/vm/SettingsViewModel.java:ALLOWED_REDIRECT_HOST).
All SMS processing stays on-device.
