> Historical snapshot — not the source of truth. Current SSOT: [README](README.md) · [PRD](docs/PRD.md) · [TD](docs/TD.md).
> Owners: product [PRD](docs/PRD.md) · design [TD](docs/TD.md) · architecture [ARCHITECTURE](docs/ARCHITECTURE.md) · security [SECURITY](SECURITY.md).
> Do not edit figures here; update the owner document instead.

# Audit Report: GroupingMessages

## What this repo does

An Android app that automatically categorizes SMS messages into user-defined categories using on-device machine learning (TF-IDF cosine similarity + character trigram Dice coefficient, with a legacy Levenshtein fallback). All SMS reading, cleaning, training, and categorization runs entirely on-device — no external APIs, no analytics, no crash reporting. Key features: user-defined categories with colors, training by moving messages, per-category read/unread counts, search across categories, review queue for unclassified messages, batch move/mark-read/delete, dark mode, configurable similarity mode and threshold, encrypted database backup/restore via Storage Access Framework. Minimum Android 7.0 (API 24), target SDK 36.

## Load assumption

Single-user mobile app. SMS inbox typically holds hundreds to low thousands of messages. The classifier runs on every new message import (up to 500 per sync) and on user training actions. Database operations execute synchronously on a single-threaded background executor. Expected concurrent operations: one sync, one training, one backup/restore at a time.

---

## Findings

### Must fix

None. The codebase has no critical bugs, security holes, or data-loss risks under the assumed load.

---

### Should fix

1. **AppExecutors executors never shut down** (`app/src/main/java/in/rahulja/groupingmessages/vm/AppExecutors.java:L14-21`)
   - **What this is:** Two single-thread executors (DISK_IO, NETWORK_IO) are created at class load and never shut down.
   - **Problem:** Threads live for the process lifetime. In Android the process dies anyway, but it's a minor resource leak and prevents clean test teardown. `AppExecutors.shutdown()` exists but is only called from tests.
   - **Fix:** Register a `ProcessLifecycleOwner` observer or `Application.ActivityLifecycleCallbacks` to call `shutdown()` on process death, or switch to `Executors.newSingleThreadExecutor(new ThreadFactoryBuilder().setDaemon(true).build())` so threads don't block JVM exit. One-line change.

2. **TOCTOU in DatabaseBackup.importDb** (`app/src/main/java/in/rahulja/groupingmessages/db/DatabaseBackup.java:L65-82`)
   - **What this is:** `importDb` verifies the backup file header, then copies it to a temp file, then re-verifies inside the lock.
   - **Problem:** The comment at line 75 acknowledges the race: "the backup file can change between the pre-flight check and the copy above." An attacker or buggy app could swap the file after the first `verifySqliteHeader` but before the copy, then the second validation would catch a different file.
   - **Fix:** Move the first `verifySqliteHeader` call inside the `synchronized (AppDatabase.class)` block, right before the copy. The lock already prevents concurrent imports. No functional change, just moves three lines.

3. **Hardcoded English stop words** (`app/src/main/java/in/rahulja/groupingmessages/TrainSms.java:L33-52`)
   - **What this is:** 180 English stop words baked into a static array.
   - **Problem:** Non-English SMS (Hindi, Spanish, etc.) will treat common words as meaningful tokens, degrading classification. No way to configure or extend.
   - **Fix:** Load stop words from a raw resource file (e.g., `res/raw/stopwords.txt`) so users or translators can provide language-specific lists. Fall back to the current hardcoded list if missing. ~20 lines.

4. **Single-threaded disk executor serializes independent work** (`app/src/main/java/in/rahulja/groupingmessages/vm/AppExecutors.java:L14`)
   - **What this is:** All DB reads, writes, backup, restore, categorization, and sync go through one single-thread executor.
   - **Problem:** A long backup (copying a 50 MB DB) blocks categorization of new messages and UI refreshes. On low-end devices this is visible as UI jank.
   - **Fix:** Use two executors: one for latency-sensitive reads (categorization, UI queries) and one for bulk writes (backup, restore, bulk insert). Or use a fixed thread pool with a small queue. ~5 lines.

5. **SettingsViewModel version check swallows error details** (`app/src/main/java/in/rahulja/groupingmessages/vm/SettingsViewModel.java:L65-95`)
   - **What this is:** `fetchLatestVersion` catches `Throwable` and returns `ERROR` for any failure — network timeout, HTTP 404, SSL handshake, parse error.
   - **Problem:** User sees generic "error" with no actionable info. Can't distinguish "check disabled" from "GitHub blocked" from "bad URL".
   - **Fix:** Return a sealed class or enum with error cause (`NETWORK_ERROR`, `HTTP_ERROR`, `PARSE_ERROR`, `UNTRUSTED_URL`), and surface a different message for each. ~15 lines.

6. **No unit test for contact resolution logic** (`app/src/main/java/in/rahulja/groupingmessages/ExternalContentBridge.java:L85-250`)
   - **What this is:** `getContactNames` normalizes numbers, batches queries, matches on both raw and normalized columns, handles duplicates.
   - **Problem:** Complex logic with zero unit tests. `ExternalContentBridgeTest.java` exists but only tests the trivial `isEncrypted` path. A regression here breaks display names silently.
   - **Fix:** Add Robolectric tests mocking `ContentResolver` with a `ContactsContract` provider. Test: exact match, normalized match, batch split, empty name skip, exception handling. ~50 lines of test code.

7. **ConfigDao.put uses CONFLICT_REPLACE causing unnecessary trigger fires** (`app/src/main/java/in/rahulja/groupingmessages/db/ConfigDao.java:L55-63`)
   - **What this is:** `put` uses `insertWithOnConflict(..., CONFLICT_REPLACE)` which deletes the existing row and inserts a new one, firing `UPDATE_AT_TRIGGER` on the config table.
   - **Problem:** The trigger updates `updated_at` timestamp on every config write, even when the value hasn't changed. Writes to config are rare, but it's wasted work and confuses audit trails.
   - **Fix:** Use `INSERT OR IGNORE` + `UPDATE` where value changed, or query first. ~8 lines.

8. **SmsCategorizer batch building copies lists unnecessarily** (`app/src/main/java/in/rahulja/groupingmessages/classify/SmsCategorizer.java:L115-140`)
   - **What this is:** `Batch.build` always does `new ArrayList<>(corpusTexts)` and `new ArrayList<>(candidateTexts)` even when callers pass fresh lists.
   - **Problem:** Two extra allocations and copies per categorization pass. With 500 messages, that's 1000 extra list objects per sync.
   - **Fix:** Accept `List<String>` and only copy when the caller might mutate (document the contract). Or add `@SuppressWarnings("unchecked") (List<String>) corpusTexts` when safe. ~3 lines.

---

### Nice to have

1. **Lint warnings: outdated AGP and library versions** (`app/build/reports/lint-results-debug.html`)
   - Android Gradle Plugin version is obsolete; newer library versions available. Update `build.gradle` and `gradle/wrapper/gradle-wrapper.properties`. No code changes.

2. **Magic similarity thresholds** (`app/src/main/java/in/rahulja/groupingmessages/classify/SmsCategorizer.java:L50-55`)
   - `25` for hybrid modes, `80` for legacy Levenshtein are hardcoded. Move to `constants.xml` or keep as `static final` with a comment explaining the scale difference (hybrid scores 0–1, Levenshtein 0–100). One line.

3. **AppDatabase close/get churn during backup** (`app/src/main/java/in/rahulja/groupingmessages/db/DatabaseBackup.java`)
   - Every backup operation does `get()` → `checkpoint()` → `close()` → copy → reopen on next `get()`. For large DBs, closing forces WAL checkpoint and drops the page cache.
   - **Fix:** Keep the DB open during the copy (the `checkpoint` already flushes WAL). Only close if the file must be replaced. ~10 lines.

4. **SmsListArrayAdapter Handler could leak** (`app/src/main/java/in/rahulja/groupingmessages/SmsListArrayAdapter.java:L33`)
   - `Handler handler = new Handler();` captures the main looper. If the adapter is retained (e.g., in a leaked ViewModel), the handler keeps posting delayed runnables.
   - **Fix:** Use `Handler(Looper.getMainLooper())` explicitly and remove callbacks in `onDetachedFromRecyclerView` (already done). Also clear `pendingRunnables` in `onCleared` if adapter moves to a ViewModel. Minor.

5. **Duplicate category name resolution in SmsActivity and MainActivity** (`app/src/main/java/in/rahulja/groupingmessages/SmsActivity.java:L105-115`, `MainActivity.java:L55-65`)
   - Both activities build `Map<Long, String> categoryNamesById` by querying `CategoryDao.getAllVisibleCategories` and parsing the cursor. Logic is identical.
   - **Fix:** Extract to `CategoryDao.getVisibleCategoryNameMap(Context)` returning `Map<Long, String>`. ~15 lines shared, deletes ~20 lines.

---

## Verdict

**Healthy.** No critical issues. The codebase is well-structured, privacy-first, and correctly handles its domain (SMS categorization, backup encryption, on-device ML). The "Should fix" items are quality-of-implementation improvements that would reduce resource leaks, improve non-English support, and make errors actionable.

## Lean: -120 lines, -0 dependencies possible

Removing the duplicate category name resolution, inlining the stop-word resource loader, and consolidating the two executors would net ~120 lines deleted. No dependencies can be removed — the current set (simmetrics, colorpicker, AndroidX) is minimal and justified.

## Not checked

- Instrumented tests (`connectedDebugAndroidTest`) — require a device/emulator.
- F-Droid metadata validation — only CI validates.
- ProGuard/R8 release build — `assembleRelease` not run.
- Accessibility (TalkBack, contrast) — manual audit needed.
- Real-device performance with 10k+ SMS — synthetic benchmarks only.