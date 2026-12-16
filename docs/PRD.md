# Product Requirements Document (PRD)

This document is the product source of truth. Technical design lives in
[TD](TD.md); code architecture lives in [ARCHITECTURE](ARCHITECTURE.md).

## 1. Purpose and overview

Grouping Messages is a local-only Android SMS organizer. It imports SMS from
the system inbox, categorizes them on-device into user-defined categories,
and learns from user corrections. No message content leaves the device.

## 2. Users and scope

- One user, one device, their own SMS inbox and their own trained model.
- Distribution targets stores that allow read-only SMS access, because the
  app never sends, modifies, or blocks SMS.
- Minimum Android: API 24 (build.gradle:minSdkVersion). Target/compile:
  API 36 (build.gradle:targetSdkVersion). Platform policy:
  [PLATFORM](PLATFORM.md).

## 3. Flows

### F1 First run and permissions

`MainActivity` requests SMS permission on first run. Denial routes to a
recovery path with an Open-settings action instead of looping or crashing
(app/src/main/java/in/rahulja/groupingmessages/MainActivity.java:showPermissionRecovery). Contacts permission is optional and
is requested independently after the SMS grant; without it, sender display
falls back to the raw address.

### F2 Inbox sync

Opening the app syncs the system inbox (`CategoriesViewModel.syncLatestSms`
in `vm/CategoriesViewModel.java:syncLatestSms`). Rows import exactly once
across repeated syncs, including rows that share a timestamp and rows whose
provider id is null (`data/provider/ExternalContentBridge.java:getLatestSmsFromInbox` and
the keyset loop in `ExternalContentBridge`).

### F3 Categories

`MainActivity` lists categories with unread/read counts. The user can add,
rename, recolor, hide, and delete categories. Deleting a category reassigns
its messages to Unknown and hides the category in one atomic transaction;
the seeded Unknown category itself can never be deleted or hidden
(`data/db/CategoryDao.java:deleteCategory`).

### F4 Message list and search

`SmsActivity` shows the messages of one category (or all messages), paged
deterministically with a keyset cursor (`data/db/SmsDao.java:getVisibleByCategoryPage`).
Search matches message text, sender address, and contact name within the
current scope
(app/src/main/java/in/rahulja/groupingmessages/SmsActivity.java:onSearchQueryChanged).

### F5 Training by correction

Moving a message to a category with `ChangeCategoryActivity` trains the
model: the activity returns the chosen category
(app/src/main/java/in/rahulja/groupingmessages/ChangeCategoryActivity.java:returnResult),
`SmsActivity` applies it through the training path, the message becomes
an exemplar and similar stored messages follow the correction
(app/src/main/java/in/rahulja/groupingmessages/training/SmsTrainer.java:retrainExistingSms).

### F6 Review unclassified

`SmsActivity` offers a review queue of unclassified messages with a
suggested category. Scoring renders in bounded chunks so the first chunk
appears while the rest still scores
(`training/SmsTrainer.java:suggestCategoriesChunked`, consumed in `SmsActivity`).

### F7 Delete and undo

Swipe-delete in `SmsActivity` routes through the durable undo path:
`SmsListViewModel.swipeDelete` in `vm/SmsListViewModel.java:swipeDelete`
hides or deletes and keeps a restorable snapshot until its deadline.
Visible equivalents (overflow and long-press Delete/Undo) dispatch the
same path (`SmsActivity.onSmsRemovedByUser`).

### F8 Settings, backup, and update check

`SettingsActivity` hosts backup export/import and the opt-in update check.
Export writes a user-chosen file (plaintext by default, passphrase-protected
when the user sets a passphrase); plaintext import requires an explicit
modal confirmation (`SettingsFragment.java:requiresPlaintextImportConfirmation`).
The update check is off by default and only ever contacts the recorded
release endpoint (see [SECURITY](../SECURITY.md)).

## 4. Requirements

| ID | Requirement | Acceptance | Flow |
|---|---|---|---|
| R1 | SMS permission required; denial recovers, never loops | Denied-once and rationale-cancel reach the Open-settings recovery | F1 |
| R2 | Inbox import is exactly-once across repeated syncs | Shared-timestamp and null-provider rows land once; a failed row is retried next sync | F2 |
| R3 | Categories are user-owned; Unknown is permanent | Delete is atomic across reassignment and hide; Unknown delete/hide refused | F3 |
| R4 | Lists and search stay responsive on large inboxes | Paged queries return disjoint, complete pages; review first chunk renders before scoring completes | F4, F6 |
| R5 | Corrections retrain and report honestly | Retrain reports succeeded vs skipped counts; failures are visible, never silent | F5 |
| R6 | Delete is undoable within its deadline, via swipe or visible controls | Undo after process restart works before the deadline; expiry purges exactly once | F7 |
| R7 | Backup is explicit and validated before it can replace data | Plaintext import needs modal confirmation; invalid candidates are rejected pre-install | F8 |
| R8 | No message content leaves the device by default | Update check off by default; no analytics, crash reporting, sync, or logging of SMS content | F8 |

## 5. Permissions, privacy, and data requirements

- `READ_SMS` is required to import and categorize. `READ_CONTACTS` only
  decorates sender display. `INTERNET` exists only for the opt-in update
  check. Rationale table: [README](../README.md#permissions-rationale).
- All reading, training, and categorization runs on-device. Contact names
  are resolved at runtime and are not stored in the database.
- Backups are sensitive: a plaintext backup contains every stored message.
  The export surface must say so, and import must gate plaintext files
  behind an explicit confirmation (F8).

## 6. Platform and release requirements

- Release artifacts come from a version tag; the version formula itself is
  owned by [TD7](TD.md#td7-versioning) and restated nowhere here.
- The signed release APK and its checksum are the release assets. No debug
  APK is attached to a release (decision recorded in
  [TD6](TD.md#td6-cicd-and-workflows)).
- Platform targeting decisions (including the Android 17 stance) are owned by
  [PLATFORM](PLATFORM.md); release procedure by [RELEASING](RELEASING.md).

## 7. Non-goals

- Sending, composing, modifying, or blocking SMS.
- **Sender rules:** there is no per-sender auto-assignment ("always use
  this category for this sender") in current scope. Categorization is
  content-trained only.
- Becoming the default SMS handler, or promising instant OTP handling.
- Cloud sync, accounts, analytics, ads, or crash reporting.
- Targeting Google Play's restricted SMS policy.
- Background or real-time ingestion; import happens when the app opens.
- Room, Paging, or WorkManager adoption (deferred; criteria in
  [TD9](TD.md#td9-deferred-decisions)).

## 8. Acceptance and verification

- Unit tests must pass before signing; the verification matrix, including
  what Gate L does and does not claim, is owned by
  [TD8](TD.md#td8-verification-matrix).
- Documentation figures are machine-checked by
  [check_docs.py](../scripts/check_docs.py) in CI.
- Release verification (two identical unsigned builds, signing, checksums)
  is specified in [RELEASING](RELEASING.md) and [TD6](TD.md#td6-cicd-and-workflows).
