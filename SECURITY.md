# Security policy

## Reporting a vulnerability

Do not open a public issue for a security problem. Use GitHub's private
vulnerability reporting on `xRahul/GroupingMessages`:

<https://github.com/xRahul/GroupingMessages/security/advisories/new>

Include the app version, Android version, device, reproduction steps, and the
smallest message/DB fixture that shows the problem. Do not attach a real inbox
backup.

## Supported versions

The latest published release receives security fixes. Older releases are not
maintained.

## Data and threat model

Grouping Messages processes SMS locally. It does not send, modify, block, or
upload messages.

**Stored data:** message body and sender address, contact display names, category
names and colors, read state, the classifier's exemplar rows, and the local
SQLite database.

**Where it lives:** the app's private internal storage, protected by Android's
app sandbox and file-based encryption. OS backup is disabled
(`android:allowBackup="false"`).

**What leaves the device:** nothing by default. The update check against GitHub is
**off by default**; when the user enables it in Settings, the app sends a HEAD request
to the GitHub releases page. It sends no message data. There is no analytics, crash
reporting, advertising, account, or sync service.

**Backups:** the export/import feature copies the SQLite database through the system
file picker. The default export is plaintext and contains every stored message in
plain text; treat it as sensitive and do not put it in cloud storage or send it to
anyone you do not trust. A passphrase-protected export is shipped instead when the
user sets a passphrase (container format owned by
[ARCHITECTURE](docs/ARCHITECTURE.md#backup-format)). Plaintext remains the default
only when no passphrase is supplied, and plaintext import requires an explicit
modal confirmation.

## Security properties

- All SMS screens are `exported="false"`; only the launcher activity is exported.
- The `FileProvider` is `exported="false"` and grants read access per share.
- No `WebView`, JavaScript bridge, dynamic code loading, or reflection-driven
  plugin surface.
- No analytics or third-party tracker SDKs.
- No SMS content is intentionally logged. If you find a log line containing a
  message body or sender, report it as a vulnerability.
- Database queries use parameterized selections for user-controlled values.

## Update-check endpoint allowlist

The opt-in update check sends a HEAD request to
`https://github.com/xRahul/GroupingMessages/releases/latest`
(`R.string.latest_release_url`, `res/values/strings.xml`). Redirects are not
followed automatically. The initial URL must exactly match the recorded
endpoint path, and the single redirect `Location` hop is accepted only when
it matches the code constants in `vm/SettingsViewModel.java`:
`ALLOWED_REDIRECT_SCHEME` (`https`), `ALLOWED_REDIRECT_HOST` (`github.com`),
`ALLOWED_REDIRECT_PATH_PREFIX` (`/xRahul/GroupingMessages/releases/tag/`),
with no port, no user-info, a non-empty tag segment, and no `.`/`..` path
segments (`isAllowedUpdateEndpoint` / `isTrustedReleaseUrl`, enforced in
`SettingsViewModel.resolveRedirect`). A non-matching hop aborts the check
with `VersionState.UNTRUSTED_URL`; an HTTP status of 400 or above aborts
with `VersionState.HTTP_ERROR`. No other host or scheme is trusted.

## At-rest encryption decision

SQLCipher for the live database is rejected by default. Android file-based
encryption, the app sandbox, and `android:allowBackup="false"` protect the
database at rest on a locked device; SQLCipher would change the database
file format, migration, backup/restore path, and F-Droid reproducibility.
The shipped passphrase-protected backup container (`data/backup/BackupCrypto.java`)
covers exported files instead. Revisit this decision only if protecting
data on rooted devices becomes a product requirement — a rooted device is
currently an accepted risk (see Known limitations) — and then only as its
own migration project with a tested restore path.

## Privacy and deletion

Message content never leaves the device except in a backup file the user
explicitly exports through the system file picker. Deleting the app
data (or uninstalling) destroys the local database; there is no server
copy to delete and no account to close. Exported backup files are the
user's responsibility once written.

## Known limitations

- The database is not encrypted at rest beyond Android's device encryption. A
  rooted device or an ADB backup can read it.
- The default backup file is plaintext. The user chooses its destination and must
  protect it. Passphrase-protected export writes the encrypted container
  instead (see [ARCHITECTURE](docs/ARCHITECTURE.md#backup-format)).
- The update check is opt-in and validates the redirect host, but it still reveals app
  use to GitHub when enabled.
- The app is not a default SMS handler and does not claim Play Store SMS
  eligibility.
- F-Droid builds are produced from the same source tag but signed with F-Droid's
  key unless reproducible builds and developer-signed publishing are enabled.
  Verify the signer before installing a build from a third party.
