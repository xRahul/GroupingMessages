package in.rahulja.groupingmessages.db;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import in.rahulja.groupingmessages.data.backup.DatabaseBackup;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class BackupValidatorColumnsTest {

  private static final String CREATE_CONFIG =
      "CREATE TABLE config (_id INTEGER PRIMARY KEY, name TEXT not null unique,"
          + " value TEXT, created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
          + " updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)";

  private static final String CREATE_CATEGORY =
      "CREATE TABLE category (_id INTEGER PRIMARY KEY, name TEXT, color TEXT,"
          + " visibility INTEGER DEFAULT 1,"
          + " created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
          + " updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)";

  private static final String[] SMS_V1_COLUMNS = {
    "_id INTEGER PRIMARY KEY",
    "date INTEGER",
    "person INTEGER",
    "read INTEGER DEFAULT 0",
    "seen INTEGER DEFAULT 0",
    "subject TEXT",
    "address TEXT",
    "body TEXT",
    "category_id INTEGER",
    "similar_to INTEGER",
    "similarity_score REAL DEFAULT 0.0",
    "created_at DATETIME DEFAULT CURRENT_TIMESTAMP",
    "updated_at DATETIME DEFAULT CURRENT_TIMESTAMP",
  };

  private static final String[] SMS_V2_COLUMNS = {
    "_id INTEGER PRIMARY KEY",
    "date INTEGER",
    "person INTEGER",
    "read INTEGER DEFAULT 0",
    "seen INTEGER DEFAULT 0",
    "subject TEXT",
    "address TEXT",
    "body TEXT",
    "cleaned_sms TEXT DEFAULT ''",
    "visibility INTEGER DEFAULT 1",
    "sender_type INTEGER",
    "category_id INTEGER",
    "similar_to INTEGER",
    "similarity_score REAL DEFAULT 0.0",
    "created_at DATETIME DEFAULT CURRENT_TIMESTAMP",
    "updated_at DATETIME DEFAULT CURRENT_TIMESTAMP",
  };

  private static final String[] SMS_V4_COLUMNS = {
    "_id INTEGER PRIMARY KEY",
    "date INTEGER",
    "person INTEGER",
    "read INTEGER DEFAULT 0",
    "seen INTEGER DEFAULT 0",
    "subject TEXT",
    "address TEXT",
    "body TEXT",
    "cleaned_sms TEXT DEFAULT ''",
    "visibility INTEGER DEFAULT 1",
    "sender_type INTEGER",
    "category_id INTEGER",
    "provider_id INTEGER",
    "similar_to INTEGER",
    "similarity_score REAL DEFAULT 0.0",
    "created_at DATETIME DEFAULT CURRENT_TIMESTAMP",
    "updated_at DATETIME DEFAULT CURRENT_TIMESTAMP",
  };

  private Context ctx;

  @Before
  public void setUp() {
    ctx = RuntimeEnvironment.getApplication();
  }

  @Test
  public void v1AcceptsMinimalSchemaAndRejectsMissingColumn() throws Exception {
    assertVersionValidation(1, SMS_V1_COLUMNS, "similarity_score");
  }

  @Test
  public void v2AcceptsMinimalSchemaAndRejectsMissingColumn() throws Exception {
    assertVersionValidation(2, SMS_V2_COLUMNS, "cleaned_sms");
  }

  @Test
  public void v3AcceptsMinimalSchemaAndRejectsMissingColumn() throws Exception {
    assertVersionValidation(3, SMS_V2_COLUMNS, "sender_type");
  }

  @Test
  public void v4AcceptsMinimalSchemaAndRejectsMissingColumn() throws Exception {
    assertVersionValidation(4, SMS_V4_COLUMNS, "provider_id");
  }

  @Test
  public void extraColumnIsRejected() throws Exception {
    File extra = buildFixture("validator-v4-extra.db", 4, SMS_V4_COLUMNS, null);
    SQLiteDatabase db =
        SQLiteDatabase.openDatabase(extra.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
    try {
      db.execSQL("ALTER TABLE sms ADD COLUMN unexpected TEXT");
    } finally {
      db.close();
    }
    try {
      DatabaseBackup.validateBackupFile(extra);
      fail("Expected validation to reject extra sms column");
    } catch (IOException expected) {
      String message = expected.getMessage() == null ? "" : expected.getMessage();
      assertTrue(message, message.contains("extra column") && message.contains("sms.unexpected"));
    }
  }

  private void assertVersionValidation(int version, String[] smsColumns, String omittedColumn)
      throws IOException {
    File valid = buildFixture("validator-v" + version + "-valid.db", version, smsColumns, null);
    DatabaseBackup.validateBackupFile(valid);

    File missing =
        buildFixture(
            "validator-v" + version + "-missing-" + omittedColumn + ".db",
            version,
            smsColumns,
            omittedColumn);
    try {
      DatabaseBackup.validateBackupFile(missing);
      fail(
          "Expected validation to reject version "
              + version
              + " backup missing sms."
              + omittedColumn);
    } catch (IOException expected) {
      String message = expected.getMessage() == null ? "" : expected.getMessage();
      assertTrue(message, message.contains("sms." + omittedColumn));
    }
  }

  private File buildFixture(String name, int version, String[] smsColumns, String omitColumn)
      throws IOException {
    File file = new File(ctx.getCacheDir(), name);
    if (file.exists()) {
      assertTrue(file.delete());
    }
    // Empty file is a valid new SQLite database on open.
    try (FileOutputStream touch = new FileOutputStream(file)) {
      // no-op
    }
    SQLiteDatabase db =
        SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
    try {
      db.execSQL(CREATE_CONFIG);
      db.execSQL(CREATE_CATEGORY);
      List<String> columns = new ArrayList<>();
      for (String column : smsColumns) {
        if (omitColumn == null || !column.startsWith(omitColumn + " ")) {
          columns.add(column);
        }
      }
      db.execSQL("CREATE TABLE sms (" + String.join(", ", columns) + ")");
      db.execSQL(
          "INSERT INTO category (_id, name, color, visibility)"
              + " VALUES (1, 'Unknown', '-1', 1)");
      db.setVersion(version);
    } finally {
      db.close();
    }
    return file;
  }
}
