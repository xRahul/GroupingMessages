package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class MigrationTest {

  private static final String CREATE_CONFIG_V1 =
      "CREATE TABLE config ("
          + "_id INTEGER PRIMARY KEY,"
          + "name TEXT not null unique,"
          + "value TEXT,"
          + "created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
          + "updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)";

  private static final String CREATE_CATEGORY_V1 =
      "CREATE TABLE category ("
          + "_id INTEGER PRIMARY KEY,"
          + "name TEXT,"
          + "color TEXT,"
          + "visibility INTEGER DEFAULT 1,"
          + "created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
          + "updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)";

  private static final String SMS_COMMON_COLUMNS =
      "_id INTEGER PRIMARY KEY,"
          + "date INTEGER,"
          + "person INTEGER,"
          + "read INTEGER DEFAULT 0,"
          + "seen INTEGER DEFAULT 0,"
          + "subject TEXT,"
          + "address TEXT,"
          + "body TEXT,";

  private static final String SMS_V1_TAIL =
      "category_id INTEGER,"
          + "similar_to INTEGER,"
          + "similarity_score REAL DEFAULT 0.0,"
          + "created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
          + "updated_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
          + "FOREIGN KEY (category_id) REFERENCES category(_id),"
          + "FOREIGN KEY (similar_to) REFERENCES sms(_id))";

  private static final String SMS_V2_EXTRA_COLUMNS =
      "cleaned_sms TEXT DEFAULT ''," + "visibility INTEGER DEFAULT 1," + "sender_type INTEGER";

  private static final String SMS_V3_CREATE =
      "CREATE TABLE sms (" + SMS_COMMON_COLUMNS + SMS_V2_EXTRA_COLUMNS + "," + SMS_V1_TAIL;

  private static final String SMS_V3_WITH_PROVIDER_CREATE =
      "CREATE TABLE sms ("
          + SMS_COMMON_COLUMNS
          + SMS_V2_EXTRA_COLUMNS
          + ",provider_id INTEGER,"
          + SMS_V1_TAIL;

  @Before
  public void resetHelperSingletonAndDbFile() throws Exception {
    Context ctx = RuntimeEnvironment.getApplication();
    Field instance = DatabaseHelper.class.getDeclaredField("sInstance");
    instance.setAccessible(true);
    instance.set(null, null);
    ctx.deleteDatabase(DatabaseContract.DATABASE_NAME);
  }

  @After
  public void releaseHelperSingleton() throws Exception {
    Field instance = DatabaseHelper.class.getDeclaredField("sInstance");
    instance.setAccessible(true);
    instance.set(null, null);
  }

  @Test
  public void migrateFromV1AddsColumnsIndexesAndPreservesRows() {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db =
        ctx.openOrCreateDatabase(DatabaseContract.DATABASE_NAME, Context.MODE_PRIVATE, null);
    db.execSQL(CREATE_CONFIG_V1);
    db.execSQL(CREATE_CATEGORY_V1);
    db.execSQL("CREATE TABLE sms (" + SMS_COMMON_COLUMNS + SMS_V1_TAIL);
    seedLegacyRows(db);
    db.execSQL("PRAGMA user_version = 1");
    db.close();

    db = DatabaseHelper.getInstance(ctx).getWritableDatabase();
    assertUpgradedState(db);
    DatabaseHelper.getInstance(ctx).close();
  }

  @Test
  public void migrateFromV2CreatesIndexesAndPreservesRows() {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db =
        ctx.openOrCreateDatabase(DatabaseContract.DATABASE_NAME, Context.MODE_PRIVATE, null);
    db.execSQL(CREATE_CONFIG_V1);
    db.execSQL(CREATE_CATEGORY_V1);
    db.execSQL(
        "CREATE TABLE sms (" + SMS_COMMON_COLUMNS + SMS_V2_EXTRA_COLUMNS + "," + SMS_V1_TAIL);
    seedLegacyRows(db);
    db.execSQL("PRAGMA user_version = 2");
    db.close();

    db = DatabaseHelper.getInstance(ctx).getWritableDatabase();
    assertUpgradedState(db);
    DatabaseHelper.getInstance(ctx).close();
  }

  @Test
  public void freshInstallHasVersionThreeWithIndexes() {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db = DatabaseHelper.getInstance(ctx).getWritableDatabase();

    assertEquals(DatabaseContract.DATABASE_VERSION, db.getVersion());
    assertSmsIndexesExist(db);
    DatabaseHelper.getInstance(ctx).close();
  }

  private static void seedLegacyRows(SQLiteDatabase db) {
    db.execSQL(
        "INSERT INTO category (_id, name, color, visibility)"
            + " VALUES (1, 'Unknown', 'white', 1)");
    db.execSQL(
        "INSERT INTO sms (_id, date, person, address, body, category_id)"
            + " VALUES (10, 1000, 0, '+15551234567', 'first message', 1)");
    db.execSQL(
        "INSERT INTO sms (_id, date, person, address, body, category_id)"
            + " VALUES (11, 2000, 0, '+15557654321', 'second message', 1)");
  }

  private static void assertUpgradedState(SQLiteDatabase db) {
    assertEquals(DatabaseContract.DATABASE_VERSION, db.getVersion());
    assertSmsIndexesExist(db);

    Cursor c = db.rawQuery("SELECT _id, body FROM sms ORDER BY _id", null);
    List<String> bodies = new ArrayList<>();
    while (c.moveToNext()) {
      bodies.add(c.getString(c.getColumnIndexOrThrow("body")));
    }
    c.close();
    assertEquals(Arrays.asList("first message", "second message"), bodies);

    c = db.rawQuery("SELECT cleaned_sms, visibility FROM sms WHERE _id = 10", null);
    assertTrue(c.moveToFirst());
    assertEquals("", c.getString(c.getColumnIndexOrThrow("cleaned_sms")));
    assertEquals(1, c.getInt(c.getColumnIndexOrThrow("visibility")));
    c.close();

    c = db.rawQuery("SELECT provider_id FROM sms WHERE _id = 10", null);
    assertTrue(c.moveToFirst());
    assertTrue(c.isNull(c.getColumnIndexOrThrow("provider_id")));
    c.close();

    Cursor fkRefs = db.rawQuery("PRAGMA foreign_key_list(sms)", null);
    List<String> refs = new ArrayList<>();
    while (fkRefs.moveToNext()) {
      refs.add(fkRefs.getString(2) + "." + fkRefs.getString(3));
    }
    fkRefs.close();
    assertEquals(Arrays.asList("category.category_id"), refs);

    c = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null);
    List<String> tables = new ArrayList<>();
    while (c.moveToNext()) {
      tables.add(c.getString(0));
    }
    c.close();
    assertTrue(tables.containsAll(Arrays.asList("sms", "category", "config")));
  }

  private static void assertSmsIndexesExist(SQLiteDatabase db) {
    Cursor c =
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='index' AND name LIKE 'idx_sms_%'", null);
    List<String> indexes = new ArrayList<>();
    while (c.moveToNext()) {
      indexes.add(c.getString(0));
    }
    c.close();
    assertEquals(4, indexes.size());
    assertTrue(
        indexes.containsAll(
            Arrays.asList(
                "idx_sms_category", "idx_sms_date", "idx_sms_visibility", "idx_sms_provider_id")));
  }

  private static Set<String> triggerNames(SQLiteDatabase db) {
    Set<String> names = new HashSet<>();
    Cursor c = db.rawQuery("SELECT name FROM sqlite_master WHERE type='trigger'", null);
    while (c.moveToNext()) {
      names.add(c.getString(0));
    }
    c.close();
    return names;
  }

  private static Set<String> expectedTriggerNames() {
    return new HashSet<>(
        Arrays.asList(
            DatabaseContract.Config.TABLE_NAME + "_update_at_trigger",
            DatabaseContract.Category.TABLE_NAME + "_update_at_trigger",
            DatabaseContract.Sms.TABLE_NAME + "_update_at_trigger"));
  }

  private SQLiteDatabase createFixture(String smsCreate, int version) {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db =
        ctx.openOrCreateDatabase(DatabaseContract.DATABASE_NAME, Context.MODE_PRIVATE, null);
    db.execSQL(CREATE_CONFIG_V1);
    db.execSQL(CREATE_CATEGORY_V1);
    db.execSQL(smsCreate);
    db.execSQL("PRAGMA user_version = " + version);
    return db;
  }

  @Test
  public void migrateFromV0EmptyFileCreatesCurrentSchema() {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db =
        ctx.openOrCreateDatabase(DatabaseContract.DATABASE_NAME, Context.MODE_PRIVATE, null);
    db.close();

    db = DatabaseHelper.getInstance(ctx).getWritableDatabase();
    assertEquals(DatabaseContract.DATABASE_VERSION, db.getVersion());
    assertEquals(expectedTriggerNames(), triggerNames(db));
    DatabaseHelper.getInstance(ctx).close();
  }

  @Test
  public void migrateFromV1LabelledFileWithV2ColumnsDoesNotThrowDuplicateColumn() {
    // Already-installed mismatched-label DB: declared v1, already carries the
    // v2-added columns. Upgrade must not brick-loop on duplicate-column ALTERs.
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db = createFixture(SMS_V3_CREATE, 1);
    seedLegacyRows(db);
    db.close();

    db = DatabaseHelper.getInstance(ctx).getWritableDatabase();
    assertUpgradedState(db);
    DatabaseHelper.getInstance(ctx).close();
  }

  @Test
  public void migrateFromV3RecreatesMissingTriggersAndPreservesRows() {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db = createFixture(SMS_V3_CREATE, 3);
    seedLegacyRows(db);
    db.close();

    db = DatabaseHelper.getInstance(ctx).getWritableDatabase();
    assertUpgradedState(db);
    assertEquals(expectedTriggerNames(), triggerNames(db));
    DatabaseHelper.getInstance(ctx).close();
  }

  @Test
  public void migrateFromV4ReopenPreservesRows() {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db = DatabaseHelper.getInstance(ctx).getWritableDatabase();
    db.execSQL(
        "INSERT INTO sms (_id, date, person, address, body, category_id)"
            + " VALUES (10, 1000, 0, '+15551234567', 'current row', 1)");
    DatabaseHelper.getInstance(ctx).close();

    db = DatabaseHelper.getInstance(ctx).getWritableDatabase();
    assertEquals(DatabaseContract.DATABASE_VERSION, db.getVersion());
    Cursor c = db.rawQuery("SELECT body FROM sms WHERE _id = 10", null);
    assertTrue(c.moveToFirst());
    assertEquals("current row", c.getString(0));
    c.close();
    DatabaseHelper.getInstance(ctx).close();
  }

  @Test
  public void legacyDuplicateProviderIdDedupedWithTrainedMerge() {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db = createFixture(SMS_V3_WITH_PROVIDER_CREATE, 3);
    db.execSQL(
        "INSERT INTO category (_id, name, color, visibility)"
            + " VALUES (1, 'Unknown', 'white', 1)");
    db.execSQL(
        "INSERT INTO category (_id, name, color, visibility)"
            + " VALUES (2, 'News', '-16776961', 1)");
    db.execSQL(
        "INSERT INTO category (_id, name, color, visibility)"
            + " VALUES (3, 'Sports', '-16711936', 1)");
    // Group provider 777: winner is lowest _id (20, untrained); trained loser 21 merges.
    db.execSQL(
        "INSERT INTO sms (_id, date, person, address, body, category_id,"
            + " similar_to, similarity_score, provider_id) VALUES"
            + " (20, 1000, 0, '+15551234567', 'dup untrained', 1, 0, 0.0, 777)");
    db.execSQL(
        "INSERT INTO sms (_id, date, person, address, body, category_id,"
            + " similar_to, similarity_score, provider_id) VALUES"
            + " (21, 1000, 0, '+15551234567', 'dup trained', 2, 21, 0.9, 777)");
    db.execSQL(
        "INSERT INTO sms (_id, date, person, address, body, category_id,"
            + " similar_to, similarity_score, provider_id) VALUES"
            + " (22, 2000, 0, '+15557654321', 'spouse', 1, 20, 0.5, 888)");
    // Group provider 999: both trained; winner 30 keeps its own trained group.
    db.execSQL(
        "INSERT INTO sms (_id, date, person, address, body, category_id,"
            + " similar_to, similarity_score, provider_id) VALUES"
            + " (30, 3000, 0, '+15550000000', 'trained winner', 2, 30, 0.1, 999)");
    db.execSQL(
        "INSERT INTO sms (_id, date, person, address, body, category_id,"
            + " similar_to, similarity_score, provider_id) VALUES"
            + " (31, 3000, 0, '+15550000000', 'trained loser', 3, 31, 0.2, 999)");
    db.close();

    db = DatabaseHelper.getInstance(ctx).getWritableDatabase();
    assertEquals(DatabaseContract.DATABASE_VERSION, db.getVersion());
    assertSmsIndexesExist(db);

    Cursor c = db.rawQuery("SELECT COUNT(*) FROM sms WHERE provider_id = 777", null);
    assertTrue(c.moveToFirst());
    assertEquals(1, c.getInt(0));
    c.close();

    c =
        db.rawQuery(
            "SELECT _id, body, category_id, similar_to, similarity_score"
                + " FROM sms WHERE provider_id = 777",
            null);
    assertTrue(c.moveToFirst());
    assertEquals(20, c.getLong(c.getColumnIndexOrThrow("_id")));
    assertEquals("dup untrained", c.getString(c.getColumnIndexOrThrow("body")));
    assertEquals(2, c.getLong(c.getColumnIndexOrThrow("category_id")));
    assertEquals(20, c.getLong(c.getColumnIndexOrThrow("similar_to")));
    assertEquals(0.9, c.getDouble(c.getColumnIndexOrThrow("similarity_score")), 0.001);
    c.close();

    c = db.rawQuery("SELECT similar_to FROM sms WHERE _id = 22", null);
    assertTrue(c.moveToFirst());
    assertEquals(20, c.getLong(0));
    c.close();

    c =
        db.rawQuery(
            "SELECT _id, category_id, similarity_score FROM sms" + " WHERE provider_id = 999",
            null);
    assertTrue(c.moveToFirst());
    assertEquals(30, c.getLong(c.getColumnIndexOrThrow("_id")));
    assertEquals(2, c.getLong(c.getColumnIndexOrThrow("category_id")));
    assertEquals(0.1, c.getDouble(c.getColumnIndexOrThrow("similarity_score")), 0.001);
    c.close();

    c = db.rawQuery("SELECT COUNT(*) FROM sms", null);
    assertTrue(c.moveToFirst());
    assertEquals(3, c.getInt(0));
    c.close();
    DatabaseHelper.getInstance(ctx).close();
  }

  @Test
  public void triggerRecreationFailureRollsBackUpgrade() {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db =
        ctx.openOrCreateDatabase(DatabaseContract.DATABASE_NAME, Context.MODE_PRIVATE, null);
    // Sabotage: config is a view, so CREATE TRIGGER on it must fail during
    // the upgrade transaction, after the sms table has been recreated.
    db.execSQL(
        "CREATE VIEW config AS SELECT 1 AS _id, 'lastSmsTime' AS name,"
            + " '0' AS value, '' AS created_at, '' AS updated_at");
    db.execSQL(CREATE_CATEGORY_V1);
    db.execSQL(SMS_V3_CREATE);
    db.execSQL("PRAGMA user_version = 3");
    seedLegacyRows(db);
    db.close();

    try {
      DatabaseHelper.getInstance(ctx).getWritableDatabase();
      fail("Expected trigger recreation failure to abort the upgrade");
    } catch (android.database.sqlite.SQLiteException expected) {
      // upgrade transaction rolled back
    }

    db = ctx.openOrCreateDatabase(DatabaseContract.DATABASE_NAME, Context.MODE_PRIVATE, null);
    assertEquals(3, db.getVersion());
    Cursor c = db.rawQuery("SELECT COUNT(*) FROM sms", null);
    assertTrue(c.moveToFirst());
    assertEquals(2, c.getInt(0));
    c.close();
    // sms table recreation was rolled back too: still the 16-column v3 shape.
    c = db.rawQuery("PRAGMA table_info(sms)", null);
    int columns = 0;
    while (c.moveToNext()) {
      columns++;
    }
    c.close();
    assertEquals(16, columns);
    db.close();
  }

  @Test
  public void downgradeSpikeV3QuerySetPassesOnV4Schema() {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db = DatabaseHelper.getInstance(ctx).getWritableDatabase();
    db.execSQL(
        "INSERT INTO sms (_id, date, person, address, body, category_id)"
            + " VALUES (10, 1000, 0, '+15551234567', 'spike row', 1)");
    DatabaseHelper.getInstance(ctx).close();

    db = ctx.openOrCreateDatabase(DatabaseContract.DATABASE_NAME, Context.MODE_PRIVATE, null);
    String[] v3SmsColumns = {
      DatabaseContract.Sms._ID, DatabaseContract.Sms.KEY_DATE,
      DatabaseContract.Sms.KEY_PERSON, DatabaseContract.Sms.KEY_READ,
      DatabaseContract.Sms.KEY_SEEN, DatabaseContract.Sms.KEY_ADDRESS,
      DatabaseContract.Sms.KEY_SUBJECT, DatabaseContract.Sms.KEY_BODY,
      DatabaseContract.Sms.KEY_CLEANED_SMS, DatabaseContract.Sms.KEY_VISIBILITY,
      DatabaseContract.Sms.KEY_SENDER_TYPE, DatabaseContract.Sms.KEY_CATEGORY_ID,
      DatabaseContract.Sms.KEY_SIMILAR_TO, DatabaseContract.Sms.KEY_SIM_SCORE,
      DatabaseContract.Sms.KEY_CREATED_AT, DatabaseContract.Sms.KEY_UPDATED_AT
    };
    Cursor c =
        db.query(DatabaseContract.Sms.TABLE_NAME, v3SmsColumns, null, null, null, null, null);
    assertTrue(c.moveToFirst());
    assertEquals("spike row", c.getString(c.getColumnIndexOrThrow("body")));
    c.close();
    c =
        db.query(
            DatabaseContract.Category.TABLE_NAME,
            DatabaseContract.Category.KEY_ARRAY,
            null,
            null,
            null,
            null,
            null);
    assertTrue(c.moveToFirst());
    c.close();
    c =
        db.query(
            DatabaseContract.Config.TABLE_NAME,
            DatabaseContract.Config.KEY_ARRAY,
            null,
            null,
            null,
            null,
            null);
    assertTrue(c.moveToFirst());
    c.close();
    c = db.rawQuery("SELECT COUNT(*) FROM sms WHERE visibility = 1", null);
    assertTrue(c.moveToFirst());
    assertEquals(1, c.getInt(0));
    c.close();
    db.close();
  }

  @Test
  public void downgradeFromFutureVersionRefusedByName() {
    Context ctx = RuntimeEnvironment.getApplication();
    SQLiteDatabase db = createFixture(SMS_V3_CREATE, 5);
    seedLegacyRows(db);
    db.close();

    try {
      DatabaseHelper.getInstance(ctx).getWritableDatabase();
      fail("Expected downgrade from version 5 to be refused");
    } catch (android.database.sqlite.SQLiteException expected) {
      assertTrue(
          "message names the refusal: " + expected.getMessage(),
          expected.getMessage() != null && expected.getMessage().contains("Downgrade refused"));
      assertTrue(expected.getMessage().contains("5"));
    }

    db = ctx.openOrCreateDatabase(DatabaseContract.DATABASE_NAME, Context.MODE_PRIVATE, null);
    assertEquals(5, db.getVersion());
    Cursor c = db.rawQuery("SELECT COUNT(*) FROM sms", null);
    assertTrue(c.moveToFirst());
    assertEquals(2, c.getInt(0));
    c.close();
    db.close();
  }
}
