> Historical snapshot — not the source of truth. Current SSOT: [README](README.md) · [PRD](docs/PRD.md) · [TD](docs/TD.md).
> Owners: product [PRD](docs/PRD.md) · design [TD](docs/TD.md) · architecture [ARCHITECTURE](docs/ARCHITECTURE.md) · security [SECURITY](SECURITY.md).
> Do not edit figures here; update the owner document instead.

# Improvements backlog — GroupingMessages

Audit date: 2026-08-26 · App v1.6 (versionCode 16, DB schema v3) · Pure Java, single `app` module, View/XML UI.

This document turns a full audit of the app into a workable backlog. Four parallel audits covered product surface, architecture, build/deps/CI, and UI/tests. Every dependency version mentioned here was checked against Google Maven and Maven Central on the audit date (log in Appendix A). Every code reference points at real lines.

If you only pick three tickets this month: **GM-001**, **GM-002**, and **GM-016**. One unblocks Play submissions, one fixes a task that breaks under your own Gradle wrapper, one removes jank every user with a big inbox hits.

## How to read a ticket

| Field | Meaning |
|---|---|
| Type | Bug (broken behavior) · Task (mechanical change) · Chore (hygiene) · Story (needs design + code) · Spike (research, produces a decision not code) |
| Priority | P0 do now · P1 next · P2 scheduled · P3 when there's slack |
| Estimate | S under a day · M 1–3 days · L more than 3 days |
| Depends on / Blocks | Ordering constraints between ticket IDs |

Acceptance criteria are checkboxes. A ticket is done when every box checks out, tests stay green (`./gradlew lint testDebugUnitTest assembleDebug`), and instrumented tests pass where relevant.

## Epic map

| Epic | Tickets | Goal |
|---|---|---|
| A. Compliance & hotfixes | GM-001 … GM-003 | Unblock Play submissions, fix live breakage, make the README honest |
| B. Build & dependencies | GM-004 … GM-015 | Modern build setup, current libraries, reproducible builds |
| C. Architecture | GM-016 … GM-021 | Kill ANR risks, typed data layer, logic out of Activities |
| D. Bugs & hygiene | GM-022 … GM-028 | Real defects found during audit, then the small stuff |
| E. UI, theming & i18n | GM-029 … GM-036 | Dark mode groundwork, Material adoption, string debt |
| F. Testing | GM-037 … GM-040 | First UI tests, cover adapter and settings paths |
| G. CI & static analysis | GM-041 … GM-046 | Machines catch the bug classes humans missed |
| H. Product features | GM-047 … GM-059 | What the app should do that it doesn't yet |

---

# Epic A — Compliance & hotfixes

### GM-001 · Bump compileSdk/targetSdk to 36

| | |
|---|---|
| Type / Priority | Task / **P0** |
| Estimate | M (half a day of config, a day of behavior testing) |
| Depends on | Nothing. Everything else benefits |
| Why now | Google Play requires new apps and updates to target Android 16 (API 36) from **Aug 31, 2026**. Existing apps below target stop appearing to new users on newer devices |

**Problem.** The app targets SDK 35 (`build.gradle`, root `ext` block: `compileSdkVersion = 35`, `targetSdkVersion = 35`). Five days after the audit date, Play rejects any submission targeting below 36. Even for GitHub-release distribution, staying on the required level keeps F-Droid/Play options open and avoids a scramble later.

**Fix.**
1. In root `build.gradle`: set `compileSdkVersion = 36` and `targetSdkVersion = 36`.
2. Update the JDK/SDK docs mentions in `README.md` ("Target/compile SDK" line).
3. Run the app on an API 36 emulator and walk the main flows: permission grant, import, categorize, backup export/import, settings toggles.
4. Check the two behavior areas that changed around 15/16: edge-to-edge enforcement (the app uses CoordinatorLayout toolbars, so inspect insets) and predictive back (activities currently don't opt in, so default behavior applies).
5. No native code ships, so the 16 KB page-size rule doesn't apply.

**Acceptance criteria**
- [ ] Root `ext` block shows 36/36; `README.md` matches
- [ ] AGP 9.3.1 builds against API 36 without warnings about compileSdk (AGP 9.3 supports up to API 37, so no plugin bump needed)
- [ ] Manual smoke pass on API 24 emulator (minSdk floor) and API 36 emulator
- [ ] CI `ci.yml` and `instrumented.yml` still green

**Files:** `build.gradle`, `README.md`.

---

### GM-002 · Fix the broken `clean` task

| | |
|---|---|
| Type / Priority | Bug / **P0** |
| Estimate | S (minutes once confirmed) |
| Depends on | Nothing |

**Problem.** `build.gradle:28-30` declares:

```groovy
task clean(type: Delete) {
    delete rootProject.buildDir
}
```

Gradle removed the `Project.buildDir` accessor in 9.x. The project runs wrapper 9.7.1, so this task fails or behaves unpredictably. You can't reliably clean the workspace, which matters when switching branches mid-refactor.

**Fix.** Either replace with the layout API:

```groovy
tasks.register('clean', Delete) {
    delete rootProject.layout.buildDirectory
}
```

or delete the task outright; AGP already registers a working `clean`. Verify which one exists after the change with `./gradlew clean --console=plain` and confirm the exit code is 0.

**Acceptance criteria**
- [ ] `./gradlew clean` exits 0 on Gradle 9.7.1 and removes `app/build/`
- [ ] `./gradlew clean assembleDebug` runs end to end

**Files:** `build.gradle`.

---

### GM-003 · Make the README tell the truth about incoming SMS

| | |
|---|---|
| Type / Priority | Task / **P0** |
| Estimate | S |
| Depends on | Resolves differently depending on GM-047 timing |

**Problem.** `README.md:23` promises "Automatic categorization of incoming SMS". The codebase has no `BroadcastReceiver`, no `Service`, no `WorkManager` (verified repo-wide). Classification runs only when someone opens the app: `MainActivity.onPostResume()` (lines 275–283) triggers `syncLatestSms()`. Messages received while the app is closed sit uncategorized until the next launch. BASELINE.md's own emulator notes say the same thing.

**Fix.** Two acceptable outcomes:
- Ship GM-047 first and leave the README as-is, or
- Reword the feature bullet until GM-047 lands: "Categorizes SMS from your inbox whenever you open the app" plus a roadmap link.

Either way, also refresh the stale screenshots while touching the README (see GM-059).

**Acceptance criteria**
- [ ] README describes what ships in the current APK
- [ ] If GM-047 shipped, README links to how background classification works

**Files:** `README.md`.

---

# Epic B — Build & dependencies

Versions marked "verified" were resolved live from Maven metadata on 2026-08-26 (Appendix A). Three facts up front, because they save you work: AGP 9.3.1 is already the latest stable, Gradle 9.7.1 already exceeds the 9.5.0 minimum for AGP 9.3, and lifecycle 2.11.0 / preference 1.2.1 / Robolectric 4.16.1 / JUnit 4.13.2 are already current. Don't touch those.

### GM-004 · Delete the dead `fileTree(libs)` declaration

| | |
|---|---|
| Type / Priority | Chore / P2 |
| Estimate | S (one line) |
| Depends on | Nothing |

**Problem.** `app/build.gradle:73` declares `implementation fileTree(dir: 'libs', include: ['*.jar'])`. There is no `app/libs/` directory. The line does nothing except suggest local jars exist somewhere.

**Fix.** Delete line 73. Confirm `./gradlew app:dependencies --configuration debugRuntimeClasspath` resolves identically before and after (spot-check output diff).

**Acceptance criteria**
- [ ] Line gone, dependency tree unchanged, build green

**Files:** `app/build.gradle`.

---

### GM-005 · Turn off Jetifier

| | |
|---|---|
| Type / Priority | Chore / P1 |
| Estimate | S |
| Depends on | GM-007 recommended first (bump deps, then prove Jetifier is unnecessary) |

**Problem.** `gradle.properties:20` sets `android.enableJetifier=true`. Every dependency is AndroidX already; Jetifier rewrote nothing except build time on each build.

**Fix.** Set `android.enableJetifier=false` (or remove the line), run a full build and the test suites. If some transitive support-lib artifact surfaces, the failing dependency names itself in the log; handle that one specifically rather than re-enabling globally.

**Acceptance criteria**
- [ ] Property off, `assembleDebug`, `lint`, `testDebugUnitTest`, `connectedDebugAndroidTest` all green
- [ ] No support-library classes remain in the dependency graph (`./gradlew app:dependencies | grep -i "com.android.support"` returns nothing)

**Files:** `gradle.properties`.

---

### GM-006 · Move Java compatibility from 8 to 17

| | |
|---|---|
| Type / Priority | Story / P1 |
| Estimate | S–M |
| Depends on | Nothing; pairs well with GM-007 wave |

**Problem.** `app/build.gradle:52-55` pins `sourceCompatibility`/`targetCompatibility` to `VERSION_1_8` while CI compiles on JDK 21. The pin forces 14-year-old bytecode rules and blocks language features that cost nothing at runtime (D8 desugars them for older devices): switch expressions, text blocks, `var`, records.

**Fix.**
1. Change both values to `JavaVersion.VERSION_17`.
2. Adopt features opportunistically in touched code; no dedicated refactor pass. Good first candidates: the string-switch in `SmsCategorizer.resolveMode` becomes a switch expression with arrow cases.
3. Watch Robolectric: 4.16 supports Java 17 bytecode fine, but confirm the pinned `@Config(sdk={24})` suites run.

**Acceptance criteria**
- [ ] `compileOptions` shows VERSION_17 twice
- [ ] Unit + Robolectric suites green; instrumented matrix green
- [ ] At least one switch expression landed where a string-switch previously lived (proof the door is open)

**Files:** `app/build.gradle`, opportunistic call sites.

---

### GM-007 · Dependency refresh wave

| | |
|---|---|
| Type / Priority | Story / **P1** |
| Estimate | M (most bumps are mechanical; material and espresso need a look at behavior) |
| Depends on | Nothing. Do before GM-005 so Jetifier removal rides fresh deps |

Every row below was verified current-stable on 2026-08-26. Bump in one PR so Renovate and Sonar see a single change, but read the notes column first.

| Dependency | Current (`app/build.gradle`) | Target | Notes |
|---|---|---|---|
| androidx.appcompat:appcompat | 1.6.1 (line 75) | **1.8.0** | Minor behavioral risk; run main flows |
| com.google.android.material:material | 1.11.0 (line 77) | **1.14.0** | Required base for GM-031/GM-029 |
| androidx.recyclerview:recyclerview | 1.3.2 (line 79) | **1.4.0** | Drop-in |
| androidx.test.espresso:espresso-core | 3.5.1 (line 87) | **3.7.0** | Needed by GM-037 anyway |
| androidx.test:runner / :rules | 1.5.2 / 1.5.0 (lines 88–89) | **1.7.0 / 1.7.0** | Pair with espresso bump |
| androidx.test:core | absent | **add 1.7.0** (androidTestImplementation + testImplementation for Robolectric ActivityScenario use) | Unblocks GM-037 |
| org.apache.commons:commons-collections4 | 4.4 (line 85) | **4.5.0** | Drop-in |
| com.github.QuadFlask:colorpicker | 0.0.13 (line 83, JitPack) | evaluate separately | Upstream dormant; track replacement idea in GM-031 scope or a future ticket |
| sonarqube-gradle-plugin | 7.4.0.8496 (root line 11) | check latest at execution time | Moves home in GM-010 anyway |

Keep as-is: lifecycle 2.11.0, preference 1.2.1, robolectric 4.16.1, junit 4.13.2, simmetrics-core 4.1.1 (frozen upstream, stable, used only by the legacy Levenshtein path).

**Acceptance criteria**
- [ ] All rows applied or explicitly deferred with a reason in the PR description
- [ ] `lint`, `testDebugUnitTest`, `connectedDebugAndroidTest` green
- [ ] Manual pass over category grid, message list, search, swipe-delete, add/edit category color picker, backup export/import

**Files:** `app/build.gradle`, `build.gradle`.

---

### GM-008 · Mockito 4 → 5 migration

| | |
|---|---|
| Type / Priority | Story / P1 |
| Estimate | S–M (depends on how much `mockito-inline` behavior tests lean on) |
| Depends on | Can ride GM-007's PR or follow it |

**Problem.** Tests pin `org.mockito:mockito-core:4.11.0` plus `mockito-inline:4.11.0` (`app/build.gradle:91-92`). Mockito 5 made the inline mockmaker the default and retired the separate `mockito-inline` artifact. Staying on 4 means missing five years of fixes and fighting Renovate forever.

**Fix.**
1. Replace both artifacts with `org.mockito:mockito-core:5.18.0`.
2. Delete the `mockito-inline` line entirely.
3. Run the full unit suite. Expect possible friction in `ExternalContentBridgeTest` (it mocks static/final surfaces); Mockito 5 handles final-class mocking natively, static mocking moves to `mockito-inline`'s successor API `Mockito.mockStatic` (already in core).
4. If any test relied on 4.x lenient stubbing defaults, fix the test, don't suppress globally.

**Acceptance criteria**
- [ ] Only `mockito-core:5.18.0` remains under `testImplementation`
- [ ] Zero skipped/ignored tests added during migration
- [ ] Suite count unchanged or higher

**Files:** `app/build.gradle`, affected test classes.

---

### GM-009 · Introduce a version catalog

| | |
|---|---|
| Type / Priority | Story / P1 |
| Estimate | S–M |
| Depends on | Best after GM-007/GM-008 settle versions; before GM-010 |

**Problem.** Versions live in three places: the root `ext` block (`jUnitVersion`, SDK levels), the legacy classpath line for AGP, and raw string literals in `app/build.gradle`. Renovate edits literals fine, but humans get no single place to see or align anything, and nothing stops appcompat drifting from the material version that depends on it.

**Fix.**
1. Create `gradle/libs.versions.toml` with `[versions]`, `[libraries]`, `[plugins]` sections covering every dependency including test ones.
2. Reference entries from `app/build.gradle` (`implementation libs.androidx.appcompat` style).
3. Keep SDK levels and applicationId in the root `ext` block or move them into `[versions]` too; pick one home.
4. Verify Renovate picks catalog entries (its gradle manager reads TOML catalogs natively; check the next Renovate PR diffs the toml).

**Acceptance criteria**
- [ ] Zero version string literals left in module build files (except `-PversionCode` overrides documented at line 13)
- [ ] `./gradlew build` green; Renovate dry-run or next scheduled run touches the toml

**Files:** `gradle/libs.versions.toml` (new), `app/build.gradle`, `build.gradle`.

---

### GM-010 · Plugins DSL at the root, retire the buildscript block

| | |
|---|---|
| Type / Priority | Story / P1 |
| Estimate | M |
| Depends on | GM-009 (catalog defines plugin versions) |

**Problem.** Root `build.gradle:2-18` uses the legacy pattern: a `buildscript { repositories ... dependencies { classpath ... } }` block plus an `apply plugin: 'org.sonarqube'` line. This predates the plugins DSL by years. It also forces the odd repository-mix comment at lines 6-7, needed because Sonar resolves from the plugin portal rather than google/mavenCentral.

**Fix.**
1. Add `pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }` to `settings.gradle`.
2. Declare plugins at the root: `id 'com.android.application' version '<agp>' apply false` and the sonarqube plugin the same way.
3. Apply sonar in the root with the plugins DSL; delete the buildscript block and the `apply plugin:` line.

**Acceptance criteria**
- [ ] No `buildscript` block remains at the root
- [ ] `./gradlew sonar` (with SONAR_TOKEN present in CI) still publishes; verify one scan lands on SonarCloud after merging

**Files:** `settings.gradle`, `build.gradle`.

---

### GM-011 · Repositories belong in settings.gradle

| | |
|---|---|
| Type / Priority | Chore / P1 |
| Estimate | S |
| Depends on | GM-010 (same files) |

**Problem.** `build.gradle:20-26` configures repositories through `allprojects {}`, a pattern Gradle deprecates. Subprojects can silently inject their own repositories, which breaks build reproducibility guarantees.

**Fix.** In `settings.gradle` add:

```groovy
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url 'https://jitpack.io' }   // colorpicker, simmetrics
    }
}
```

Delete the `allprojects` block. The FAIL_ON_PROJECT_REPOS mode makes any future rogue `repositories {}` declaration fail the build loudly instead of quietly diverging.

**Acceptance criteria**
- [ ] `allprojects` block deleted; resolution works for google/mavenCentral/JitPack artifacts
- [ ] Deliberately adding a module-level repository fails the build (test once, revert)

**Files:** `settings.gradle`, `build.gradle`.

---

### GM-012 · Gradle performance properties

| | |
|---|---|
| Type / Priority | Chore / P2 |
| Estimate | S + a validation cycle |
| Depends on | GM-010 (verify Sonar plugin tolerates configuration cache before enabling it) |

**Problem.** `gradle.properties` carries commented-out `org.gradle.parallel=true` (line 13) and sets neither build cache nor configuration cache. For a one-module project parallel barely matters, but caching shaves repeated CI time meaningfully, especially the emulator-less jobs.

**Fix.** Add to `gradle.properties`:

```properties
org.gradle.parallel=true
org.gradle.caching=true
org.gradle.configuration-cache=true
```

Enable the configuration cache last and separately. If the Sonar task or another plugin breaks under it, record the failure and ship the first two flags alone; revisit when the plugin catches up.

**Acceptance criteria**
- [ ] Flags present; `--configuration-cache` build succeeds (or flag consciously deferred with a note)
- [ ] CI wall-clock time for `ci.yml` measured before/after and recorded in the PR

**Files:** `gradle.properties`.

---

### GM-013 · Dependency locking + Renovate lock-file maintenance

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | GM-009 (catalog), GM-011 (clean repository story) |

**Problem.** Builds resolve floating transitive graphs. Two builds a month apart can differ without any commit changing. Renovate (`renovate.json`) extends only `config:recommended`, so nothing maintains lock state either.

**Fix.**
1. Call `activationDependencyLocking` equivalents per configuration in `app/build.gradle` (Groovy: `configurations.all { ... }` or per-configuration `activateDependencyLocking()`).
2. Commit generated `gradle.lockfile`.
3. Add `"lockFileMaintenance": { "enabled": true }` to `renovate.json`.
4. CI: run with `--dependency-locking-mode strict` so drift fails instead of resolving.

**Acceptance criteria**
- [ ] Lockfile committed and CI runs strict mode
- [ ] Deleting the lockfile and rebuilding reproduces it byte-identically (proves the lock covers everything)

**Files:** `app/build.gradle`, `gradle.lockfile` (new), `renovate.json`, `.github/workflows/ci.yml`.

---

### GM-014 · Fail fast on missing release signing credentials

| | |
|---|---|
| Type / Priority | Chore / P2 |
| Estimate | S |
| Depends on | Nothing |

**Problem.** `signingConfigs.release` (`app/build.gradle:22-29`) reads four env vars with `System.getenv(...) ?: "keystore.jks"` fallbacks. Locally, `assembleRelease` without env vars produces null passwords and dies deep inside the build with a cryptic error. CI's `release.yml` sets them, but anyone following the README hits the trap cold.

**Fix.** Guard the config:

```groovy
def storeFileEnv = System.getenv("STORE_FILE")
if (storeFileEnv != null) {
    // configure signingConfig as today
} else {
    // leave release unsigned with a printed notice
}
```

so local `assembleRelease` either signs correctly or says exactly which env vars it needs.

**Acceptance criteria**
- [ ] Without env vars: clear message naming STORE_FILE/KEY_STORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD, build doesn't half-fail
- [ ] With env vars: signed APK identical to current behavior
- [ ] `release.yml` unaffected

**Files:** `app/build.gradle`.

---

### GM-015 · Prune stale ProGuard rules

| | |
|---|---|
| Type / Priority | Chore / P2 |
| Estimate | S–M (needs device verification beyond a green build) |
| Depends on | GM-007 (rules must match the *new* transitive Guava) |

**Problem.** `app/proguard-guava.pro` carries keep rules written for Guava 18/19-era internals; Guava arrives transitively through simmetrics years later. Dead rules bloat the release APK and hide real shrink errors behind blanket keeps. `proguard-rules.pro` also holds commented support-library keeps from pre-AndroidX days.

**Fix.**
1. Diff R8 outputs: build release with and without each rule group, compare mapping.txt and APK contents.
2. Drop rules that change nothing. For ones that matter, tighten them to the actual package/class prefix needed.
3. Re-run the release APK through the manual flow: categorize, train, retrain, backup, restore, version check. Shrink bugs show up at runtime, not at build time.

**Acceptance criteria**
- [ ] Both proguard files contain zero rules targeting removed library generations
- [ ] Release APK installs and passes the manual flow on a real device or API 24 emulator
- [ ] APK size recorded before/after (expect equal or smaller)

**Files:** `app/proguard-guava.pro`, `app/proguard-rules.pro`.

---

# Epic C — Architecture

Current shape in one paragraph: the MVVM skeleton is real and decent (Activities observe ViewModels, LiveData flows through DiffUtil ListAdapters, a hand-rolled `AppExecutors` moves disk work off-main). What breaks the pattern: DAOs are static utility classes taking a `Context`, called directly from Fragments, Activities, even RecyclerView ViewHolders; the entire training pipeline runs inside `SmsActivity`; and most DAO methods speak `Map<String,String>` instead of the typed models that exist one package over. These tickets peel that apart in dependency order.

### GM-016 · Eliminate the four main-thread database calls

| | |
|---|---|
| Type / Priority | Bug (performance class) / **P1** |
| Estimate | S |
| Depends on | Nothing. Highest user-visible payoff per hour in this whole document |

**Problem.** Four call sites run SQLite synchronously on the UI thread while every other path in the app goes through `AppExecutors.disk`:

1. `MainActivity.java:315` — `CategoryDao.updateCategory(this, ...)` fires when confirming the category edit dialog. On a large inbox this stutters the exact moment the user expects a snappy dismiss.
2. `ChangeCategoryActivity.java:37` — full category-table query inside `onCreate` before first frame.
3. `SmsListItemHolder.java:109` — `SmsDao.setSmsAsRead` on every message tap.
4. `CategoryListItemHolder.java:119` — bulk mark-all-read UPDATE from the long-press menu; this one scans every SMS row of a category.

Each is an ANR/jank incident waiting for a slow disk or a 10k-message database.

**Fix.** Route each through the existing `AppExecutors.disk.execute(...)` + post-to-main pattern the ViewModels already use. For sites 1 and 4, move the operation into `CategoriesViewModel` so the LiveData refresh happens automatically instead of callers poking adapters afterward. Site 3 needs care: the tap handler currently also flips UI state immediately; keep optimistic UI, persist async.

**Acceptance criteria**
- [ ] `grep -rn "Dao\.\(update\|set\|delete\|query\)" app/src/main/java` shows no direct DAO invocation from Activities/Fragments/Holders outside ViewModel-mediated paths (list exceptions in PR if any remain deliberately)
- [ ] StrictMode (`ThreadPolicy` detectDiskReads/Writes penaltyLog) enabled in debug build logs zero violations while tapping through category edit, mark-read, mark-all-read
- [ ] All existing tests green

**Files:** `MainActivity.java`, `ChangeCategoryActivity.java`, `SmsListItemHolder.java`, `CategoryListItemHolder.java`, `vm/CategoriesViewModel.java`.

---

### GM-017 · Replace the Map<String,String> DAO layer with typed models

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | L |
| Depends on | GM-016 lands first (fewer moving call sites). Blocks GM-021 and simplifies GM-020 |

**Problem.** Typed model classes exist (`model/Sms.java`, `model/Category.java`, `model/ConfigEntry.java`) but most DAO methods return raw maps: `SmsDao.queryMaps:428`, `CategoryDao.queryMaps:199`, `ExternalContentBridge.getLatestSmsFromInbox:26`. The classifier then trains and scores over map rows (`TrainSms.java`). Consequences compound: `SmsDao.contentValuesFromMap:549-606` throws `NumberFormatException`/NPE on any absent key; `Long.parseLong(ConfigDao.getValue(...))` at `SmsDao.java:110` and `ExternalContentBridge.java:28` NPEs if a restored/imported database lacks the `lastSmsTime` config row (fresh installs guarantee it, imports don't). Every reader pays a parse tax and the compiler can help with none of it.

**Fix.**
1. Convert `getVisibleByCategory` (lines 82–105) is the proof this works: it already maps cursors into typed `Sms`. Extend that pattern to `getAll`, `getSelfTrained`, `queryMaps` consumers, and `CategoryDao.getAllVisibleCategories`.
2. `TrainSms` switches from map rows to typed objects; delete `contentValuesFromMap` once nothing calls it.
3. Guard the `lastSmsTime` path: `ConfigDao.getValue` returns null-safe Optional-or-default semantics so imported databases can't crash ingest.
4. `ParityTest` and `EngineCoreTest` are the safety net; they must pass untouched (adjust construction inputs, not assertions).

**Acceptance criteria**
- [ ] No production method returns `List<Map<String, String>>`
- [ ] Import of a database missing the `lastSmsTime` row completes without crash (add a regression test for exactly this)
- [ ] `contentValuesFromMap` deleted or reduced to a single typed overload
- [ ] Full unit suite green with classifier parity intact

**Files:** `db/SmsDao.java`, `db/CategoryDao.java`, `db/ConfigDao.java`, `ExternalContentBridge.java`, `TrainSms.java`, `vm/*`, tests.

---

### GM-018 · Introduce a repository; get business pipelines out of Activities

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | GM-016 (same call sites), natural sequence after GM-017 starts |

**Problem.** Three smells point at one missing layer:
- `SmsActivity.asyncRetrainAllSms()` (lines 309–365) orchestrates fetch → score → store → notify inside the Activity. Nobody else can trigger retraining, and the Activity owns business rules.
- `CategoryListItemHolder` casts its context and calls `((MainActivity) context).onPostResume()` (lines 120, 135) purely to force a refresh. A view holder driving an Activity lifecycle method is the loudest symptom of missing observation.
- DAOs take `Context` parameters everywhere, coupling storage to Android framework classes.

**Fix.**
1. Create `data/SmsRepository` and `data/CategoryRepository` wrapping the DAOs, constructed with application context, exposing suspend-free executor-backed methods returning LiveData where lists flow to UI.
2. Port `asyncRetrainAllSms` into `TrainingRepository.retrain(smsId, categoryId)`.
3. Holders stop touching DAOs and Activities; they call repository methods through their bound ViewModel, and UI updates ride existing LiveData. Delete the `onPostResume()` cast calls.
4. `ChangeCategoryActivity` reads categories through a ViewModel instead of a direct query (this also finishes GM-016 site 2 properly).

**Acceptance criteria**
- [ ] No `instanceof MainActivity` or context-cast anywhere under `app/src/main/java/in/rahulja/groupingmessages/` holders/adapters
- [ ] Retraining reachable from non-UI code (unit test exercises `TrainingRepository.retrain` directly)
- [ ] App behavior indistinguishable: edit/retrain/mark-read flows produce identical DB states before vs after (covered by DaoTest extensions you add)

**Files:** new `data/` package, `SmsActivity.java`, `CategoryListItemHolder.java`, `SmsListItemHolder.java`, `ChangeCategoryActivity.java`, `vm/*`.

---

### GM-019 · Migrate to the Activity Result API

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | S–M |
| Depends on | Nothing; pairs with GM-036 which replaces the picker's ListView |

**Problem.** Category-changing uses the deprecated `startActivityForResult`/`onActivityResult` pair: launch site `SmsListItemHolder.java:107` hardcodes the bare literal `111`, declared properly as `CHANGE_CATEGORY_REQUEST_CODE = 111` at `SmsActivity.java:41` but never referenced from the launcher. Worse, the result comes back through `ChangeCategoryActivity.returnResult()` (lines 71–88), which reads the *rendered text of a hidden TextView* in the picked row and sends that string back as the category ID. Parsing user-visible rendering as data is fragile by design.

**Fix.**
1. Register an `ActivityResultLauncher<Intent>` in `SmsActivity` via the `activity-ktx`/`activity-result` contract APIs available in the current androidx stack.
2. `ChangeCategoryActivity` returns the actual selected ID via intent extras built from its model object, never from view text.
3. Delete the `111` literal and constant pair; the launcher registration replaces request codes conceptually.
4. Runtime permissions in `MainActivity.checkAndGetPermissions` (lines 173–221) migrate to `ActivityResultContracts.RequestMultiplePermissions` in the same pass; it's the same deprecated mechanism.

**Acceptance criteria**
- [ ] Zero `startActivityForResult`/`onActivityResult` occurrences in the codebase
- [ ] Result contract carries a long ID; deleting the TextView from the picker layout changes nothing functionally
- [ ] Permission flow works on API 24 and API 36 emulators

**Files:** `SmsActivity.java`, `SmsListItemHolder.java`, `ChangeCategoryActivity.java`, `MainActivity.java`.

---

### GM-020 · Classifier hardening bundle

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | None strictly; easier after GM-017 types land |

The classify package is the strongest code in the repo: pure Java, deterministic, well-javadoc'd, heavily tested. These are precision issues found by reading it closely.

**Problem & fix, item by item:**

1. **Tie-break inconsistency.** Ingest path uses strict greater-than (`TrainSms.getTrainedListOfSms:91`: `tempSimScore > highestSimScore`) while retrain propagation uses `>=` (`retrainExistingSms:235`). Equal-scoring categories therefore win differently depending on whether the message arrived naturally or got corrected. Pick one policy (strict `>`, keeping first-defined category stable) and extract it into a single comparator both paths share.
2. **Self-scoring.** `retrainExistingSms` scores the corrected message against a corpus that includes itself (`TrainSms.java:211`). Self-similarity ≈ 1.0 always dominates, distorting propagation. Exclude the row being trained from candidates.
3. **Preference-key duplication.** `"key_similarity_algorithm"` and `"key_similarity_score"` appear as bare literals at `TrainSms.java:54-55` and again at `217-218`, disconnected from whatever constants `SettingsFragment` uses. Hoist into one constants class referenced by both.
4. **Scoring seam.** Mode dispatch is a switch on strings inside `Batch.scores` (`SmsCategorizer.java:152-163`) with weights hardcoded (`WORD_WEIGHT_BALANCED = 0.6`). Extract a `ScoringStrategy` interface (methods: `score(exemplarFeatures, candidateFeatures) -> double`) so balanced/words/chars/legacy become strategies and a future embedding scorer plugs in without touching orchestration.
5. **Normalization split-brain.** `TrainSms.cleanString` and `TextVectorizer.normalize` both normalize text with different punctuation rules; parity tests paper over the difference. Document why two exist or unify onto one with a mode flag.
6. **Stopword array hygiene.** `stopWordsofwordnet` (`TrainSms.java:19-38`) contains duplicates ("the", "in", "an", "is") and a misleading name for generic English stopwords. Dedupe, rename to `ENGLISH_STOPWORDS`, make it `private static final`.

**Acceptance criteria**
- [ ] Single tie-break policy, tested by a new case asserting equal-score determinism across ingest and retrain paths
- [ ] Retrain candidate corpus excludes the trained row; new test proves a self-exemplar can't dominate
- [ ] Pref keys defined exactly once; grep finds no bare literals in TrainSms
- [ ] `ScoringStrategy` extracted; all four modes still pass `SmsCategorizerTest` and `CategorizationParityTest` unchanged
- [ ] Stopword list deduped (assert uniqueness in test)

**Files:** `TrainSms.java`, `classify/SmsCategorizer.java`, `classify/TextVectorizer.java`, new constants location, tests.

---

### GM-021 · Room + Paging 3 evaluation spike

| | |
|---|---|
| Type / Priority | Spike / P3 |
| Estimate | M |
| Depends on | GM-017 (typed models), GM-018 (repository) — evaluating on top of anything else measures the wrong thing |

**Problem.** Raw `SQLiteOpenHelper` with hand-parsed cursors isn't hurting at current scale, but two pressure points exist: `SmsListViewModel.refresh:31` loads an entire category into RAM and `SmsFilter.filter` runs in-memory on every keystroke (`SmsActivity.java:132-150`), and any future feature touching queries pays the manual-cursor tax. The audit found the migration friendlier than usual: entities map 1:1 to tables, `MigrationTest` covers v1→v3, Robolectric infra exists.

**Complications to price in (this is what the spike decides):**

1. Backup/restore swaps raw SQLite files with a WAL checkpoint flush first (`DatabaseBackup.java:49,84`). Room's `SupportSQLiteOpenHelper` can expose the raw handle, or export can move to `VACUUM INTO`; both need a prototype.
2. `updated_at` maintenance lives in SQL triggers (`DatabaseHelper.createTriggers:54-58`); Room wants that moved into DAO `@Update` hooks or kept as raw SQL migrations.
3. Paging 3 requires the repository to expose `PagingSource`, which reshapes `SmsListViewModel` and the search filter path (search may become a DB-level `LIKE`/FTS query instead of in-memory filtering).

**Deliverable.** A one-page decision note in `docs/`: adopt-now, adopt-later-with-trigger, or stay-raw. Include the backup prototype result either way. Writing code beyond the prototype is explicitly out of scope for the spike.

**Acceptance criteria**
- [ ] Decision note merged in `docs/` naming the trigger conditions for revisiting
- [ ] Backup path prototyped under Room (or the failure documented)
- [ ] No partial adoption: either the decision is "stay", or a follow-up epic exists with scoped tickets

**Files:** `docs/` (note), scratch branch for prototype.

---

# Epic D — Bugs & hygiene

Small tickets, each independently shippable. File-and-line evidence comes straight from the audit read of every main source file.

### GM-022 · Swipe icon measured with wrong intrinsic dimension

| | |
|---|---|
| Type / Priority | Bug / P1 |
| Estimate | S |

**Problem.** `SwipeUtil.java:60` reads `int intrinsicHeight = deleteIcon.getIntrinsicWidth();` — width assigned to height. The icon box math downstream distorts: on non-square icons the delete glyph draws squashed or offset during the swipe-reveal animation.

**Fix.** Use `getIntrinsicHeight()`. Visually verify on the swipe-left reveal in `SmsActivity` with the actual drawable asset.

**Acceptance criteria**
- [ ] Variable reads the correct dimension
- [ ] Swipe reveal renders the delete icon square and centered on API 24 and API 36 emulators

**Files:** `SwipeUtil.java`.

---

### GM-023 · PorterDuff tint mode keeps destination pixels

| | |
|---|---|
| Type / Priority | Bug / P1 |
| Estimate | S |

**Problem.** `SwipeUtil.java:69` tints the delete icon with `PorterDuff.Mode.DST`, which keeps destination pixels and discards the source. Whatever color the code requests, the icon effectively ignores it. Almost certainly `SRC_IN` was intended (the standard recolor-the-icon mode).

**Fix.** Switch to `SRC_IN`, apply the intended red tint from the swipe-background color resource, confirm visually.

**Acceptance criteria**
- [ ] Icon renders tinted red matching `sms_list_item_swipe.xml` background
- [ ] Works on API 24 (older PorterDuff implementations differ subtly)

**Files:** `SwipeUtil.java`.

---

### GM-024 · Cursor leak in inbox import

| | |
|---|---|
| Type / Priority | Bug / P1 |
| Estimate | S |

**Problem.** `ExternalContentBridge.getLatestSmsFromInbox` (body lines 48–99) opens a cursor over the SMS inbox and closes it manually at line 97. Any exception between query and close leaks the cursor. Sibling DAO methods already use try-with-resources; this one predates that cleanup.

**Fix.** Wrap in try-with-resources. While there: the method spans ~80 lines doing query, contact enrichment, and map building; splitting contact enrichment into its own method shrinks it below reviewable size (fuller decomposition happens in GM-017's typed-model pass).

**Acceptance criteria**
- [ ] try-with-resources wraps the cursor
- [ ] A thrown exception mid-parse (simulate with a malformed projection in a Robolectric test) still closes the cursor — assert via `Cursor.close()` spy or LeakCanary-in-test equivalent
- [ ] Inbox import integration test (`ExternalContentBridgeTest`) green

**Files:** `ExternalContentBridge.java`, `ExternalContentBridgeTest.java`.

---

### GM-025 · Foreign keys are declared but never enforced

| | |
|---|---|
| Type / Priority | Bug (silent integrity gap) / P2 |
| Estimate | S–M (enabling may surface existing orphan rows; plan a cleanup query) |
| Depends on | Nothing, but coordinate with any schema-touching work |

**Problem.** `DatabaseContract.java:182-185` declares FK constraints on the sms→category relationship, but nothing ever executes `PRAGMA foreign_keys=ON`. SQLite defaults it off per connection, so the constraints are decorative. Orphan SMS rows pointing at deleted categories are possible today if any write path bypasses the careful delete ordering.

**Fix.** Decide one way:
- Enforce: override `onConfigure(SQLiteDatabase db)` in `DatabaseHelper` to execute the pragma, add a one-time cleanup migration deleting orphans (smallest category id reassignment or Unknown-category reassignment), and add a test inserting an orphan attempt expecting rejection.
- Or drop the declarations so the schema stops lying about guarantees it doesn't provide.

Enforcement is the better answer unless the cleanup migration turns out hairy.

**Acceptance criteria**
- [ ] Either pragma enforced with orphan-cleanup migration + test, or FK declarations removed
- [ ] `MigrationTest` extended to cover whichever path shipped

**Files:** `db/DatabaseHelper.java`, `db/DatabaseContract.java`, `MigrationTest.java`.

---

### GM-026 · Multi-statement writes run without transactions

| | |
|---|---|
| Type / Priority | Bug / P2 |
| Estimate | S |

**Problem.** Two operations write multiple statements with no transaction, so a crash midway leaves inconsistent state:
- `SmsDao.deleteAllSmsOfCategoryById:220-239` deletes rows then updates counts.
- `CategoryDao.deleteCategories:85-98` deletes the trained model then the categories.

Contrast `storeTrainedInboxSms:118-139`, which already wraps correctly in `beginTransaction/setTransactionSuccessful/endTransaction` — copy that shape.

**Fix.** Wrap both in transactions. Add a Robolectric test forcing an exception between statements and asserting rollback.

**Acceptance criteria**
- [ ] Both sites transactional
- [ ] Rollback-on-crash test added and green
- [ ] Delete-category and mark-all-read flows behave identically in manual pass

**Files:** `db/SmsDao.java`, `db/CategoryDao.java`, `DaoTest.java`.

---

### GM-027 · ConfigDao misuses the nullColumnHack parameter

| | |
|---|---|
| Type / Priority | Bug / P2 |
| Estimate | S |

**Problem.** `ConfigDao.put:43-48` calls `insertWithOnConflict` passing `DatabaseContract.Config._ID` as the `nullColumnHack` argument. That parameter exists for a quirk of very old SQLite versions ("insert NULL to force a non-empty row"); passing `_ID` works by accident because config inserts always carry values. Semantically it claims "if all values are null, put NULL into _ID", which would collide with the primary key.

**Fix.** Pass `null` for nullColumnHack. Behavior should be identical; add a test storing a config value and reading it back.

**Acceptance criteria**
- [ ] Parameter is null
- [ ] Config round-trip test green (covers `lastSmsTime` and similarity prefs paths)

**Files:** `db/ConfigDao.java`, `DaoTest.java`.

---

### GM-028 · Hygiene sweep: dead code, misleading APIs, deprecated calls, noise

| | |
|---|---|
| Type / Priority | Chore / P2 |
| Estimate | M (individually minutes; the sweep touches many files) |
| Depends on | After GM-019 so request-code items don't churn twice |

One ticket because each item is trivial and none deserves its own ceremony. All locations verified during audit:

| Item | Location | Action |
|---|---|---|
| Dead constants `GM_CURSOR`, `CURSOR_IS_NULL` | `SmsDao.java:18-19` | Delete |
| Unused `SENDER_TYPES` array | `DatabaseContract.java:129-130` | Delete |
| `getLeftSwipeLabel`/leftSwipeLabel set, never rendered | `SwipeUtil.java:75-82` | Delete |
| `getSms(long categoryId)` ignores its parameter | `SmsListViewModel.java:23-25` | Honor the parameter or drop it from the signature |
| `UNKNOWN_CATEGORY_ID = 1L` defined four times | `SmsDao.java:24`, `CategoryDao.java:20`, `CategoriesViewModel.java:21`, `CategoryListItemHolder.java:25` | One public constant in the contract class |
| Deprecated no-arg `new Handler()` constructor | `SmsListArrayAdapter.java:33` | `Handler.createAsync(Looper.getMainLooper())` |
| Full result-set logged on every refresh | `SmsDao.java:315` | Log count only, or gate behind BuildConfig.DEBUG |
| Silent exception swallowing: `catch (NumberFormatException ignored)` | `SmsActivity.java:287` | Log at WARN with context |
| Swallow-all `catch (Throwable t)` | `SettingsViewModel.java:62` | Narrow to expected exception types; log |
| Insert failures flattened to -1 silently | `SmsDao.insertInTransaction:489-495` | Return failure reason or log; callers decide UX |
| Boxed `Boolean` return types | `CategoryDao.addCategory:77`, `updateCategory:81` | Primitive boolean |
| Defensive onDestroy nulling sprees | `MainActivity.java:360-365`, `SmsActivity.java:367-379`, `ChangeCategoryActivity.java:112-118` | Delete; GC handles it, lambdas hold no such references post-DiffUtil |
| Count-parse try/ignore duplicated | `CategoryListItemHolder.bindCategory:54-71` | Parse once, reuse |

**Acceptance criteria**
- [ ] Table fully actioned or items struck through with reasons in the PR body
- [ ] `./gradlew lint` reports no new warnings; unit suite green
- [ ] No functional change (manual smoke pass)

**Files:** listed above.

---

# Epic E — UI, theming & i18n

Context: the app ships the full Material Components library but uses almost none of it. Cards are legacy `CardView`, dialogs are plain `AlertDialog.Builder`, and the theme is hard-coded light. The tickets below unlock dark mode and cut layout debt. Audit basis: all 14 layouts, all values files, and the adapters read in full.

### GM-029 · DayNight foundation for dark mode

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | GM-007 (material 1.14.0); GM-030 must follow before shipping dark mode publicly |

**Problem.** `values/styles.xml:4` parents `AppTheme` on `Theme.MaterialComponents.Light.DarkActionBar`. No `values-night/` directory exists. On a system-wide dark phone the app stays blinding white, and users on targetSdk 36 expect dark mode to work. Two extra inconsistencies compound it: `ChangeCategoryActivity` themes as `Theme.AppCompat.Dialog` (`AndroidManifest.xml:21`), off-family from its MaterialComponents siblings, and several holders paint literal colors (handled in GM-030).

**Fix.**
1. Parent `AppTheme` on `Theme.MaterialComponents.DayNight.DarkActionBar`.
2. Create `values-night/colors.xml` overriding palette entries.
3. Fix the dialog theme to a MaterialComponents dialog family.
4. Convert dialogs to `MaterialAlertDialogBuilder` (call sites listed in GM-031) so they follow the night qualifier.
5. Test with `adb shell cmd uimode night yes|no` across main flows.

**Acceptance criteria**
- [ ] System dark mode renders readable main screen, message list, dialogs, settings
- [ ] Light mode pixel-identical to today (screenshot compare spot checks)
- [ ] No theme-off-family usages left in manifest

**Files:** `values/styles.xml`, new `values-night/colors.xml`, `AndroidManifest.xml`, dialog call sites.

---

### GM-030 · Hardcoded colors become theme attributes

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | GM-029 (attributes resolve differently per night mode; define palette first) |

**Problem.** Dark mode breaks wherever colors are baked in. Complete list from audit:

| Location | Current value |
|---|---|
| `choose_category_list_item.xml:12` | `android:textColor="#000"` |
| `choose_category_list_item.xml:22` | `@android:color/white` |
| `sms_list_item_swipe.xml:6` | `holo_red_dark` background |
| `colors.xml:6` | `color_dialog=#000000` reused as read-count text color (`category_list_item.xml:50`) |
| `category_list_item.xml:41` | `textColor="@color/cardview_dark_background"` — a CardView internal attr abused as text color |
| `SmsListItemHolder.java:86,88,110` | `Color.LTGRAY`, `Color.WHITE` painted programmatically |
| `SmsActivity.java:182` | `holo_red_dark` |

**Fix.** Define semantic palette entries (`colorUnreadText`, `colorReadText`, `colorDestructiveAction`, surface/onSurface pairs) in both qualifiers, reference via `?attr/` or `@color/` from layouts, and replace programmatic paints with themed drawables or `MaterialShapeDrawable` tints. The `cardview_dark_background` misuse gets its proper semantic name.

**Acceptance criteria**
- [ ] `grep -rn "#[0-9a-fA-F]\{3,6\}" app/src/main/res/layout` returns nothing (except intentionally branded assets, if any survive with comments)
- [ ] `Color.WHITE|LTGRAY|parseColor` absent from holder classes
- [ ] Read/unread distinction visible in both modes (and not by color alone — pair with GM-056)

**Files:** listed above, `colors.xml`, both qualifiers.

---

### GM-031 · Use the Material library you already ship

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | GM-007 (material 1.14.0), GM-029 (theme family) |

**Problem.** Verified by grep across res/ and java/: zero `MaterialCardView`, `MaterialButton`, `TextInputLayout`, `Chip`, `BottomSheet`, `Snackbar` usage. Meanwhile cards render via `androidx.cardview.widget.CardView` (`sms_list_item.xml:2`, `category_list_item.xml:2`) with manual `cardCornerRadius="1dp"`/`cardElevation="5dp"` producing a pre-Material look, and dialogs build via plain `AlertDialog.Builder` at `MainActivity.java:237`, `CategoryListItemHolder.java:122`, `AddCategoryFragment.java:40`. The cardview dependency exists solely for those two layouts.

**Fix.**
1. Swap both CardViews for `MaterialCardView` with theme-driven shape appearance; delete `androidx.cardview:cardview:1.0.0` from dependencies.
2. Replace the three AlertDialog builders with `MaterialAlertDialogBuilder`.
3. The color picker dependency (QuadFlask, dormant) stays for now; note in code that GM-H-track will reconsider it when category-color UX gets attention.

**Acceptance criteria**
- [ ] cardview artifact gone from dependency tree
- [ ] All dialogs render with Material styling in light and dark modes
- [ ] Visual pass on category grid and message list at default and largest font scale

**Files:** `sms_list_item.xml`, `category_list_item.xml`, `app/build.gradle`, three dialog sites.

---

### GM-032 · Layout cleanup batch

| | |
|---|---|
| Type / Priority | Chore / P2 |
| Estimate | S–M |
| Depends on | After GM-031 so CardView swap doesn't conflict |

Four smells, one sweep:

1. **Double children per row.** `sms_list_item.xml:14-16` permanently includes both regular and swipe variants, toggled by GONE/VISIBLE in the adapter — doubling per-row view count in a RecyclerView. Restructure to a single layout whose views animate, or inflate the swipe layer lazily.
2. **Card inside card.** `sms_list_item_regular.xml:18` nests a CardView within the outer card. Flatten.
3. **Style fight.** `sms_list_item_regular.xml:11-14` applies `Widget.AppCompat.Button.Colored` then overrides `android:background="@color/colorPrimaryDark"` directly, canceling the style. Pick one mechanism (a Material button style with theme attr).
4. **Spinner flash.** `tool_bar.xml:15` leaves the progress spinner `visibility="visible"` by default, so it flashes before first hide. Default to gone.

Also convert magic `padding="5dp"` sprinkled through item layouts and `24sp`/`22sp` text sizes (`sms_list_item_swipe.xml:18,34`, raw `16sp` at `content_sms.xml:34`) into dimens tied to the type scale.

**Acceptance criteria**
- [ ] Row view count halved (assert via Layout Inspector or `getChildCount` logging during a debug session)
- [ ] No style-vs-attribute conflicts in item layouts
- [ ] No spinner flash on cold start of `SmsActivity`
- [ ] Dimens extracted; no raw sp/dp literals in item layouts

**Files:** `sms_list_item*.xml`, `tool_bar.xml`, `content_sms.xml`, related dimens.

---

### GM-033 · RTL correctness pass

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | S–M |
| Depends on | GM-032 (same layout files) |

**Problem.** Manifest declares `supportsRtl="true"` (`AndroidManifest.xml:15`) but layouts hardcode direction: `paddingLeft/paddingRight` at `content_main.xml:9-10`, `content_sms.xml:9-10`, `activity_choose_category.xml:8-9`, and `sms_list_item_swipe.xml:29-31`. The swipe gesture itself only works leftward (`SmsActivity.java:154`). Under an Arabic/Hebrew locale, padding mirrors wrongly and the delete affordance fights the text direction.

**Fix.** Convert to `paddingStart/paddingEnd`. Decide swipe behavior: mirror the gesture under RTL (standard expectation) via layout-direction-aware `ItemTouchHelper` callback, or consciously keep LTR-only and disable the gesture under RTL with a documented choice.

**Acceptance criteria**
- [ ] `grep -rn "paddingLeft\|paddingRight\|layout_alignLeft\|layout_alignRight" app/src/main/res` empty
- [ ] `adb shell settings put global debug.force_rtl 1` (or locale set to ar) renders main screens mirrored sanely
- [ ] Swipe-delete usable under forced RTL (or disabled with the decision documented in code)

**Files:** four layout files, `SmsActivity.java`/`SwipeUtil.java`.

---

### GM-034 · Tablet span count

| | |
|---|---|
| Type / Priority | Chore / P3 |
| Estimate | S |
| Depends on | None |

**Problem.** `MainActivity.java:71` fixes the category grid at 2 columns with a comment acknowledging the fixedness. On tablets, two columns waste most of the width.

**Fix.** Compute `spanCount = max(2, availableWidth / preferredColumnWidthDp)` using `GridLayoutManager` with a width-based calculation, or simplest form: `resources.getInteger(R.integer.category_span_count)` with an integer override in `values-sw600dp/`. One-line product decision included: 3 columns at 600dp+, 4 at 840dp+.

**Acceptance criteria**
- [ ] Grid shows 3+ columns on a tablet emulator profile; phones unchanged
- [ ] Empty-state and FAB placement sane at wide widths

**Files:** `MainActivity.java`, `res/values/integers.xml` (new), `res/values-sw600dp/`.

---

### GM-035 · Externalize strings; delete template leftovers

| | |
|---|---|
| Type / Priority | Story / P1 (prerequisite for GM-055 i18n) |
| Estimate | M (many small edits, low risk) |
| Depends on | None |

**Problem.** Three buckets of string debt, all verified:

1. **Fully hardcoded preferences screen.** `res/xml/preferences.xml` lines 5–53 embed every title and summary as XML literals: "Advanced Settings", "String Similarity Algorithm", "Base String Similarity", "Reset trained Model", "Export database", "Import Database", "Developer", "Version".
2. **Inline dialog strings in code**, including the live typo "Export Apllication db" (`SettingsFragment.java:220`), plus literals at lines 145, 288, 308, 337-340, 397-398.
3. **Wizard boilerplate inflating strings.xml**: `pref_header_general`, `pref_title_social_recommendations`, `pref_default_display_name`, `pref_sync_frequency_titles/values`, `list_preference_entries`, `pref_title_ringtone`, `hello_blank_fragment` (roughly lines 26–94) — unused since the template that generated them.

Bonus inconsistency: `permission_rationale_prefix`/`separator` are flagged `translatable="false"` (`strings.xml:117-118`) although they're user-visible English sentences; the flag belongs on placeholders like `%1$s` patterns, not on real copy.

And one leftover: `choose_category_list_item.xml:11` renders literal `"Demo"` text (view is GONE, but lint flags it and translators would trip on it).

**Fix.** Extract everything user-facing into `strings.xml` with descriptive names, delete bucket 3 wholesale, fix the typo, correct the translatable flags, remove "Demo".

**Acceptance criteria**
- [ ] `preferences.xml` contains zero literal title/summary strings
- [ ] `grep -rn "\"Export\|\"Import\|\"Reset" app/src/main/java` finds no user-facing literals in SettingsFragment (the extracted helper from GM-028's dialog consolidation takes resources)
- [ ] Dead template strings gone; `lint` string-related warning count drops
- [ ] English-only behavior unchanged

**Files:** `res/xml/preferences.xml`, `res/values/strings.xml`, `SettingsFragment.java`, `choose_category_list_item.xml`.

---

### GM-036 · Replace the ListView picker with a RecyclerView ListAdapter

| | |
|---|---|
| Type / Priority | Story / P3 |
| Estimate | M |
| Depends on | GM-019 (result contract redesign lands together) |

**Problem.** `ChangeCategoryActivity` (lines 100-109) is the last `ListView`+`SimpleAdapter` in the app, fed by `activity_choose_category.xml:13`, against an otherwise-modern ListAdapter/DiffUtil codebase. Its data plumbing is the hidden-TextView trick described in GM-019.

**Fix.** Rebuild with a small `ListAdapter<Category, VH>` over typed categories (available once GM-017 lands; until then a thin wrapper suffices), selection returns the model's real ID through the result contract, delete `SimpleAdapter` usage and the TextView round-trip.

**Acceptance criteria**
- [ ] No `ListView`/`SimpleAdapter` anywhere in the app
- [ ] Picker renders identically (visual diff), selection returns correct category every time
- [ ] Covered by a Robolectric test asserting the returned ID for a given click position

**Files:** `ChangeCategoryActivity.java`, `activity_choose_category.xml`, `choose_category_list_item.xml`, new adapter.

---

# Epic F — Testing

What exists is respectable for JVM coverage: ~104 unit tests spanning DAO CRUD (Robolectric, real SQLite), classifier engine + parity with legacy, migrations v1→v3, backup round-trip (export → mutate → import restores, `BackupRestoreTest.java:58-78`), filters, ViewModels, and version-compare logic. What's missing: the UI layer has zero automated coverage despite Espresso sitting in the dependencies, and two adapter behaviors with fiddly state machines go unchecked.

### GM-037 · First Espresso smoke suite

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | GM-007 (androidx.test 1.7.0 + espresso 3.7.0 + test:core added) |

**Problem.** `espresso-core`, `runner`, and `rules` sit in `app/build.gradle:87-89` with zero tests using them. The androidTest folder holds a template class and a DAO perf test. Every regression in the permission flow, search empty-state, or navigation is caught manually or not at all.

**Fix.** Three tests to start:
1. `MainActivityLaunchTest`: launch with granted permissions (GrantPermissionRule), assert category grid renders and FAB opens the add-category dialog.
2. `SmsListFlowTest`: seed the DB via the DAO layer, open a category, type into SearchView, assert filtered results and the empty-search view appears for garbage input.
3. `NavigationTest`: tap a category card → SmsActivity opens with that category's messages; back returns.

Use `ActivityScenario` throughout (that's what test:core enables). Skip the permission-denied path for now; it deserves its own ticket once the flow stabilizes.

**Acceptance criteria**
- [ ] Three tests green locally and in `instrumented.yml` matrix (API 24 + 35, later +36 per GM-040)
- [ ] Flaky-run check: execute the suite 10× locally, zero flakes (fix timing waits with IdlingResource or `ActivityScenario` state checks, never Thread.sleep)

**Files:** new `app/src/androidTest/java/.../{MainActivityLaunchTest,SmsListFlowTest,NavigationTest}.java`.

---

### GM-038 · Adapter state machine tests

| | |
|---|---|
| Type / Priority | Story / P3 |
| Estimate | S–M |
| Depends on | None (Robolectric suffices) |

**Problem.** Two adapter behaviors with real state logic run untested:
- Swipe-delete pending removal with undo timeout (`SmsListArrayAdapter.java:113-130`): the pending-removal window, undo restoration, and timeout-commit interplay is exactly the kind of code that silently regresses.
- Wholesale rebind on count change (`CategoryListArrayAdapter.java:35-39`): counts arriving via LiveData trigger full rebinds; a regression here would flicker or lose scroll position.

**Fix.** Robolectric tests driving the adapters directly: submit items, simulate swipe-pending, advance the clock (`ShadowSystemClock`), assert commit vs restore paths; submit updated counts, assert rebind notifications fired as expected.

**Acceptance criteria**
- [ ] Pending-removal commit path, undo path, and timeout path each asserted
- [ ] Rebind-on-count-change asserted (DiffUtil dispatches counted)
- [ ] Suite runs green in CI's unit job (no emulator needed)

**Files:** new tests beside the adapter classes.

---

### GM-039 · Settings and fragment wiring tests

| | |
|---|---|
| Type / Priority | Story / P3 |
| Estimate | S–M |
| Depends on | Reads cleaner after GM-028's dialog-helper extraction |

**Problem.** Preference triggers and fragment branches have no coverage: reset-model confirmation wipes the model, export produces a restorable file, import validates headers before replacing, and `AddCategoryFragment` edit-vs-create branches (`AddCategoryFragment.java:44-57`) diverge on the presence of a passed ID.

**Fix.** Robolectric preference tests invoking the handler methods directly (bypassing dialog UI): assert DB/model side effects for each confirmation path. Branch tests for AddCategoryFragment create vs edit given identical input bundles differing in the ID extra.

**Acceptance criteria**
- [ ] Reset-model, export, import happy paths asserted at DB level
- [ ] Import rejects a corrupted header (negative test)
- [ ] AddCategoryFragment create/edit branch coverage

**Files:** new tests near `SettingsFragment`/`AddCategoryFragment`.

---

### GM-040 · Raise test SDK ceiling to include API 36

| | |
|---|---|
| Type / Priority | Task / P1 |
| Estimate | S |
| Depends on | GM-001 |

**Problem.** Robolectric suites pin `@Config(sdk={24})` — the minSdk floor only. After targeting 36, nothing exercises newer-platform behavior in JVM tests, and the instrumented matrix (currently API 24 + 35) misses the new requirement level.

**Fix.** Where practical, widen `@Config(sdk={24, 36})` (per-suite where behavior differs, or a shared config). Add API 36 to `instrumented.yml`'s emulator matrix. Note Robolectric SDK support for 36 in the pinned 4.16.x line; if unsupported, bump Robolectric first (minor version bumps have been painless historically for this suite).

**Acceptance criteria**
- [ ] Unit suites run (green) at sdk 36 where supported
- [ ] `instrumented.yml` matrix includes API 36, workflow green
- [ ] Robolectric bumped only if required, with suite results unchanged

**Files:** test classes' `@Config` annotations, `.github/workflows/instrumented.yml`.

---

# Epic G — CI & static analysis

Today's pipeline: `ci.yml` (lint + unit tests + Sonar + assembleDebug), `dependencies.yml` (dependency-review on PRs), `instrumented.yml` (emulator matrix), plus debug/release workflows. Solid bones. What's missing is any machine catching the bug classes this audit found by hand: Error Prone would have flagged the boxed-Boolean returns and swallowed exceptions; formatting enforcement would keep the sweep tickets from ever recurring.

### GM-041 · Error Prone wired into the build and CI

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M (first run will emit findings; budget triage time) |
| Depends on | GM-006 (Java 17 toolchain plays nicest with recent Error Prone) |

**Problem.** Static analysis beyond default Android lint doesn't exist (no errorprone/checkstyle/PMD config anywhere, verified). Several audit findings are classic Error Prone catches: unused parameters, boxed Boolean returns, swallowed exceptions, dead stores.

**Fix.**
1. Add `net.ltgt.errorprone` plugin, recent version, with `errorprone("com.google.errorprone:error_prone_core:<latest>")` in the annotationProcessor config.
2. Start at severity WARNING globally with ERROR for a curated check list (UnusedVariable, UnusedParameter, BoxedPrimitiveEquality, finally, WaitNotInLoop). Promote more checks as the list drains.
3. Fix or `@SuppressWarnings` the initial findings in the same PR, with reasons for every suppression.
4. CI `lint` job gains an `./gradlew compileDebugJavaWithJavac` pass where Error Prone runs implicitly.

**Acceptance criteria**
- [ ] Plugin active; zero ERROR-severity findings
- [ ] Suppression count documented in PR (target: under 10)
- [ ] CI fails on new ERROR-severity violations (verified by temporarily introducing one)

**Files:** root/app `build.gradle`, findings across sources.

---

### GM-042 · Spotless with google-java-format

| | |
|---|---|
| Type / Priority | Chore / P2 |
| Estimate | S + one noisy formatting PR |
| Depends on | After GM-028 sweep so diffs don't fight |

**Problem.** No formatter enforces anything; import order and spacing drift between contributors. Every future review wastes lines on whitespace arguments.

**Fix.** Add Spotless with `googleJavaFormat()` applied to `src/**/*.java`, `spotlessCheck` bound into `check` (CI enforces), and land one dedicated formatting-only PR so history stays bisectable. Configure license header only if you want one; skip otherwise.

**Acceptance criteria**
- [ ] `./gradlew spotlessApply` idempotent
- [ ] CI fails on unformatted code
- [ ] Formatting-only commit isolated

**Files:** root/app `build.gradle`, all Java sources (formatting only).

---

### GM-043 · Concurrency groups on CI workflows

| | |
|---|---|
| Type / Priority | Chore / P1 |
| Estimate | S |
| Depends on | None |

**Problem.** `ci.yml` and `instrumented.yml` lack concurrency control. Rapid pushes queue overlapping runs; the emulator matrix burns minutes on superseded commits. `master_debug_release.yml` already does this right (`concurrency.cancel-in-progress`), so copy the house pattern.

**Fix.** Add to both workflows:

```yaml
concurrency:
  group: ${{ github.workflow }}-${{ github.ref }}
  cancel-in-progress: true
```

**Acceptance criteria**
- [ ] Both workflows declare the group
- [ ] Push two commits in quick succession; first run cancels

**Files:** `.github/workflows/ci.yml`, `.github/workflows/instrumented.yml`.

---

### GM-044 · Gradle wrapper validation

| | |
|---|---|
| Type / Priority | Chore / P2 |
| Estimate | S |
| Depends on | None |

**Problem.** Nothing verifies `gradlew.jar` checksums. A compromised or corrupted wrapper jar would run unnoticed on every CI machine. GitHub provides the standard mitigation; the workflows don't use it yet.

**Fix.** Prepend `gradle/actions/wrapper-validation@v4` (or the bundled step inside `setup-gradle` if enabled by the v5 action in use) as the first step in every workflow that invokes Gradle.

**Acceptance criteria**
- [ ] Validation step present and passing in all six workflows
- [ ] Tampering test (modify a byte in the jar locally, run validation) fails as expected

**Files:** `.github/workflows/*.yml`.

---

### GM-045 · Dangerous-permission audit job

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | S–M |
| Depends on | None |

**Problem.** READ_SMS and READ_CONTACTS are among Play's most scrutinized permissions; apps get rejected or delisted over unjustified grants. The repo has no guard ensuring nobody adds another dangerous permission (or widens uses) without a deliberate decision recorded. `dependencies.yml` reviews third-party code, not the manifest.

**Fix.** Small CI job on manifest-affecting PRs:
1. Diff `AndroidManifest.xml` against main.
2. Fail if the `<uses-permission>` set gains anything outside `{READ_SMS, READ_CONTACTS, INTERNET}` or if `maxSdkVersion` protections are removed.
3. Message points at README's permissions rationale table as the place to document additions first.

**Acceptance criteria**
- [ ] Job green on normal PRs
- [ ] Adding a hypothetical `CAMERA` permission in a test PR fails with a helpful message
- [ ] README rationale table linked from the failure text

**Files:** new workflow or job in `ci.yml`.

---

### GM-046 · release.yml keystore hygiene and tag trigger

| | |
|---|---|
| Type / Priority | Chore / P2 |
| Estimate | S |
| Depends on | GM-014 (signing guard gives clearer local behavior too) |

**Problem.** `release.yml` decodes the base64 keystore into the working tree (`app/app-release.jks`) with no cleanup step. If a later step archives the workspace or paths shift, the signing key rides into artifacts. Also, releases trigger only via manual `workflow_dispatch`; tag pushes would be simpler and less error-prone.

**Fix.**
1. Decode into a temp dir outside the project (e.g., `$RUNNER_TEMP/keystore.jks`), point `STORE_FILE` there, add an `always()` cleanup step.
2. Optionally add `on: push: tags: ['v*']` alongside dispatch; keep dispatch for re-signing scenarios.

**Acceptance criteria**
- [ ] Keystore never exists under the project directory during the run (assert in workflow with a check step)
- [ ] Cleanup step present with `if: always()`
- [ ] Tag push produces a signed release identical to dispatch-produced ones

**Files:** `.github/workflows/release.yml`.

---

# Epic H — Product features (PM view)

These come from the product audit: what exists, what users of an SMS manager will expect, and what compounds. Sizes reflect real effort against this codebase. Sequencing advice at the bottom (§ Roadmap).

### GM-047 · Background classification via SMS_RECEIVED receiver

| | |
|---|---|
| Type / Priority | Epic-grade Story / **P0–P1** |
| Estimate | L (includes a mandatory design spike) |
| Depends on | Nothing technically; GM-003 resolves when this ships |
| Value | Converts the app's core promise from "when you open it" to "as messages arrive" |

**Problem.** The headline feature — automatic categorization — only runs when the app foregrounds (`MainActivity.onPostResume():275-283` → `syncLatestSms()`). A message received at 9am sits uncategorized until someone remembers to open the app. No receiver, service, or scheduler exists anywhere.

**Design considerations the spike must settle (write findings into `docs/ARCHITECTURE.md`):**
1. `SMS_RECEIVED` (`android.provider.Telephony.SMS_RECEIVED`) is an explicit broadcast exempt from the implicit-broadcast ban, so a manifest receiver works on modern Android. But this app is not the default SMS app, which limits some capabilities (no blocking/writing). Confirm receive-only classification fits policy expectations for READ_SMS holders on Play.
2. Receiver work must be quick; hand processing to a `WorkManager` coroutine/executor (also the natural moment to introduce WorkManager for the resume-sync path, replacing the fragile on-every-resume full rescan at `CategoriesViewModel.syncLatestSms:64-88`).
3. Battery/doze: batch when multiple messages arrive together; dedupe against `lastSmsTime` watermark already stored in config.
4. Notification interplay defers to GM-048; receiver emits an event, notification policy decides audibility.

**Fix (shape).** Manifest receiver → watermark-checked dedupe → enqueue WorkManager job running the existing `TrainSms` pipeline on the new-message subset → LiveData/UI reflects on next observation (repository from GM-018 makes this clean).

**Acceptance criteria**
- [ ] Design spike merged into ARCHITECTURE.md with the policy/doze answers
- [ ] Device test: send an SMS while app is force-stopped; message appears categorized on next open without manual sync, and notification (post-GM-048) fires promptly
- [ ] Watermark prevents double-import across reboot and receiver redelivery
- [ ] Instrumented test simulating delivery intent covers the pipeline

**Files:** new receiver + worker classes, `AndroidManifest.xml`, `CategoriesViewModel.java`, docs.

---

### GM-048 · Per-category notifications

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | GM-047 (needs the arrival event); GM-029 for themed UI bits |

**Problem.** The value prop is filtering noise, but the app never tells you anything arrived. Users must poll the app to benefit from classification. Zero notification code exists.

**Fix.** One notification channel group; per-category channels auto-created as categories appear (user-configurable importance per channel, which is free OS behavior). Default: notify for non-Unknown categories only, summary-style notification with unread count, tapping deep-links to the category's `SmsActivity`. Settings gains a master toggle plus "notify for Unknown" opt-in. Respect the privacy stance completely: notification text shows sender/category only, never message body, with a setting to omit previews entirely.

**Acceptance criteria**
- [ ] Channels appear/manage correctly on API 26+; graceful silence on 24/25 (pre-channel behavior documented)
- [ ] Deep link lands on the right category
- [ ] Body preview never leaks content by default
- [ ] Settings toggle kills all notifications instantly

**Files:** new notifier class, `SettingsFragment`/preferences.xml, manifest (POST_NOTIFICATIONS for API 33+).

---

### GM-049 · Global cross-category search

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | Better after GM-017/GM-021 (typed models; possibly FTS via Room decision) |

**Problem.** Search lives only inside one category's message list (`SmsFilter`, invoked at `SmsActivity.java:203-238`). Finding "that OTP from last month" requires guessing which category it landed in. Schema indexes date/category (`docs/ARCHITECTURE.md:137-146`) but nothing on body text.

**Fix.** Entry point in the main screen's overflow menu opening a search activity querying across all categories. Interim implementation: LIKE-based query on body/address/contact-name via a new DAO method, results grouped by category with jump links. Post-Room (GM-021 adopted): FTS4 virtual table on body for real substring speed at 10k+ messages.

**Acceptance criteria**
- [ ] Search reachable in two taps from home screen
- [ ] Results grouped by category; tapping opens that category scrolled/highlighted to the hit
- [ ] Performance bounded: 10k-row synthetic dataset searches under 300ms (benchmark test like existing `PerformanceBenchmarkTest`)

**Files:** new search activity/fragment, `SmsDao`, menu xml, benchmark test.

---

### GM-050 · Surface classification confidence

| | |
|---|---|
| Type / Priority | Story / P1 (quick win) |
| Estimate | S |
| Depends on | None |

**Problem.** Every message stores its match confidence in `sim_score`, and the UI never shows it. Users correcting categories get no signal for "the model guessed 0.31, your correction teaches it a lot" versus "guessed 0.92". Surfacing it feeds the training loop quality and builds trust in the model.

**Fix.** Render a subtle indicator on each message row (thin colored underline or percentage chip in the meta line, themed per GM-030 palette). Low-confidence (< threshold from settings) gets the strongest visual. Keep it quiet by default; consider a settings toggle "show confidence" defaulting on.

**Acceptance criteria**
- [ ] Score visible per row in both themes
- [ ] Threshold-aware coloring matches the configured algorithm's semantics
- [ ] No measurable scroll-performance regression on the 100-item list test case

**Files:** `sms_list_item_regular.xml`, `SmsListItemHolder.java`, strings, colors.

---

### GM-051 · Backup automation and human-readable export

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | Benefits from WorkManager introduced in GM-047; SAF needs no dependency |

**Problem.** Backup is manual, single-slot, and overwrites (`SettingsFragment.java:213-246`). Phone-loss recovery hinges on the user remembering to export. The exported artifact is a raw SQLite file (`GroupMessagingBackupV3`) opaque to humans and other tools.

**Fix.**
1. Scheduled backup: daily/weekly WorkManager job writing timestamped files into app-external storage with retention (keep last N=5), plus a "last successful backup" line in Settings.
2. Optional SAF document-tree destination so backups land in user-chosen cloud-synced folders.
3. Stretch: CSV/text export per category for readability outside the app.

Restore flow stays manual and explicit (good instinct today; header verification already exists).

**Acceptance criteria**
- [ ] Schedule survives reboot (WorkManager persistence), respects battery constraints
- [ ] Rotation prunes old slots; failed runs surface in Settings status line
- [ ] Restore from an automated backup passes `BackupRestoreTest`-equivalent round-trip on device

**Files:** new worker, `SettingsFragment`, `DatabaseBackup.java` (reuse checkpoint logic), preferences.

---

### GM-052 · Onboarding and training kick-start

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | None technically |

**Problem.** First run = permission dialog then an empty 2-column grid. README admits the app "needs some training at the beginning"; nothing in the UI explains that, nor that moving ~10 messages teaches the model. New users bounce before the magic moment.

**Fix.**
1. First-launch screen (shown once, dismissible): three sentences on how learning works, privacy reassurance (on-device only), and a "let's go" importing the inbox.
2. Seed starter categories (OTP, Bank, Offers, Personal) created empty, deletable, clearly labeled as suggestions.
3. Contextual nudge: until the user has moved N messages, show a hint card atop the grid ("Move a message into a category to teach me").

**Acceptance criteria**
- [ ] Fresh-install flow demonstrably explains training before asking for corrections
- [ ] Starter categories deletable; Unknown remains protected
- [ ] Hint disappears permanently once training count crosses N (config-flagged)

**Files:** new onboarding activity/fragment, category seeding, strings.

---

### GM-053 · Statistics surface

| | |
|---|---|
| Type / Priority | Story / P3 |
| Estimate | S (totals row) → M (dashboard) |
| Depends on | None; richer with GM-050 data |

**Problem.** Counts LiveData already computes per-category unread/read numbers, and every row stores timestamps and scores. None of it aggregates into a view that says "your inbox is 60% OTP this month". Trust in the filter grows when users see volume distribution.

**Fix (incremental).** Step 1: totals row under the grid (total messages, total unread, categories count). Step 2: per-category detail line or simple stats screen (messages/month sparkline-equivalent using plain views, spam-rate proxy = share of Unknown). No charting library needed at this size; bars via weighted `LinearLayout` weights suffice.

**Acceptance criteria**
- [ ] Totals row accurate against DB queries (unit-tested aggregation)
- [ ] Stats view (if built) renders in both themes, no chart dependency added

**Files:** `MainActivity` layout, aggregation DAO method, optional stats screen.

---

### GM-054 · Multi-select batch actions in message list

| | |
|---|---|
| Type / Priority | Story / P3 |
| Estimate | M |
| Depends on | GM-018 (repository makes batch operations clean); GM-019 patterns |

**Problem.** Bulk operations exist only at category level (delete all, mark all read). Within a category, users fix misclassified clusters one message at a time — painful right after raising/lowering the similarity threshold, which typically reclassifies batches at once.

**Fix.** Long-press enters selection mode (action mode with contextual bar): select many, then Move-to-category (opens existing picker, GM-036 component) or Delete with undo. Selection state lives in the adapter; operations funnel through repository with progress feedback for large selections.

**Acceptance criteria**
- [ ] Enter/exit selection mode via long-press; back button exits cleanly
- [ ] Batch move retrains once for the batch (not per message) — assert via training-call counting test
- [ ] Undo restores a batch delete atomically (transactional, ties to GM-026)

**Files:** `SmsListArrayAdapter.java`, `SmsActivity.java`, repository methods, menus.

---

### GM-055 · Translations enabled by string readiness

| | |
|---|---|
| Type / Priority | Story / P3 |
| Estimate | L (translation itself); readiness gate is GM-035 |
| Depends on | **GM-035** hard prerequisite |

**Problem.** `resConfigs 'en'` pins the build to English (`app/build.gradle:19`) and there are no locale directories. Once GM-035 externalizes everything, translations become a mechanical `values-xx/` exercise. Community translation via a hosted platform (Weblate etc.) suits an open-source project; even 3–4 locales materially widens reach for an SMS utility (Hindi/regional locales likely high-value for the audience implied by the developer namespace).

**Fix.** Drop `resConfigs 'en'` (or extend the list), add locales incrementally, wire plurals correctly (the existing plurals at `strings.xml:126-133` are the template — good news: they're already structured right). Add a screenshot pass per locale in CI eventually.

**Acceptance criteria**
- [ ] First non-English locale ships with zero hardcoded-string lint warnings
- [ ] Plurals render correctly in that locale (count grammar differs, e.g., Russian)
- [ ] Version-check and backup flows verified in one non-English locale

**Files:** `app/build.gradle`, `res/values-*/`.

---

### GM-056 · Accessibility pass

| | |
|---|---|
| Type / Priority | Story / P2 |
| Estimate | M |
| Depends on | GM-030 (color independence pairs with theme work) |

**Problem.** Core interactions assume physical dexterity and full color vision:
- Delete requires a left-swipe; the undo escape hatch is a 48dp button (good) but the destructive act has no accessible alternate.
- Long-press menus on category cards hide Edit/Delete/Mark-all-read; TalkBack exposes them poorly.
- Unread state conveys by color alone (`SmsListItemHolder.java:85-89` LTGRAY vs WHITE text).
- Positives worth preserving: FAB has contentDescription (`activity_main.xml:26`), counts use proper plurals for screen readers (`CategoryListItemHolder.java:54-71`).

**Fix.**
1. Overflow menu on each message row (or entry in action mode, synergizing GM-054) exposing Mark read/unread, Change category, Delete — the swipe alternative.
2. Category card: replace/augment long-press popup with a visible kebab menu button.
3. Unread state gains a non-color cue (bold weight or dot indicator) announced via contentDescription ("unread").
4. Touch targets audit: all interactive elements ≥48dp (undo already passes).
5. TalkBack walkthrough scripted and recorded in docs as the regression baseline.

**Acceptance criteria**
- [ ] Every swipe/long-press action reachable through a visible control
- [ ] Unread distinguishable with grayscale display filter
- [ ] TalkBack announces message rows with sender, snippet, read state
- [ ] Accessibility scanner: zero priority issues on main screens

**Files:** item layouts, holders, menus, docs.

---

### GM-057 · Home-screen widget: unread counts

| | |
|---|---|
| Type / Priority | Story / P3 |
| Estimate | L |
| Depends on | GM-047 meaningful first; GM-018 for clean data access |

**Problem.** Per-category unread counts are the ideal glanceable widget content, and the app has no widget (no AppWidgetProvider anywhere). Stock SMS apps don't offer categorized counts; this differentiates.

**Fix.** Medium resizable widget listing categories with unread badges; taps deep-link into the category; refresh on data change via repository events (WorkManager update tick as fallback). RemoteViews with a collection; respect GM-029 palette in both launcher themes. Privacy note: widget shows counts/names, never message bodies.

**Acceptance criteria**
- [ ] Widget adds/resizes; counts update without opening the app (receiver-driven, ≤30s latency)
- [ ] Tap navigates correctly; Unknown category included
- [ ] Battery: no polling loops; updates event-driven

**Files:** new widget provider/layout, manifest, repository events.

---

### GM-058 · Sender-based rules engine

| | |
|---|---|
| Type / Priority | Epic-grade Story / P3 |
| Estimate | L |
| Depends on | GM-017 (types), GM-047 (pipeline hook point) |

**Problem.** The classifier scores message text; persistent senders (BZ-SWIGGY, VK-ICICIB) are the strongest real-world routing signal, and users will ask for "always put this sender in Offers" within a week of serious use. Schema already carries `sender_type` (`docs/ARCHITECTURE.md:127`), currently used descriptively.

**Fix (design sketch for scoping).** Rule = address-prefix pattern → target category, evaluated before the text classifier; overrides win. UI: "Always route this sender here" action on the change-category sheet. Storage: rules table (schema v4 migration — coordinates with the GM-021 Room decision, do them together if Room adopts). Rules apply at ingest (GM-047 hook) and retroactively via the existing retrain-propagation pathway.

**Acceptance criteria**
- [ ] Rule creation from message context in ≤2 taps
- [ ] Matching sender routes without classifier involvement (unit-tested precedence)
- [ ] Rules editable/deletable; deletion optionally re-runs classification on affected senders

**Files:** schema migration, rules table + DAO, classifier hook, UI sheet, settings management screen.

---

### GM-059 · Docs and screenshots refresh

| | |
|---|---|
| Type / Priority | Task / P2 |
| Estimate | S |
| Depends on | Best after GM-029/GM-031 land so screenshots show current UI |

**Problem.** README screenshots date from v1.2 (`README.md:37-41`: `Activities_View_1.2.jpg`, `Settings_View_1.2.jpg`). Since then the app gained the MVVM rewrite, search, swipe-delete, and a redesigned settings screen. First impressions of the repo undersell it. The backup filename promise (`GroupMessagingBackupV3`, README §Backup) stays accurate until schema v4 — fine, but note it in the docs so a future migration updates it.

**Fix.** Capture fresh screenshots on an emulator with realistic seeded data (use the synthetic generator from performance tests if handy), replace files in `Screenshots/`, update README references. While there: fold GM-003's wording fix in if GM-047 hasn't shipped.

**Acceptance criteria**
- [ ] Screenshots reflect the shipping UI at current version
- [ ] README build requirements match reality (JDK 21, platform 36 after GM-001)
- [ ] Any doc claims verified against code in the same PR

**Files:** `Screenshots/*`, `README.md`.

---

## Roadmap: suggested order of attack

| Phase | Tickets | Theme | Rough size |
|---|---|---|---|
| 0 — Compliance & truth | GM-001, GM-002, GM-003, GM-007, GM-016 | Unblock Play, fix breakage, honest README, current deps, kill the jank | Days |
| 1 — Build health | GM-004, GM-005, GM-006, GM-008, GM-009, GM-010, GM-011, GM-043 | Catalog, DSL, repos, mockito 5, Java 17, CI sanity | ~1 week |
| 2 — Correctness | GM-022, GM-023, GM-024, GM-025, GM-026, GM-027, GM-014, GM-015, GM-040 | Real bugs, signing, proguard, test ceiling | ~1 week |
| 3 — Architecture | GM-017, GM-018, GM-019, GM-020, GM-028, GM-035 | Types, repository, result API, classifier, hygiene, strings | 1–2 weeks |
| 4 — Experience | GM-029, GM-030, GM-031, GM-032, GM-033, GM-037, GM-041, GM-042, GM-050, GM-059 | Dark mode, Material, UI tests, static analysis, confidence | Ongoing |
| 5 — Product bets | GM-047, GM-048, GM-049, GM-051, GM-052 | Receiver, notifications, search, backup automation, onboarding | Weeks |
| 6 — Later | GM-012, GM-013, GM-021, GM-034, GM-036, GM-038, GM-039, GM-044, GM-045, GM-046, GM-053…GM-058 | Scale decisions, polish, big features | As capacity allows |

Two sequencing rules worth keeping: GM-017 before GM-021 (never migrate an untyped layer), and GM-035 before GM-055 (never translate literals).

---

## Appendix A — Version verification log

Resolved live on 2026-08-26 from `dl.google.com/android/maven2/*/maven-metadata.xml` and `search.maven.org`:

```
androidx.appcompat:appcompat         -> 1.8.0        (project: 1.6.1)
com.google.android.material:material  -> 1.14.0      (project: 1.11.0)
androidx.recyclerview:recyclerview   -> 1.4.0        (project: 1.3.2)
androidx.preference:preference       -> 1.2.1        (project: 1.2.1  current)
androidx.lifecycle:lifecycle-*       -> 2.11.0       (project: 2.11.0 current)
androidx.test:core/runner/rules      -> 1.7.0        (project runner/rules: 1.5.x)
androidx.test.espresso:espresso-core -> 3.7.0        (project: 3.5.1)
junit:junit                          -> 4.13.2       (project: 4.13.2 current)
org.mockito:mockito-core             -> 5.18.0       (project: 4.11.0)
org.robolectric:robolectric          -> 4.16.x       (project: 4.16.1 current)
commons-collections4                 -> 4.5.0        (project: 4.4)
kotlin-stdlib                        -> 2.2.0        (n/a — staying Java, see note)
Gradle                               -> wrapper 9.7.1; AGP 9.3 minimum 9.5.0 (current)
AGP                                  -> 9.3.1 stable Jul 2026 (project: 9.3.1 current)
AGP 9.3 max supported API            -> 37 (API 36 fine)
```

Note on language: this audit planned an incremental Kotlin migration path; the maintainer chose to stay pure Java. That decision is sound for a 17-class codebase with this test coverage. Java 17 language features (GM-006) capture most of the ergonomics, and Error Prone (GM-041) substitutes for Kotlin's null safety on the highest-value checks. Revisit only if Room + coroutines adoption (GM-021) ever makes async restructuring painful.

## Appendix B — Sources

- AGP 9.3.0/9.3.1 release notes — developer.android.com/build/releases/agp-9-3-0-release-notes (max API 37, Gradle minimums)
- AGP ↔ Studio/API compatibility — developer.android.com/build/releases/about-agp
- Play target API requirements — support.google.com/googleplay/android-developer/answer/11926878 (API 36 from Aug 31, 2026; extension to Nov 1, 2026 possible)
- Google Maven metadata and Maven Central search API, queried 2026-08-26
- Repo evidence: full-source audit of README.md, BASELINE.md, docs/, all build files, .github/workflows/, all 17 main-source and 14 test files, and every layout/values resource; specific file:line citations appear throughout
