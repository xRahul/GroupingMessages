package in.rahulja.groupingmessages.data.db;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Color;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

@SuppressWarnings("WeakerAccess")
public final class DatabaseHelper extends SQLiteOpenHelper {

  private static final String[] SMS_INDEXES_V3 = {
    "CREATE INDEX IF NOT EXISTS idx_sms_category ON "
        + DatabaseContract.Sms.TABLE_NAME
        + "("
        + DatabaseContract.Sms.KEY_CATEGORY_ID
        + ")",
    "CREATE INDEX IF NOT EXISTS idx_sms_date ON "
        + DatabaseContract.Sms.TABLE_NAME
        + "("
        + DatabaseContract.Sms.KEY_DATE
        + ")",
    "CREATE INDEX IF NOT EXISTS idx_sms_visibility ON "
        + DatabaseContract.Sms.TABLE_NAME
        + "("
        + DatabaseContract.Sms.KEY_VISIBILITY
        + ")",
  };

  private static final String[] SMS_INDEXES_V4 = {
    "CREATE UNIQUE INDEX IF NOT EXISTS idx_sms_provider_id ON "
        + DatabaseContract.Sms.TABLE_NAME
        + "("
        + DatabaseContract.Sms.KEY_PROVIDER_ID
        + ") WHERE "
        + DatabaseContract.Sms.KEY_PROVIDER_ID
        + " IS NOT NULL",
  };

  private static DatabaseHelper sInstance;

  private DatabaseHelper(Context context) {
    super(context, DatabaseContract.DATABASE_NAME, null, DatabaseContract.DATABASE_VERSION);
  }

  public static synchronized DatabaseHelper getInstance(Context context) {

    // Use the application context, which will ensure that you
    // don't accidentally leak an Activity's context.
    // See this article for more information: http://bit.ly/6LRzfx
    if (sInstance == null) {
      sInstance = new DatabaseHelper(context.getApplicationContext());
    }
    return sInstance;
  }

  // Method is called during creation of the database
  @Override
  public void onCreate(SQLiteDatabase db) {
    createConfigTable(db);
    createCategoryTable(db);
    createSmsTable(db);
    createSmsIndexes(db);
    createTriggers(db);
  }

  private void createSmsIndexes(SQLiteDatabase db) {
    for (String createIndex : SMS_INDEXES_V3) {
      db.execSQL(createIndex);
    }
    for (String createIndex : SMS_INDEXES_V4) {
      db.execSQL(createIndex);
    }
  }

  private void createTriggers(SQLiteDatabase db) {
    db.execSQL(DatabaseContract.Config.UPDATE_AT_TRIGGER);
    db.execSQL(DatabaseContract.Category.UPDATE_AT_TRIGGER);
    db.execSQL(DatabaseContract.Sms.UPDATE_AT_TRIGGER);
  }

  private void createConfigTable(SQLiteDatabase db) {
    db.execSQL(DatabaseContract.Config.CREATE_TABLE);

    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Config.KEY_NAME, "lastSmsTime");
    values.put(DatabaseContract.Config.KEY_VALUE, 0);

    long addCatRowId = db.insert(DatabaseContract.Config.TABLE_NAME, null, values);

    if (addCatRowId == -1) {
      Log.e("GM/createDb", "Error while adding lastSmsTime as zero");
    }
  }

  private void createSmsTable(SQLiteDatabase db) {
    db.execSQL(DatabaseContract.Sms.CREATE_TABLE);
  }

  private void createCategoryTable(SQLiteDatabase db) {
    db.execSQL(DatabaseContract.Category.CREATE_TABLE);

    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Category.KEY_NAME, "Unknown");
    values.put(DatabaseContract.Category.KEY_COLOR, Color.WHITE);
    values.put(DatabaseContract.Category.KEY_VISIBILITY, 1);

    long addCatRowId = db.insert(DatabaseContract.Category.TABLE_NAME, null, values);

    if (addCatRowId == -1) {
      Log.e("GM/createDb", "Error while adding Unknown category");
    }
  }

  // Method is called during an upgrade of the database
  @Override
  public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    if (oldVersion < 2) {
      // Guarded by column reality: a mismatched-label file may already carry
      // some v2 columns; unconditional ALTER would throw duplicate-column
      // and brick-loop every open.
      String[] changes = DatabaseContract.Sms.CHANGES_V2;
      String[] changeColumns = DatabaseContract.Sms.CHANGES_V2_COLUMNS;
      for (int i = 0; i < changes.length; i++) {
        if (i < changeColumns.length
            && hasColumn(db, DatabaseContract.Sms.TABLE_NAME, changeColumns[i])) {
          continue;
        }
        db.execSQL(changes[i]);
      }
    }
    if (oldVersion < 4) {
      // Branch by column reality: a legacy file may already carry provider_id
      // (with duplicates) before its declared version reaches 4.
      boolean hasProviderId =
          hasColumn(db, DatabaseContract.Sms.TABLE_NAME, DatabaseContract.Sms.KEY_PROVIDER_ID);
      if (hasProviderId) {
        dedupeProviderIds(db);
      }
      db.execSQL(
          "INSERT OR IGNORE INTO "
              + DatabaseContract.Category.TABLE_NAME
              + " ("
              + DatabaseContract.Category._ID
              + ", "
              + DatabaseContract.Category.KEY_NAME
              + ", "
              + DatabaseContract.Category.KEY_COLOR
              + ", "
              + DatabaseContract.Category.KEY_VISIBILITY
              + ") VALUES (1, 'Unknown', '-1', 1)");

      String legacyTable = DatabaseContract.Sms.TABLE_NAME + "_v4";
      String createNew =
          DatabaseContract.Sms.CREATE_TABLE.replace(
              "CREATE TABLE " + DatabaseContract.Sms.TABLE_NAME + " (",
              "CREATE TABLE " + legacyTable + " (");
      db.execSQL(createNew);
      db.execSQL(
          "INSERT INTO "
              + legacyTable
              + " ("
              + DatabaseContract.Sms._ID
              + ", "
              + DatabaseContract.Sms.KEY_DATE
              + ", "
              + DatabaseContract.Sms.KEY_PERSON
              + ", "
              + DatabaseContract.Sms.KEY_READ
              + ", "
              + DatabaseContract.Sms.KEY_SEEN
              + ", "
              + DatabaseContract.Sms.KEY_SUBJECT
              + ", "
              + DatabaseContract.Sms.KEY_ADDRESS
              + ", "
              + DatabaseContract.Sms.KEY_BODY
              + ", "
              + DatabaseContract.Sms.KEY_CLEANED_SMS
              + ", "
              + DatabaseContract.Sms.KEY_VISIBILITY
              + ", "
              + DatabaseContract.Sms.KEY_SENDER_TYPE
              + ", "
              + DatabaseContract.Sms.KEY_CATEGORY_ID
              + ", "
              + (hasProviderId ? DatabaseContract.Sms.KEY_PROVIDER_ID + ", " : "")
              + DatabaseContract.Sms.KEY_SIMILAR_TO
              + ", "
              + DatabaseContract.Sms.KEY_SIM_SCORE
              + ", "
              + DatabaseContract.Sms.KEY_CREATED_AT
              + ", "
              + DatabaseContract.Sms.KEY_UPDATED_AT
              + ") SELECT "
              + DatabaseContract.Sms._ID
              + ", "
              + DatabaseContract.Sms.KEY_DATE
              + ", "
              + DatabaseContract.Sms.KEY_PERSON
              + ", "
              + DatabaseContract.Sms.KEY_READ
              + ", "
              + DatabaseContract.Sms.KEY_SEEN
              + ", "
              + DatabaseContract.Sms.KEY_SUBJECT
              + ", "
              + DatabaseContract.Sms.KEY_ADDRESS
              + ", "
              + DatabaseContract.Sms.KEY_BODY
              + ", "
              + DatabaseContract.Sms.KEY_CLEANED_SMS
              + ", "
              + DatabaseContract.Sms.KEY_VISIBILITY
              + ", "
              + DatabaseContract.Sms.KEY_SENDER_TYPE
              + ", "
              + DatabaseContract.Sms.KEY_CATEGORY_ID
              + ", "
              + (hasProviderId ? DatabaseContract.Sms.KEY_PROVIDER_ID + ", " : "")
              + DatabaseContract.Sms.KEY_SIMILAR_TO
              + ", "
              + DatabaseContract.Sms.KEY_SIM_SCORE
              + ", "
              + DatabaseContract.Sms.KEY_CREATED_AT
              + ", "
              + DatabaseContract.Sms.KEY_UPDATED_AT
              + " FROM "
              + DatabaseContract.Sms.TABLE_NAME);
      db.execSQL("DROP TABLE " + DatabaseContract.Sms.TABLE_NAME);
      db.execSQL("ALTER TABLE " + legacyTable + " RENAME TO " + DatabaseContract.Sms.TABLE_NAME);

      db.execSQL(
          "UPDATE "
              + DatabaseContract.Sms.TABLE_NAME
              + " SET "
              + DatabaseContract.Sms.KEY_CATEGORY_ID
              + " = 1 WHERE "
              + DatabaseContract.Sms.KEY_CATEGORY_ID
              + " IS NULL OR "
              + DatabaseContract.Sms.KEY_CATEGORY_ID
              + " NOT IN (SELECT "
              + DatabaseContract.Category._ID
              + " FROM "
              + DatabaseContract.Category.TABLE_NAME
              + ")");
      db.execSQL(
          "UPDATE "
              + DatabaseContract.Sms.TABLE_NAME
              + " SET "
              + DatabaseContract.Sms.KEY_SIMILAR_TO
              + " = 0 WHERE "
              + DatabaseContract.Sms.KEY_SIMILAR_TO
              + " IS NOT NULL AND "
              + DatabaseContract.Sms.KEY_SIMILAR_TO
              + " != 0 AND "
              + DatabaseContract.Sms.KEY_SIMILAR_TO
              + " NOT IN (SELECT "
              + DatabaseContract.Sms._ID
              + " FROM "
              + DatabaseContract.Sms.TABLE_NAME
              + ")");

      for (String createIndex : SMS_INDEXES_V3) {
        db.execSQL(createIndex);
      }
      for (String createIndex : SMS_INDEXES_V4) {
        db.execSQL(createIndex);
      }
    }
    ensureTriggers(db);
  }

  // Downgrade spike outcome (see task-3 report): the v3 query set passes
  // against the v4 schema, but dropping provider_id would silently destroy
  // dedupe keys and cause re-import duplicates on re-upgrade. Refuse instead;
  // the transaction rolls back so the newer database stays intact.
  @Override
  public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    throw new SQLiteException(
        "Downgrade refused: schema "
            + oldVersion
            + " -> "
            + newVersion
            + " (supported schema is "
            + DatabaseContract.DATABASE_VERSION
            + "); database left untouched, restore a backup made by this version"
            + " or reinstall the newer app version");
  }

  private static boolean hasColumn(SQLiteDatabase db, String table, String column) {
    try (Cursor cursor = db.rawQuery("PRAGMA table_info(" + table + ")", null)) {
      while (cursor.moveToNext()) {
        if (column.equals(cursor.getString(1))) {
          return true;
        }
      }
    }
    return false;
  }

  private static boolean triggerExists(SQLiteDatabase db, String triggerName) {
    try (Cursor cursor =
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='trigger' AND name=?",
            new String[] {triggerName})) {
      return cursor.moveToFirst();
    }
  }

  private static String triggerName(String table) {
    return table + "_update_at_trigger";
  }

  // Recreate-then-assert inside the upgrade transaction. Only recreation or
  // assert failure throws (rolling the upgrade back); merely missing
  // triggers are recreated.
  private void ensureTriggers(SQLiteDatabase db) {
    db.execSQL("DROP TRIGGER IF EXISTS " + triggerName(DatabaseContract.Sms.TABLE_NAME));
    db.execSQL(DatabaseContract.Sms.UPDATE_AT_TRIGGER);
    if (!triggerExists(db, triggerName(DatabaseContract.Config.TABLE_NAME))) {
      db.execSQL(DatabaseContract.Config.UPDATE_AT_TRIGGER);
    }
    if (!triggerExists(db, triggerName(DatabaseContract.Category.TABLE_NAME))) {
      db.execSQL(DatabaseContract.Category.UPDATE_AT_TRIGGER);
    }
    String[] expected = {
      triggerName(DatabaseContract.Config.TABLE_NAME),
      triggerName(DatabaseContract.Category.TABLE_NAME),
      triggerName(DatabaseContract.Sms.TABLE_NAME)
    };
    for (String name : expected) {
      if (!triggerExists(db, name)) {
        throw new SQLiteException("Missing update_at trigger after recreation: " + name);
      }
    }
  }

  private static boolean isSelfTrained(long id, long similarTo) {
    return similarTo != 0 && similarTo == id;
  }

  // Merge the TRAINED_COLUMNS group from a trained duplicate into the
  // surviving (lowest _id) row, remap similar_to references, delete losers.
  private void dedupeProviderIds(SQLiteDatabase db) {
    List<Long> duplicateProviders = new ArrayList<>();
    try (Cursor cursor =
        db.rawQuery(
            "SELECT "
                + DatabaseContract.Sms.KEY_PROVIDER_ID
                + " FROM "
                + DatabaseContract.Sms.TABLE_NAME
                + " WHERE "
                + DatabaseContract.Sms.KEY_PROVIDER_ID
                + " IS NOT NULL GROUP BY "
                + DatabaseContract.Sms.KEY_PROVIDER_ID
                + " HAVING COUNT(*) > 1",
            null)) {
      while (cursor.moveToNext()) {
        duplicateProviders.add(cursor.getLong(0));
      }
    }
    for (long providerId : duplicateProviders) {
      List<long[]> rows = new ArrayList<>();
      List<Long> rowCategories = new ArrayList<>();
      List<Double> rowScores = new ArrayList<>();
      List<Boolean> rowCategoryNull = new ArrayList<>();
      List<Boolean> rowScoreNull = new ArrayList<>();
      try (Cursor cursor =
          db.query(
              DatabaseContract.Sms.TABLE_NAME,
              new String[] {
                DatabaseContract.Sms._ID,
                DatabaseContract.Sms.KEY_CATEGORY_ID,
                DatabaseContract.Sms.KEY_SIMILAR_TO,
                DatabaseContract.Sms.KEY_SIM_SCORE
              },
              DatabaseContract.Sms.KEY_PROVIDER_ID + " = ?",
              new String[] {String.valueOf(providerId)},
              null,
              null,
              DatabaseContract.Sms._ID + " ASC")) {
        while (cursor.moveToNext()) {
          rows.add(new long[] {cursor.getLong(0), cursor.getLong(2)});
          int catIndex = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_CATEGORY_ID);
          rowCategoryNull.add(cursor.isNull(catIndex));
          rowCategories.add(cursor.getLong(catIndex));
          int scoreIndex = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_SIM_SCORE);
          rowScoreNull.add(cursor.isNull(scoreIndex));
          rowScores.add(cursor.getDouble(scoreIndex));
        }
      }
      if (rows.size() < 2) {
        continue;
      }
      long winnerId = rows.get(0)[0];
      boolean winnerTrained = isSelfTrained(winnerId, rows.get(0)[1]);
      for (int i = 1; i < rows.size(); i++) {
        long loserId = rows.get(i)[0];
        if (!winnerTrained && isSelfTrained(loserId, rows.get(i)[1])) {
          ContentValues values = new ContentValues();
          if (rowCategoryNull.get(i)) {
            values.putNull(DatabaseContract.Sms.KEY_CATEGORY_ID);
          } else {
            values.put(DatabaseContract.Sms.KEY_CATEGORY_ID, rowCategories.get(i));
          }
          values.put(DatabaseContract.Sms.KEY_SIMILAR_TO, winnerId);
          if (rowScoreNull.get(i)) {
            values.putNull(DatabaseContract.Sms.KEY_SIM_SCORE);
          } else {
            values.put(DatabaseContract.Sms.KEY_SIM_SCORE, rowScores.get(i));
          }
          db.update(
              DatabaseContract.Sms.TABLE_NAME,
              values,
              DatabaseContract.Sms._ID + " = ?",
              new String[] {String.valueOf(winnerId)});
          winnerTrained = true;
        }
        db.execSQL(
            "UPDATE "
                + DatabaseContract.Sms.TABLE_NAME
                + " SET "
                + DatabaseContract.Sms.KEY_SIMILAR_TO
                + " = "
                + winnerId
                + " WHERE "
                + DatabaseContract.Sms.KEY_SIMILAR_TO
                + " = "
                + loserId);
        db.delete(
            DatabaseContract.Sms.TABLE_NAME,
            DatabaseContract.Sms._ID + " = ?",
            new String[] {String.valueOf(loserId)});
      }
    }
  }

  @Override
  public void onOpen(SQLiteDatabase db) {
    super.onOpen(db);
    db.setForeignKeyConstraintsEnabled(true);
    ensureUnknownCategory(db);
  }

  // Pinned seed: verify-first (mirrors CategoryDao.ensureDefaultsExist),
  // then idempotent INSERT OR IGNORE. Never overwrites an existing _ID=1.
  private void ensureUnknownCategory(SQLiteDatabase db) {
    boolean categoryExists = false;
    try (Cursor cursor =
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            new String[] {DatabaseContract.Category.TABLE_NAME})) {
      categoryExists = cursor.moveToFirst();
    }
    if (!categoryExists) {
      return;
    }
    try (Cursor cursor =
        db.query(
            DatabaseContract.Category.TABLE_NAME,
            new String[] {DatabaseContract.Category._ID},
            DatabaseContract.Category._ID + " = ?",
            new String[] {"1"},
            null,
            null,
            null)) {
      if (cursor.moveToFirst()) {
        return;
      }
    }
    // Color.WHITE is -1, matching createCategoryTable / CategoryDao seed.
    db.execSQL(
        "INSERT OR IGNORE INTO "
            + DatabaseContract.Category.TABLE_NAME
            + " ("
            + DatabaseContract.Category._ID
            + ", "
            + DatabaseContract.Category.KEY_NAME
            + ", "
            + DatabaseContract.Category.KEY_COLOR
            + ", "
            + DatabaseContract.Category.KEY_VISIBILITY
            + ") VALUES (1, 'Unknown', '-1', 1)");
  }
}
