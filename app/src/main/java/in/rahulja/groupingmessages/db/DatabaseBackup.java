package in.rahulja.groupingmessages.db;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;
import in.rahulja.groupingmessages.DatabaseContract;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * Exports and imports the application database file to/from external storage.
 *
 * <p>Both operations swap the live database file, so each one holds
 * {@code synchronized (AppDatabase.class)} for its entire duration: the DB is
 * closed for the whole swap and must have no in-flight readers (see the
 * contract documented on {@link AppDatabase#get(Context)}).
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

  private DatabaseBackup() {
  }

  /**
   * Overwrites the live database with the backup file.
   *
   * @throws IOException if external storage is unavailable or copying fails;
   *     the live database may then be closed but its previous content stays intact
   */
  public static void importDb(Context context) throws IOException {
    File sd = context.getExternalFilesDir(null);
    File backupDB = new File(sd, BACKUP_DB_PATH);
    if (!backupDB.isFile()) {
      throw new IOException("Backup file missing: " + backupDB.getAbsolutePath());
    }

    synchronized (AppDatabase.class) {
      verifySqliteHeader(backupDB);
      AppDatabase.close(context);

      try {
        File currentDB = context.getDatabasePath(DatabaseContract.DATABASE_NAME);
        deleteIfExists(sidecar(currentDB, WAL_SUFFIX));
        deleteIfExists(sidecar(currentDB, SHM_SUFFIX));

        copyFile(backupDB, tmpOf(currentDB));
        validateBackup(tmpOf(currentDB));
        rename(tmpOf(currentDB), currentDB);
      } catch (IOException e) {
        deleteIfExists(tmpOf(context.getDatabasePath(DatabaseContract.DATABASE_NAME)));
        Log.e(TAG, "import failed: " + e);
        throw e;
      }
    }
    // Live database reopens lazily via AppDatabase.get().
  }

  /**
   * Writes a consistent copy of the live database to {@code out}. The caller
   * owns the stream. The destination is usually a Storage Access Framework
   * document chosen by the user.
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
   * Writes the live database as an encrypted container. The caller owns the
   * stream. Keep the passphrase in memory only; it is never written to disk.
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
   * Installs a database from {@code in} after validating it on a scratch copy.
   * The live database is not touched until validation passes. Accepts plaintext
   * SQLite for backward compatibility and the encrypted container when a
   * passphrase is supplied.
   */
  public static void importFrom(Context context, InputStream in) throws IOException {
    importFrom(context, in, null);
  }

  public static void importFrom(Context context, InputStream in, char[] passphrase)
      throws IOException {
    File currentDB = context.getDatabasePath(DatabaseContract.DATABASE_NAME);
    File container = tmpOf(currentDB);
    File plain = new File(currentDB.getParentFile(), currentDB.getName() + TMP_SUFFIX + ".plain");
    try {
      try (FileOutputStream out = new FileOutputStream(container)) {
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
          out.write(buffer, 0, read);
        }
        out.flush();
      }

      File databaseToInstall = container;
      boolean encrypted;
      try (FileInputStream header = new FileInputStream(container)) {
        encrypted = BackupCrypto.isEncrypted(header);
      }
      if (encrypted) {
        if (passphrase == null || passphrase.length == 0) {
          throw new IOException("This backup is encrypted; a passphrase is required");
        }
        try (FileInputStream encryptedIn = new FileInputStream(container);
            FileOutputStream decrypted = new FileOutputStream(plain)) {
          BackupCrypto.decrypt(encryptedIn, decrypted, passphrase);
        } catch (GeneralSecurityException e) {
          throw new IOException("Wrong passphrase or corrupt encrypted backup", e);
        }
        databaseToInstall = plain;
      }

      validateBackup(databaseToInstall);

      synchronized (AppDatabase.class) {
        AppDatabase.close(context);
        deleteIfExists(sidecar(currentDB, WAL_SUFFIX));
        deleteIfExists(sidecar(currentDB, SHM_SUFFIX));
        rename(databaseToInstall, currentDB);
      }
      deleteIfExists(container);
    } catch (IOException e) {
      deleteIfExists(container);
      deleteIfExists(plain);
      Log.e(TAG, "import failed: " + e);
      throw e;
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
   * Raw readonly validation of a candidate backup against its declared
   * schema version (supported user_version 1..DATABASE_VERSION). Rejects
   * foreign files missing a table, a per-version column, or the pinned
   * category _ID=1 row, naming the offending version/table/column.
   * Column sets must match the declared version exactly: future columns on
   * an older-declared file are rejected by name (extras listed), since
   * installing one would brick-loop on duplicate-column ALTERs at upgrade.
   * Task 4 import sequencing calls this before any helper open or install.
   */
  public static void validateBackupFile(File file) throws IOException {
    verifySqliteHeader(file);
    try (SQLiteDatabase db = SQLiteDatabase.openDatabase(
        file.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
      int version = db.getVersion();
      if (version < 1 || version > DatabaseContract.DATABASE_VERSION) {
        throw new IOException("Unsupported backup schema version: " + version
            + " (supported: 1.." + DatabaseContract.DATABASE_VERSION + ")");
      }
      try (Cursor cursor = db.rawQuery("PRAGMA integrity_check", null)) {
        if (!cursor.moveToFirst() || !"ok".equalsIgnoreCase(cursor.getString(0))) {
          throw new IOException("Backup failed SQLite integrity check");
        }
      }
      for (String table : new String[] {
          DatabaseContract.Sms.TABLE_NAME,
          DatabaseContract.Category.TABLE_NAME,
          DatabaseContract.Config.TABLE_NAME
      }) {
        try (Cursor cursor = db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?", new String[] {table})) {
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
            throw new IOException("Backup schema v" + version + " missing column: "
                + table + "." + column);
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
          throw new IOException("Backup schema v" + version
              + " has extra column(s) not in declared version: "
              + String.join(", ", extras));
        }
      }
      try (Cursor cursor = db.rawQuery(
          "SELECT 1 FROM " + DatabaseContract.Category.TABLE_NAME + " WHERE "
              + DatabaseContract.Category._ID + " = 1", null)) {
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
   * Copies the live database to the fixed app-specific backup file after
   * flushing the WAL. Kept for legacy imports; new callers use SAF streams.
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
   * Cheap pre-flight check used to reject obvious non-SQLite files before any
   * copy. Full integrity and schema validation lives in {@link #validateBackup}.
   */
  private static void verifySqliteHeader(File backupDB) throws IOException {
    try (FileInputStream in = new FileInputStream(backupDB)) {
      byte[] magic = new byte[SQLITE_HEADER.length()];
      int offset = 0;
      while (offset < magic.length) {
        int read = in.read(magic, offset, magic.length - offset);
        if (read < 0) {
          throw new IOException("Not a valid SQLite database backup: " + backupDB.getAbsolutePath());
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
