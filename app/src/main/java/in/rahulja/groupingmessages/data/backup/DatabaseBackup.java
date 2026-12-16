package in.rahulja.groupingmessages.data.backup;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.function.LongSupplier;

/**
 * Exports and imports the application database file to/from external storage.
 *
 * <p>Both operations swap the live database file, so each one holds {@code synchronized
 * (AppDatabase.class)} for its entire duration: the DB is closed for the whole swap and must have
 * no in-flight readers (see the contract documented on {@link AppDatabase#get(Context)}).
 */
public final class DatabaseBackup {

  private static final String TAG = "GM/DatabaseBackup";

  /** Backup file name inside {@link Context#getExternalFilesDir(String)}. */
  public static final String BACKUP_DB_PATH =
      "GroupMessagingBackupV" + DatabaseContract.DATABASE_VERSION;

  private static final String TMP_SUFFIX = ".tmp";
  private static final String WAL_SUFFIX = "-wal";
  private static final String SHM_SUFFIX = "-shm";
  private static final String SQLITE_HEADER = "SQLite format 3\u0000";
  private static final byte[] MAGIC_V1_BYTES = {'G', 'M', 'B', 'K', '1'};
  private static final byte[] MAGIC_V2_BYTES = {'G', 'M', 'B', 'K', '2'};
  private static final int PEEK_BYTES = 100;
  private static final long BASE_IMPORT_BOUND_BYTES = 16L * 1024 * 1024;

  /** Test seam: overrides usable-space reporting during counted import copy. */
  static volatile LongSupplier usableSpaceProbe;

  /**
   * The candidate was already renamed over the live file (install succeeded) but reopening the
   * database afterwards failed. Distinct from an import failure: the backup IS installed, so
   * callers must not report failure or invite a re-import over it.
   */
  public static final class InstalledButCouldNotOpenException extends IOException {
    public InstalledButCouldNotOpenException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  private enum ImportKind {
    PLAIN,
    LEGACY_ENCRYPTED,
    V2_ENCRYPTED
  }

  private DatabaseBackup() {}

  /**
   * Overwrites the live database with the backup file.
   *
   * @throws IOException if external storage is unavailable or copying fails; the live database may
   *     then be closed but its previous content stays intact
   */
  public static void importDb(Context context) throws IOException {
    // Hold the AppDatabase lock for the whole copy+install so the first-open
    // orphan sweep in AppDatabase.get() can never delete the temp mid-copy.
    synchronized (AppDatabase.class) {
      importDbLocked(context);
    }
  }

  private static void importDbLocked(Context context) throws IOException {
    File sd = context.getExternalFilesDir(null);
    File backupDB = new File(sd, BACKUP_DB_PATH);
    if (!backupDB.isFile()) {
      throw new IOException("Backup file missing: " + backupDB.getAbsolutePath());
    }

    File currentDB = context.getDatabasePath(DatabaseContract.DATABASE_NAME);
    File tmp = importContainerTmp(currentDB);
    try {
      verifySqliteHeader(backupDB);
      copyFile(backupDB, tmp);
      validateBackup(tmp);
      installCandidate(context, tmp, currentDB);
    } catch (InstalledButCouldNotOpenException e) {
      Log.e(TAG, "backup installed but could not open: " + e);
      throw e;
    } catch (IOException e) {
      Log.e(TAG, "import failed: " + e);
      throw e;
    } finally {
      cleanupImportTemps(tmp, importPlainTmp(currentDB));
    }
  }

  /**
   * Writes a consistent copy of the live database to {@code out}. The caller owns the stream. The
   * destination is usually a Storage Access Framework document chosen by the user.
   */
  public static void exportTo(Context context, OutputStream out) throws IOException {
    synchronized (AppDatabase.class) {
      SQLiteDatabase db = AppDatabase.get(context);
      checkpoint(db);
      AppDatabase.close(context);

      File currentDB = context.getDatabasePath(DatabaseContract.DATABASE_NAME);
      try (FileInputStream in = new FileInputStream(currentDB)) {
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
          out.write(buffer, 0, read);
        }
        out.flush();
      } catch (IOException e) {
        Log.e(TAG, "export failed: " + e);
        throw e;
      }
    }
  }

  /**
   * Writes the live database as an encrypted container. The caller owns the stream. Keep the
   * passphrase in memory only; it is never written to disk.
   */
  public static void exportEncryptedTo(Context context, OutputStream out, char[] passphrase)
      throws IOException {
    synchronized (AppDatabase.class) {
      SQLiteDatabase db = AppDatabase.get(context);
      checkpoint(db);
      AppDatabase.close(context);

      File currentDB = context.getDatabasePath(DatabaseContract.DATABASE_NAME);
      try (FileInputStream in = new FileInputStream(currentDB)) {
        try {
          BackupCrypto.encrypt(in, out, passphrase);
        } catch (GeneralSecurityException e) {
          throw new IOException("Backup encryption failed", e);
        }
      } catch (IOException e) {
        Log.e(TAG, "encrypted export failed: " + e);
        throw e;
      }
    }
  }

  /**
   * Installs a database from {@code in} after validating it on a scratch copy. The live database is
   * not touched until validation passes. Accepts plaintext SQLite for backward compatibility and
   * the encrypted container when a passphrase is supplied.
   */
  public static void importFrom(Context context, InputStream in) throws IOException {
    importFrom(context, in, null);
  }

  public static void importFrom(Context context, InputStream in, char[] passphrase)
      throws IOException {
    // Same lock as the first-open orphan sweep (AppDatabase.get): the counted
    // copy and decrypt below write the very temp files the sweep deletes, so
    // the whole import runs under synchronized(AppDatabase.class). Readers
    // block on AppDatabase.get() for the duration; installCandidate and
    // AppDatabase.get() re-enter the lock on this thread.
    synchronized (AppDatabase.class) {
      importFromLocked(context, in, passphrase);
    }
  }

  private static void importFromLocked(Context context, InputStream in, char[] passphrase)
      throws IOException {
    File currentDB = context.getDatabasePath(DatabaseContract.DATABASE_NAME);
    File container = importContainerTmp(currentDB);
    File plain = importPlainTmp(currentDB);
    try {
      long liveBytes = currentDB.isFile() ? currentDB.length() : 0L;
      File usableDir = currentDB.getParentFile();
      // Free-space snapshot at copy start, immobile for the whole copy: the
      // copy may never eat into the last 10% of space free at snapshot time.
      long freeAtStart = usableSpace(usableDir);
      long freeThreshold = freeAtStart - freeAtStart / 10;

      // Peek first: classify the candidate and (for plaintext) validate the
      // SQLite header fields before any bulk copy happens.
      byte[] peek = new byte[PEEK_BYTES];
      int peekCount = readUpTo(in, peek);
      ImportKind kind;
      long declaredBytes;
      long boundBytes;
      if (startsWith(peek, peekCount, MAGIC_V2_BYTES)) {
        kind = ImportKind.V2_ENCRYPTED;
        declaredBytes = peekCount >= 17 ? readBe64(peek, 9) : -1L;
        boundBytes = Math.max(4 * liveBytes + BASE_IMPORT_BOUND_BYTES, Math.max(declaredBytes, 0L));
      } else if (startsWith(peek, peekCount, MAGIC_V1_BYTES)) {
        // Legacy container carries no declared length: free-space bound only.
        kind = ImportKind.LEGACY_ENCRYPTED;
        declaredBytes = -1L;
        boundBytes = -1L;
      } else {
        kind = ImportKind.PLAIN;
        declaredBytes = parsePlaintextPeek(peek, peekCount, "Invalid plaintext backup header");
        boundBytes = Math.max(4 * liveBytes + BASE_IMPORT_BOUND_BYTES, declaredBytes);
      }

      long counted =
          countedCopy(in, container, peek, peekCount, boundBytes, freeThreshold, usableDir);

      File databaseToInstall;
      if (kind == ImportKind.PLAIN) {
        if (counted != declaredBytes) {
          throw new IOException(
              "Plaintext backup truncated or corrupt: header declares "
                  + declaredBytes
                  + " bytes but got "
                  + counted);
        }
        databaseToInstall = container;
      } else {
        // Length-before-password classification for v-next containers.
        if (kind == ImportKind.V2_ENCRYPTED) {
          if (declaredBytes < 0) {
            throw new BackupCrypto.TruncatedBackupException(
                "Encrypted backup is truncated: header incomplete");
          }
          long actualBytes = container.length();
          if (actualBytes < declaredBytes) {
            throw new BackupCrypto.TruncatedBackupException(
                "Encrypted backup is truncated: expected "
                    + declaredBytes
                    + " bytes but got "
                    + actualBytes);
          }
          if (actualBytes > declaredBytes) {
            throw new IOException(
                "Encrypted backup corrupt: length mismatch (expected "
                    + declaredBytes
                    + ", got "
                    + actualBytes
                    + ")");
          }
        }
        if (passphrase == null || passphrase.length == 0) {
          throw new IOException("This backup is encrypted; a passphrase is required");
        }
        try (FileInputStream encryptedIn = new FileInputStream(container);
            FileOutputStream decrypted = new FileOutputStream(plain)) {
          BackupCrypto.decrypt(encryptedIn, decrypted, passphrase);
        } catch (BackupCrypto.TruncatedBackupException e) {
          throw e;
        } catch (GeneralSecurityException e) {
          throw new IOException(
              kind == ImportKind.V2_ENCRYPTED
                  ? "Wrong passphrase or corrupt encrypted backup"
                  : "Wrong passphrase or truncated or corrupt encrypted backup",
              e);
        }
        verifyPlaintextPeekFile(plain);
        databaseToInstall = plain;
      }

      validateBackup(databaseToInstall);
      installCandidate(context, databaseToInstall, currentDB);
    } catch (InstalledButCouldNotOpenException e) {
      Log.e(TAG, "backup installed but could not open: " + e);
      throw e;
    } catch (IOException e) {
      Log.e(TAG, "import failed: " + e);
      throw e;
    } finally {
      // Quiet on every path (IOException or RuntimeException): cleanup after a
      // successful rename must never turn success into a reported failure.
      cleanupImportTemps(container, plain);
    }
  }

  static File importContainerTmp(File liveDb) {
    return new File(liveDb.getPath() + ".import.tmp");
  }

  static File importPlainTmp(File liveDb) {
    return new File(liveDb.getPath() + ".import.plain.tmp");
  }

  /** Startup sweep of orphaned import temps left by a killed predecessor. */
  public static void sweepImportOrphans(Context context) {
    try {
      File liveDb = context.getDatabasePath(DatabaseContract.DATABASE_NAME);
      cleanupImportTemps(importContainerTmp(liveDb), importPlainTmp(liveDb));
    } catch (RuntimeException e) {
      Log.e(TAG, "import orphan sweep failed: " + e);
    }
  }

  /**
   * Deletes import temp files (and their sidecars) without ever throwing, so a cleanup failure
   * after a successful rename cannot mask the install result.
   */
  static void cleanupImportTemps(File container, File plain) {
    deleteQuietly(container);
    deleteQuietly(plain);
    if (container != null) {
      deleteQuietly(sidecar(container, WAL_SUFFIX));
      deleteQuietly(sidecar(container, SHM_SUFFIX));
    }
    if (plain != null) {
      deleteQuietly(sidecar(plain, WAL_SUFFIX));
      deleteQuietly(sidecar(plain, SHM_SUFFIX));
    }
  }

  private static void deleteQuietly(File file) {
    try {
      if (file != null && file.exists() && !file.delete()) {
        Log.e(TAG, "Could not delete " + file.getAbsolutePath());
      }
    } catch (RuntimeException e) {
      Log.e(TAG, "Could not delete " + file);
    }
  }

  private static long usableSpace(File dir) {
    LongSupplier probe = usableSpaceProbe;
    if (probe != null) {
      return probe.getAsLong();
    }
    return dir == null ? 0L : dir.getUsableSpace();
  }

  private static int readUpTo(InputStream in, byte[] buffer) throws IOException {
    int offset = 0;
    while (offset < buffer.length) {
      int read = in.read(buffer, offset, buffer.length - offset);
      if (read < 0) {
        break;
      }
      offset += read;
    }
    return offset;
  }

  private static boolean startsWith(byte[] bytes, int count, byte[] prefix) {
    if (count < prefix.length) {
      return false;
    }
    for (int i = 0; i < prefix.length; i++) {
      if (bytes[i] != prefix[i]) {
        return false;
      }
    }
    return true;
  }

  private static long readBe64(byte[] bytes, int offset) {
    long value = 0;
    for (int i = 0; i < 8; i++) {
      value = (value << 8) | (bytes[offset + i] & 0xFFL);
    }
    return value;
  }

  /**
   * Validates the first 100 bytes of a plaintext SQLite candidate and returns the declared file
   * size: pageSize (BE u16 @16, 1 means 65536) times pageCount (BE u32 @28). Invalid magic, page
   * size, or page count aborts.
   */
  private static long parsePlaintextPeek(byte[] peek, int count, String errorPrefix)
      throws IOException {
    if (count < PEEK_BYTES) {
      throw new IOException(errorPrefix + ": only " + count + " bytes available");
    }
    if (!SQLITE_HEADER.equals(new String(peek, 0, 16, StandardCharsets.UTF_8))) {
      throw new IOException(errorPrefix + ": not a SQLite database");
    }
    int rawPageSize = ((peek[16] & 0xFF) << 8) | (peek[17] & 0xFF);
    long pageSize = rawPageSize == 1 ? 65536L : rawPageSize;
    if (pageSize < 512 || pageSize > 65536 || (pageSize & (pageSize - 1)) != 0) {
      throw new IOException(errorPrefix + ": invalid page size " + rawPageSize);
    }
    long pageCount =
        ((peek[28] & 0xFFL) << 24)
            | ((peek[29] & 0xFFL) << 16)
            | ((peek[30] & 0xFFL) << 8)
            | (peek[31] & 0xFFL);
    if (pageCount == 0) {
      throw new IOException(errorPrefix + ": zero page count");
    }
    return pageSize * pageCount;
  }

  /** Post-decrypt scratch gate: decrypted plaintext must pass the header peek. */
  private static void verifyPlaintextPeekFile(File file) throws IOException {
    byte[] peek = new byte[PEEK_BYTES];
    int count;
    try (FileInputStream in = new FileInputStream(file)) {
      count = readUpTo(in, peek);
    }
    parsePlaintextPeek(peek, count, "Decrypted backup header mismatch");
  }

  /**
   * Copies {@code in} to {@code dest} (after the already-read {@code prefix}), counting bytes and
   * aborting mid-copy when the size bound is exceeded or usable space drops below the snapshot
   * threshold.
   */
  private static long countedCopy(
      InputStream in,
      File dest,
      byte[] prefix,
      int prefixCount,
      long boundBytes,
      long freeThresholdBytes,
      File usableDir)
      throws IOException {
    long total = 0;
    try (FileOutputStream out = new FileOutputStream(dest)) {
      if (prefixCount > 0) {
        out.write(prefix, 0, prefixCount);
        total += prefixCount;
        checkCopyLimits(total, boundBytes, freeThresholdBytes, usableDir);
      }
      byte[] buffer = new byte[8192];
      int read;
      while ((read = in.read(buffer)) != -1) {
        out.write(buffer, 0, read);
        total += read;
        checkCopyLimits(total, boundBytes, freeThresholdBytes, usableDir);
      }
      out.flush();
      out.getFD().sync();
    }
    return total;
  }

  private static void checkCopyLimits(
      long total, long boundBytes, long freeThresholdBytes, File usableDir) throws IOException {
    if (boundBytes >= 0 && total > boundBytes) {
      throw new IOException(
          "Backup exceeds maximum allowed size: " + total + " bytes > " + boundBytes + " bytes");
    }
    if (usableSpace(usableDir) < freeThresholdBytes) {
      throw new IOException("Insufficient free space for backup import");
    }
  }

  /**
   * Runs {@code PRAGMA wal_checkpoint(TRUNCATE)} on the candidate file. A busy or incomplete
   * checkpoint aborts the install before the live DB is touched.
   */
  static void checkpointCandidate(File candidate) throws IOException {
    try (SQLiteDatabase db =
        SQLiteDatabase.openDatabase(
            candidate.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE)) {
      try (Cursor cursor = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
        if (!cursor.moveToFirst()) {
          return;
        }
        int busy = cursor.getInt(0);
        long logFrames = cursor.getColumnCount() > 1 ? cursor.getLong(1) : 0L;
        long checkpointed = cursor.getColumnCount() > 2 ? cursor.getLong(2) : logFrames;
        if (busy != 0 || checkpointed < logFrames) {
          throw new IOException(
              "Backup wal_checkpoint busy/incomplete (busy="
                  + busy
                  + ", checkpointed="
                  + checkpointed
                  + "/"
                  + logFrames
                  + "); live database untouched, retry");
        }
      }
    } catch (android.database.sqlite.SQLiteDatabaseLockedException e) {
      throw new IOException(
          "Backup wal_checkpoint busy (database is locked); " + "live database untouched, retry",
          e);
    } catch (android.database.sqlite.SQLiteException e) {
      throw new IOException("Backup wal_checkpoint failed", e);
    }
  }

  /**
   * Installs a validated candidate: checkpoint it, close the live DB, drop live WAL/SHM sidecars,
   * atomically rename the sibling over the live file, then reopen (the helper seed in onOpen runs
   * only after install).
   */
  private static void installCandidate(Context context, File candidate, File liveDb)
      throws IOException {
    checkpointCandidate(candidate);
    synchronized (AppDatabase.class) {
      AppDatabase.close(context);
      deleteIfExists(sidecar(liveDb, WAL_SUFFIX));
      deleteIfExists(sidecar(liveDb, SHM_SUFFIX));
      rename(candidate, liveDb);
    }
    // Literal success point is the rename above: from here on the backup is
    // installed, so a reopen failure is reported distinctly, never as an
    // import failure.
    try {
      AppDatabase.get(context);
    } catch (RuntimeException e) {
      throw new InstalledButCouldNotOpenException(
          "Backup installed but the database could not be opened after install", e);
    }
  }

  private static void checkpoint(SQLiteDatabase db) {
    try (Cursor cursor = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
      while (cursor.moveToNext()) {
        // Fully drain the checkpoint result row(s).
      }
    }
  }

  private static void validateBackup(File file) throws IOException {
    validateBackupFile(file);
  }

  /**
   * Raw readonly validation of a candidate backup against its declared schema version (supported
   * user_version 1..DATABASE_VERSION). Rejects foreign files missing a table, a per-version column,
   * or the pinned category _ID=1 row, naming the offending version/table/column. Column sets must
   * match the declared version exactly: future columns on an older-declared file are rejected by
   * name (extras listed), since installing one would brick-loop on duplicate-column ALTERs at
   * upgrade. Task 4 import sequencing calls this before any helper open or install.
   */
  public static void validateBackupFile(File file) throws IOException {
    verifySqliteHeader(file);
    try (SQLiteDatabase db =
        SQLiteDatabase.openDatabase(file.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
      int version = db.getVersion();
      if (version < 1 || version > DatabaseContract.DATABASE_VERSION) {
        throw new IOException(
            "Unsupported backup schema version: "
                + version
                + " (supported: 1.."
                + DatabaseContract.DATABASE_VERSION
                + ")");
      }
      try (Cursor cursor = db.rawQuery("PRAGMA integrity_check", null)) {
        if (!cursor.moveToFirst() || !"ok".equalsIgnoreCase(cursor.getString(0))) {
          throw new IOException("Backup failed SQLite integrity check");
        }
      }
      for (String table :
          new String[] {
            DatabaseContract.Sms.TABLE_NAME,
            DatabaseContract.Category.TABLE_NAME,
            DatabaseContract.Config.TABLE_NAME
          }) {
        try (Cursor cursor =
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                new String[] {table})) {
          if (!cursor.moveToFirst()) {
            throw new IOException("Backup is missing table: " + table);
          }
        }
        java.util.Set<String> actual = new java.util.HashSet<>();
        try (Cursor cursor = db.rawQuery("PRAGMA table_info(" + table + ")", null)) {
          while (cursor.moveToNext()) {
            actual.add(cursor.getString(1));
          }
        }
        String[] required = requiredColumns(table, version);
        for (String column : required) {
          if (!actual.contains(column)) {
            throw new IOException(
                "Backup schema v" + version + " missing column: " + table + "." + column);
          }
        }
        java.util.Set<String> requiredSet =
            new java.util.HashSet<>(java.util.Arrays.asList(required));
        java.util.List<String> extras = new java.util.ArrayList<>();
        for (String column : actual) {
          if (!requiredSet.contains(column)) {
            extras.add(table + "." + column);
          }
        }
        if (!extras.isEmpty()) {
          java.util.Collections.sort(extras);
          throw new IOException(
              "Backup schema v"
                  + version
                  + " has extra column(s) not in declared version: "
                  + String.join(", ", extras));
        }
      }
      try (Cursor cursor =
          db.rawQuery(
              "SELECT 1 FROM "
                  + DatabaseContract.Category.TABLE_NAME
                  + " WHERE "
                  + DatabaseContract.Category._ID
                  + " = 1",
              null)) {
        if (!cursor.moveToFirst()) {
          throw new IOException("Backup missing category _ID=1 (Unknown)");
        }
      }
    } catch (android.database.sqlite.SQLiteException e) {
      throw new IOException("Backup is not a valid SQLite database", e);
    }
  }

  private static String[] requiredColumns(String table, int version) {
    if (DatabaseContract.Sms.TABLE_NAME.equals(table)) {
      if (version >= 4) {
        return DatabaseContract.Sms.KEY_ARRAY;
      }
      if (version >= 2) {
        return DatabaseContract.Sms.KEY_ARRAY_V2;
      }
      return DatabaseContract.Sms.KEY_ARRAY_V1;
    }
    if (DatabaseContract.Category.TABLE_NAME.equals(table)) {
      return DatabaseContract.Category.KEY_ARRAY;
    }
    return DatabaseContract.Config.KEY_ARRAY;
  }

  /**
   * Copies the live database to the fixed app-specific backup file after flushing the WAL. Kept for
   * legacy imports; new callers use SAF streams.
   *
   * @throws IOException if external storage is unavailable or copying fails
   */
  public static void exportDb(Context context) throws IOException {
    File sd = context.getExternalFilesDir(null);
    if (sd == null || !sd.canWrite()) {
      throw new IOException("External storage not writable: " + sd);
    }
    File backupDB = new File(sd, BACKUP_DB_PATH);

    synchronized (AppDatabase.class) {
      SQLiteDatabase db = AppDatabase.get(context);
      Cursor cursor = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null);
      try {
        while (cursor.moveToNext()) {
          // Fully drain the checkpoint result row(s).
        }
      } finally {
        cursor.close();
      }
      AppDatabase.close(context);

      try {
        copyFile(context.getDatabasePath(DatabaseContract.DATABASE_NAME), tmpOf(backupDB));
        rename(tmpOf(backupDB), backupDB);
      } catch (IOException e) {
        deleteIfExists(tmpOf(backupDB));
        Log.e(TAG, "export failed: " + e);
        throw e;
      }
    }
  }

  /**
   * Cheap pre-flight check used to reject obvious non-SQLite files before any copy. Full integrity
   * and schema validation lives in {@link #validateBackup}.
   */
  private static void verifySqliteHeader(File backupDB) throws IOException {
    try (FileInputStream in = new FileInputStream(backupDB)) {
      byte[] magic = new byte[SQLITE_HEADER.length()];
      int offset = 0;
      while (offset < magic.length) {
        int read = in.read(magic, offset, magic.length - offset);
        if (read < 0) {
          throw new IOException(
              "Not a valid SQLite database backup: " + backupDB.getAbsolutePath());
        }
        offset += read;
      }
      if (!SQLITE_HEADER.equals(new String(magic, StandardCharsets.UTF_8))) {
        throw new IOException("Not a valid SQLite database backup: " + backupDB.getAbsolutePath());
      }
    }
  }

  private static File tmpOf(File target) {
    return new File(target.getParentFile(), target.getName() + TMP_SUFFIX);
  }

  private static File sidecar(File dbFile, String suffix) {
    return new File(dbFile.getParentFile(), dbFile.getName() + suffix);
  }

  private static void deleteIfExists(File file) throws IOException {
    if (file.exists() && !file.delete()) {
      throw new IOException("Could not delete " + file.getAbsolutePath());
    }
  }

  private static void rename(File source, File target) throws IOException {
    if (!source.renameTo(target)) {
      throw new IOException(
          "Rename failed: " + source.getAbsolutePath() + " -> " + target.getAbsolutePath());
    }
  }

  private static void copyFile(File source, File target) throws IOException {
    try (FileInputStream fis = new FileInputStream(source)) {
      try (FileOutputStream fos = new FileOutputStream(target)) {
        FileChannel src = fis.getChannel();
        FileChannel dst = fos.getChannel();
        long size = src.size();
        long position = 0;
        while (position < size) {
          position += dst.transferFrom(src, position, size - position);
        }
        dst.force(true);
      }
    }
  }
}
