# Grouping Messages

[![CI](https://github.com/xRahul/GroupingMessages/actions/workflows/ci.yml/badge.svg)](https://github.com/xRahul/GroupingMessages/actions/workflows/ci.yml)
[![Instrumented Tests](https://github.com/xRahul/GroupingMessages/actions/workflows/instrumented.yml/badge.svg)](https://github.com/xRahul/GroupingMessages/actions/workflows/instrumented.yml)
[![GitHub license](https://img.shields.io/github/license/xRahul/GroupingMessages.svg)](https://github.com/xRahul/GroupingMessages/blob/master/LICENSE)
[![GitHub issues](https://img.shields.io/github/issues/xRahul/GroupingMessages.svg)](https://github.com/xRahul/GroupingMessages/issues)
[![Releases](https://img.shields.io/github/release/xRahul/GroupingMessages.svg)](https://github.com/xRahul/GroupingMessages/releases/latest)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/xRahul/GroupingMessages/badge)](https://scorecard.dev/viewer/?uri=github.com/xRahul/GroupingMessages)

An Android app that automatically categorizes your SMS into categories of your choice.

- **Minimum supported Android:** 7.0 Nougat (API 24) (build.gradle:minSdkVersion)
- **Target/compile SDK:** Android 16 (API 36) (build.gradle:targetSdkVersion)
- **Build JDK:** 21

Every trained model is user specific: the app learns from the messages you move into
categories, so each user's categorization fits their own inbox. It needs some training at
the beginning, and it keeps learning every time you correct a message's category.

All SMS processing happens **on-device** — there are no external APIs involved in reading,
training, or categorizing messages (see [Privacy](#privacy)).

## Features

- Categorizes SMS from your inbox when you open the app, using a hybrid on-device
  classifier (word TF-IDF cosine + character-trigram similarity, see
  [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md))
- User-defined categories with colors; Unknown fallback for unclassified messages
- Training: move a message to the right category and similar future messages follow;
  re-training can propagate a correction to already-stored similar messages
- Per-category read/unread counts and mark-all-read
- Search within a category or across all categories by message text, sender or
  contact name
- Review unclassified messages with a suggested category and one-tap training
- Batch move, mark-read and delete from a long-press selection
- Dark mode via the system DayNight theme
- Configurable similarity mode (balanced / words only / characters only / legacy
  Levenshtein) and threshold in Settings
- Database backup and restore through the system file picker, with optional
  passphrase encryption
- Opt-in update check against GitHub releases (the app's only network call)

## Screenshots

![Categories](fastlane/metadata/android/en-US/phoneScreenshots/1.png)

![Messages](fastlane/metadata/android/en-US/phoneScreenshots/2.png)

![Settings](fastlane/metadata/android/en-US/phoneScreenshots/3.png)

## Building

This section is the sole build-command owner; other docs link here.

Requirements:

- JDK 21 (Temurin recommended)
- Android SDK with platform 36 (Gradle downloads the rest via the wrapper)

```bash
./gradlew assembleDebug        # debug APK
./gradlew lintDebug            # Android lint
./gradlew testDebugUnitTest    # JVM unit tests (Robolectric)
./gradlew connectedDebugAndroidTest  # instrumented tests (device/emulator required)
```

## Releasing

A release is built from an existing annotated tag `vX.Y.Z`. The tag is the only source
of truth; the version formula is owned by [TD7](docs/TD.md#td7-versioning)
and is not restated here.

```bash
git tag -a v1.7.0 -m "Grouping Messages 1.7.0"
git push origin v1.7.0
```

You can also run **Release -> Run workflow** and pick `patch`, `minor`, or `major`.
That bumps the version, updates the F-Droid recipe, commits, tags, and builds.

The release workflow runs unit tests and lint, builds the unsigned APK twice to confirm
the output is reproducible, signs it from the repository secrets, verifies the
signature and manifest, and uploads the signed release APK and its checksum to the
GitHub release. No debug APK is attached to a release. See
[docs/RELEASING.md](docs/RELEASING.md) and [TD6](docs/TD.md#td6-cicd-and-workflows).

## Store distribution

- **F-Droid:** metadata is in [`metadata/in.rahulja.groupingmessages.yml`](metadata/in.rahulja.groupingmessages.yml).
  F-Droid builds from the same tagged source.
- **IzzyOnDroid:** uses the signed APK attached to the GitHub release.
- **Google Play:** not targeted. Play restricts SMS permissions to default handlers or
  approved exceptions; this app is read-only and is not a default SMS handler.

Fastlane metadata lives in `fastlane/metadata/android/en-US/` and is validated by the
store workflow.

## Permissions rationale

| Permission | Why it is needed |
|---|---|
| `READ_SMS` | Read inbox messages to import them into the local database and categorize them. Nothing is ever sent anywhere. **Required.** |
| `READ_CONTACTS` | Show a contact's display name instead of a bare number. **Optional**; the app works without it. |
| `INTERNET` | One purpose only: the opt-in update check against `github.com/xRahul/GroupingMessages/releases/latest`. Off by default. |

## Privacy

- All SMS reading, cleaning, training, and categorization runs entirely on-device.
- Message content never leaves your phone. There is no analytics, no crash reporting,
  and no sync service.
- The **only** outbound network request is the update check. It is disabled by default;
  when enabled, it fetches the GitHub release redirect and sends no message data.
- OS-level auto-backup of app data is disabled (`allowBackup="false"`, extraction rules
  exclude cloud backup and device transfer).
- SMS content is never written to logcat.

## Backup & export

Settings exports a consistent copy of the SQLite database to a destination you choose in
the system file picker. A plaintext backup contains every stored SMS, sender address and
category; set a passphrase on the export screen to write the encrypted container
instead, and expect an explicit confirmation before importing a plaintext backup.
Contact names are resolved at runtime and are not stored in the
database. Import validates the candidate on a scratch copy before replacing the live
database; an encrypted backup prompts for its passphrase. See
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#backup-format) for the format and
[TD5](docs/TD.md#td5-backup-and-restore) for the import sequence.

## License

[Apache License 2.0](LICENSE)
