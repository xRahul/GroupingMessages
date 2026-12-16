package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import in.rahulja.groupingmessages.data.backup.DatabaseBackup;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.ConfigDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class BackupRestoreTest {

  private static final String PROBE_KEY = "backup_probe_key";
  private static final String PROBE_VALUE = "backup_probe_value";

  private Context ctx;
  private File backupFile;

  @Before
  public void setUp() throws Exception {
    ctx = RuntimeEnvironment.getApplication();
    // Robolectric keeps static state across tests of a class while giving each
    // test a fresh data dir; drop the helper singleton so the next open binds
    // to this test's own database file instead of a previous test's
    java.lang.reflect.Field f = DatabaseHelper.class.getDeclaredField("sInstance");
    f.setAccessible(true);
    DatabaseHelper inst = (DatabaseHelper) f.get(null);
    if (inst != null) {
      inst.close();
      f.set(null, null);
    }
    AppDatabase.get(ctx);

    File sd = ctx.getExternalFilesDir(null);
    assertNotNull(sd);
    backupFile = new File(sd, DatabaseBackup.BACKUP_DB_PATH);
  }

  @Test
  public void exportThenMutateThenImportRestoresOriginalData() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, PROBE_VALUE);
    long categoryId = CategoryDao.insert(ctx, "ExportedCategory");

    DatabaseBackup.exportDb(ctx);
    assertTrue(backupFile.isFile());

    // Mutate live database after export
    ConfigDao.put(ctx, PROBE_KEY, "mutated");
    assertTrue(CategoryDao.deleteById(ctx, categoryId) > 0);
    assertNull(CategoryDao.getById(ctx, categoryId));

    DatabaseBackup.importDb(ctx);

    // Lazy reopen picks up the restored file
    AppDatabase.get(ctx);
    assertEquals(PROBE_VALUE, ConfigDao.getValue(ctx, PROBE_KEY));
    assertNotNull(CategoryDao.getById(ctx, categoryId));
    assertEquals("ExportedCategory", CategoryDao.getById(ctx, categoryId).getName());
  }

  @Test
  public void futureSchemaBackupIsRejectedWithoutTouchingLiveDb() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, PROBE_VALUE);
    DatabaseBackup.exportDb(ctx);
    try (android.database.sqlite.SQLiteDatabase backup =
        android.database.sqlite.SQLiteDatabase.openDatabase(
            backupFile.getPath(), null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)) {
      backup.setVersion(DatabaseContract.DATABASE_VERSION + 1);
    }

    try {
      DatabaseBackup.importDb(ctx);
      fail("Expected a future-schema backup to be rejected");
    } catch (IOException expected) {
      // rejected before the live file is replaced
    }
    AppDatabase.get(ctx);
    assertEquals(PROBE_VALUE, ConfigDao.getValue(ctx, PROBE_KEY));
  }

  @Test
  public void streamRoundTripRestoresData() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, PROBE_VALUE);
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    DatabaseBackup.exportTo(ctx, out);

    ConfigDao.put(ctx, PROBE_KEY, "mutated");
    DatabaseBackup.importFrom(ctx, new java.io.ByteArrayInputStream(out.toByteArray()));

    AppDatabase.get(ctx);
    assertEquals(PROBE_VALUE, ConfigDao.getValue(ctx, PROBE_KEY));
  }

  @Test
  public void noTmpResidueAfterSuccessfulExportAndImport() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, PROBE_VALUE);

    DatabaseBackup.exportDb(ctx);
    assertNoTmpFiles();

    DatabaseBackup.importDb(ctx);
    assertNoTmpFiles();
  }

  @Test
  public void missingBackupFileThrowsWithoutTouchingLiveDb() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, PROBE_VALUE);
    assertFalse(backupFile.exists());

    try {
      DatabaseBackup.importDb(ctx);
      fail("Expected IOException for missing backup file");
    } catch (IOException expected) {
      // exception must propagate to caller, which shows the existing error toast
    }
    assertNoTmpFiles();
    AppDatabase.get(ctx);
    assertEquals(PROBE_VALUE, ConfigDao.getValue(ctx, PROBE_KEY));
  }

  @Test
  public void corruptBackupSurfacesExceptionInsteadOfProcessDeath() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, PROBE_VALUE);

    DatabaseBackup.exportDb(ctx);
    try (FileOutputStream out = new FileOutputStream(backupFile)) {
      out.write("this is definitely not a sqlite database".getBytes(StandardCharsets.UTF_8));
    }

    // Corruption surfaces from importDb as an exception that propagates to
    // the caller - never as process death, and never by swapping the live db
    try {
      DatabaseBackup.importDb(ctx);
      fail("Expected corrupted backup to surface an exception");
    } catch (IOException expected) {
      // importDb rejects the file before touching the live database
    }
    assertNoTmpFiles();
    AppDatabase.get(ctx);
    assertEquals(PROBE_VALUE, ConfigDao.getValue(ctx, PROBE_KEY));
  }

  private File buildBackupFixture(
      String name, int version, String smsCreate, boolean includeUnknownCategory)
      throws IOException {
    File file = new File(ctx.getExternalFilesDir(null), name);
    if (file.exists()) {
      assertTrue(file.delete());
    }
    // Empty file is a valid new SQLite database on open.
    try (FileOutputStream touch = new FileOutputStream(file)) {
      // no-op
    }
    android.database.sqlite.SQLiteDatabase db =
        android.database.sqlite.SQLiteDatabase.openDatabase(
            file.getPath(), null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE);
    db.execSQL(
        "CREATE TABLE config (_id INTEGER PRIMARY KEY, name TEXT not null unique,"
            + " value TEXT, created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
            + " updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)");
    db.execSQL(
        "CREATE TABLE category (_id INTEGER PRIMARY KEY, name TEXT, color TEXT,"
            + " visibility INTEGER DEFAULT 1,"
            + " created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
            + " updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)");
    db.execSQL(smsCreate);
    if (includeUnknownCategory) {
      db.execSQL(
          "INSERT INTO category (_id, name, color, visibility)"
              + " VALUES (1, 'Unknown', '-1', 1)");
    }
    db.setVersion(version);
    db.close();
    return file;
  }

  private static final String SMS_COMMON =
      "_id INTEGER PRIMARY KEY, date INTEGER, person INTEGER, read INTEGER DEFAULT 0,"
          + " seen INTEGER DEFAULT 0, subject TEXT, address TEXT, body TEXT,";

  private static final String SMS_TAIL_WITH_PROVIDER =
      "category_id INTEGER, provider_id INTEGER, similar_to INTEGER,"
          + " similarity_score REAL DEFAULT 0.0,"
          + " created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
          + " updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)";

  private static final String SMS_TAIL_V3 =
      "category_id INTEGER, similar_to INTEGER,"
          + " similarity_score REAL DEFAULT 0.0,"
          + " created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
          + " updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)";

  private static final String SMS_V3_COLUMNS =
      "cleaned_sms TEXT DEFAULT '', visibility INTEGER DEFAULT 1, sender_type INTEGER,";

  private String expectValidationFailure(File file) {
    try {
      DatabaseBackup.validateBackupFile(file);
      fail("Expected backup validation to reject " + file.getName());
      return "";
    } catch (IOException expected) {
      return expected.getMessage() == null ? "" : expected.getMessage();
    }
  }

  @Test
  public void validatorAcceptsV3FileAgainstDeclaredVersion() throws Exception {
    File file =
        buildBackupFixture(
            "validator-v3.db",
            3,
            "CREATE TABLE sms (" + SMS_COMMON + SMS_V3_COLUMNS + SMS_TAIL_V3,
            true);
    DatabaseBackup.validateBackupFile(file);
  }

  @Test
  public void validatorAcceptsV4FileAgainstDeclaredVersion() throws Exception {
    File file =
        buildBackupFixture(
            "validator-v4.db",
            4,
            "CREATE TABLE sms (" + SMS_COMMON + SMS_V3_COLUMNS + SMS_TAIL_WITH_PROVIDER,
            true);
    DatabaseBackup.validateBackupFile(file);
  }

  @Test
  public void validatorRejectsVersionZeroByName() throws Exception {
    File file =
        buildBackupFixture(
            "validator-v0.db",
            0,
            "CREATE TABLE sms (" + SMS_COMMON + SMS_V3_COLUMNS + SMS_TAIL_WITH_PROVIDER,
            true);
    String message = expectValidationFailure(file);
    assertTrue(message, message.contains("version: 0"));
  }

  @Test
  public void validatorRejectsFutureVersionByName() throws Exception {
    File file =
        buildBackupFixture(
            "validator-v5.db",
            5,
            "CREATE TABLE sms (" + SMS_COMMON + SMS_V3_COLUMNS + SMS_TAIL_WITH_PROVIDER,
            true);
    String message = expectValidationFailure(file);
    assertTrue(message, message.contains("version: 5"));
  }

  @Test
  public void validatorRejectsFutureColumnsOnOlderDeclaredFileByName() throws Exception {
    // Declared v1 but carries the v2-added columns: exact-set check must reject
    // (installing this would brick-loop on duplicate-column ALTERs at upgrade).
    File file =
        buildBackupFixture(
            "validator-v1-with-v2-cols.db",
            1,
            "CREATE TABLE sms (" + SMS_COMMON + SMS_V3_COLUMNS + SMS_TAIL_V3,
            true);
    String message = expectValidationFailure(file);
    assertTrue(message, message.contains("extra"));
    assertTrue(message, message.contains("sms.cleaned_sms"));
    assertTrue(message, message.contains("sms.sender_type"));
  }

  @Test
  public void validatorRejectsMissingColumnByName() throws Exception {
    // Declared v4 but provider_id column absent (v3 column reality).
    File file =
        buildBackupFixture(
            "validator-missing-col.db",
            4,
            "CREATE TABLE sms (" + SMS_COMMON + SMS_V3_COLUMNS + SMS_TAIL_V3,
            true);
    String message = expectValidationFailure(file);
    assertTrue(message, message.contains("sms.provider_id"));
  }

  @Test
  public void validatorRejectsMissingUnknownCategoryByName() throws Exception {
    File file =
        buildBackupFixture(
            "validator-no-unknown.db",
            4,
            "CREATE TABLE sms (" + SMS_COMMON + SMS_V3_COLUMNS + SMS_TAIL_WITH_PROVIDER,
            false);
    String message = expectValidationFailure(file);
    assertTrue(message, message.contains("_ID=1"));
  }

  private void assertNoTmpFiles() {
    File[] external = ctx.getExternalFilesDir(null).listFiles();
    assertNotNull(external);
    for (File file : external) {
      assertFalse("Unexpected temp residue: " + file, file.getName().endsWith(".tmp"));
    }
    File[] databases = ctx.getDatabasePath("x").getParentFile().listFiles();
    assertNotNull(databases);
    for (File file : databases) {
      assertFalse("Unexpected temp residue: " + file, file.getName().endsWith(".tmp"));
    }
  }
}
