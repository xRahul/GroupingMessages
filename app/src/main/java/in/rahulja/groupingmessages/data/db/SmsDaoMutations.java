package in.rahulja.groupingmessages.data.db;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class SmsDaoMutations {

  private SmsDaoMutations() {}

  /**
   * Restores a snapshot taken before {@link #deleteSmsByIds}. Hidden self-trained rows are made
   * visible again; removed untrained rows are reinserted. Returns the actual number of rows
   * inserted or made visible: a row whose provider_id now belongs to a different existing row is
   * not counted as inserted; instead the trained/model group (see {@link
   * DatabaseContract.Sms#TRAINED_COLUMNS}) merges from the snapshot into that existing row when the
   * existing row is untrained and the snapshot row is self-trained (Task 3 dedupe rule).
   */
  static int restoreSms(Context context, List<Map<String, String>> rows) {
    if (rows == null || rows.isEmpty()) {
      return 0;
    }
    SQLiteDatabase db = AppDatabase.get(context);
    int restored = 0;
    db.beginTransaction();
    try {
      for (Map<String, String> row : rows) {
        String id = row.get(DatabaseContract.Sms._ID);
        String similarTo = row.get(DatabaseContract.Sms.KEY_SIMILAR_TO);
        String providerId = row.get(DatabaseContract.Sms.KEY_PROVIDER_ID);
        if (providerId != null && !providerId.isEmpty()) {
          long[] existing = findByProviderId(db, providerId);
          if (existing != null && !String.valueOf(existing[0]).equals(id)) {
            mergeTrainedGroupOnProviderConflict(db, existing, row);
            continue;
          }
        }
        if (id != null && id.equals(similarTo)) {
          ContentValues values = new ContentValues();
          values.put(
              DatabaseContract.Sms.KEY_VISIBILITY,
              Long.parseLong(row.get(DatabaseContract.Sms.KEY_VISIBILITY)));
          restored +=
              db.update(
                  DatabaseContract.Sms.TABLE_NAME,
                  values,
                  DatabaseContract.Sms._ID + SmsDao.EQUALS_QUESTION,
                  new String[] {id});
        } else if (insertInTransaction(db, row) >= 0) {
          restored++;
        }
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    return restored;
  }

  // Returns {_id, similar_to} of the row carrying providerId, or null.
  private static long[] findByProviderId(SQLiteDatabase db, String providerId) {
    try (Cursor cursor =
        db.query(
            DatabaseContract.Sms.TABLE_NAME,
            new String[] {DatabaseContract.Sms._ID, DatabaseContract.Sms.KEY_SIMILAR_TO},
            DatabaseContract.Sms.KEY_PROVIDER_ID + SmsDao.EQUALS_QUESTION,
            new String[] {providerId},
            null,
            null,
            null)) {
      if (cursor != null && cursor.moveToFirst()) {
        return new long[] {cursor.getLong(0), cursor.getLong(1)};
      }
    }
    return null;
  }

  private static boolean isSelfTrained(long id, long similarTo) {
    return similarTo != 0 && similarTo == id;
  }

  private static Long parseLongOrNull(String raw) {
    if (raw == null || raw.isEmpty()) {
      return null;
    }
    try {
      return Long.parseLong(raw);
    } catch (NumberFormatException e) {
      return null;
    }
  }

  // Task 3 merge rule: only an untrained existing row absorbs the snapshot's
  // trained group; an already self-trained existing row keeps its own group.
  // Rider (mirroring the dedupe remap in DatabaseHelper): rows whose
  // similar_to referenced the snapshot row are remapped to the surviving
  // existing row so no dangling reference keeps pointing at the lost id.
  private static void mergeTrainedGroupOnProviderConflict(
      SQLiteDatabase db, long[] existing, Map<String, String> snapshotRow) {
    long existingId = existing[0];
    Long snapshotId = parseLongOrNull(snapshotRow.get(DatabaseContract.Sms._ID));
    Long snapshotSimilarTo = parseLongOrNull(snapshotRow.get(DatabaseContract.Sms.KEY_SIMILAR_TO));
    if (snapshotId != null && snapshotId != existingId) {
      ContentValues remap = new ContentValues();
      remap.put(DatabaseContract.Sms.KEY_SIMILAR_TO, existingId);
      db.update(
          DatabaseContract.Sms.TABLE_NAME,
          remap,
          DatabaseContract.Sms.KEY_SIMILAR_TO + SmsDao.EQUALS_QUESTION,
          new String[] {String.valueOf(snapshotId)});
    }
    if (snapshotId == null
        || snapshotSimilarTo == null
        || isSelfTrained(existingId, existing[1])
        || !isSelfTrained(snapshotId, snapshotSimilarTo)) {
      return;
    }
    ContentValues values = new ContentValues();
    String categoryId = snapshotRow.get(DatabaseContract.Sms.KEY_CATEGORY_ID);
    if (categoryId == null || categoryId.isEmpty()) {
      values.putNull(DatabaseContract.Sms.KEY_CATEGORY_ID);
    } else {
      values.put(DatabaseContract.Sms.KEY_CATEGORY_ID, Long.parseLong(categoryId));
    }
    values.put(DatabaseContract.Sms.KEY_SIMILAR_TO, existingId);
    String simScore = snapshotRow.get(DatabaseContract.Sms.KEY_SIM_SCORE);
    if (simScore == null || simScore.isEmpty()) {
      values.putNull(DatabaseContract.Sms.KEY_SIM_SCORE);
    } else {
      values.put(DatabaseContract.Sms.KEY_SIM_SCORE, Double.parseDouble(simScore));
    }
    db.update(
        DatabaseContract.Sms.TABLE_NAME,
        values,
        DatabaseContract.Sms._ID + SmsDao.EQUALS_QUESTION,
        new String[] {String.valueOf(existingId)});
  }

  static void updateSmsData(Context context, Map<String, String> sms) {
    updateMap(context, sms);
  }

  static void setSmsAsRead(Context context, String smsId) {

    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Sms.KEY_READ, 1);

    updateById(context, Long.parseLong(smsId), values);
  }

  static void setAllCategorySmsAsRead(Context context, String categoryId) {

    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Sms.KEY_READ, 1);

    updateByCategoryId(context, Long.parseLong(categoryId), values);
  }

  static void deleteSmsByMap(Context context, Map<String, String> data) {

    SQLiteDatabase db = AppDatabase.get(context);

    if (data.get(DatabaseContract.Sms._ID).equals(data.get(DatabaseContract.Sms.KEY_SIMILAR_TO))) {
      // hide self-trained sms
      ContentValues values = new ContentValues();
      values.put(DatabaseContract.Sms.KEY_VISIBILITY, 0);
      long smsId = Long.parseLong(data.get(DatabaseContract.Sms._ID));
      updateById(context, smsId, values);
    } else {
      String selection = DatabaseContract.Sms._ID + SmsDao.EQUALS_QUESTION;
      String[] selectionArgs = {data.get(DatabaseContract.Sms._ID)};
      db.delete(DatabaseContract.Sms.TABLE_NAME, selection, selectionArgs);
    }
  }

  static void deleteAllSmsOfCategoryById(Context context, long categoryId) {

    SQLiteDatabase db = AppDatabase.get(context);

    // delete untrained sms first
    String selection =
        DatabaseContract.Sms.KEY_CATEGORY_ID
            + SmsDao.EQUALS_QUESTION
            + " and "
            + DatabaseContract.Sms._ID
            + " <> "
            + DatabaseContract.Sms.KEY_SIMILAR_TO;
    String[] selectionArgs = {String.valueOf(categoryId)};
    db.delete(DatabaseContract.Sms.TABLE_NAME, selection, selectionArgs);

    // hide remaining trained sms
    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Sms.KEY_VISIBILITY, 0);
    updateByCategoryId(context, categoryId, values);
  }

  static void deleteModel(Context context) {
    deleteModel(AppDatabase.get(context));
  }

  // Runs on the caller's handle so CategoryDao can span this update and the
  // category change in one transaction; never opens its own transaction.
  static void deleteModel(SQLiteDatabase db) {

    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Sms.KEY_CATEGORY_ID, SmsDao.UNKNOWN_CATEGORY_ID);
    values.put(DatabaseContract.Sms.KEY_SIMILAR_TO, 0);
    values.put(DatabaseContract.Sms.KEY_SIM_SCORE, 0.0);

    db.update(DatabaseContract.Sms.TABLE_NAME, values, null, null);
  }

  static void deleteModelForCategory(Context context, long categoryId) {
    deleteModelForCategory(AppDatabase.get(context), categoryId);
  }

  static void deleteModelForCategory(SQLiteDatabase db, long categoryId) {

    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Sms.KEY_CATEGORY_ID, SmsDao.UNKNOWN_CATEGORY_ID);
    values.put(DatabaseContract.Sms.KEY_SIMILAR_TO, 0);
    values.put(DatabaseContract.Sms.KEY_SIM_SCORE, 0.0);

    String selection = DatabaseContract.Sms.KEY_CATEGORY_ID + SmsDao.EQUALS_QUESTION;
    String[] selectionArgs = {String.valueOf(categoryId)};

    db.update(DatabaseContract.Sms.TABLE_NAME, values, selection, selectionArgs);
  }

  static int markRead(Context context, List<Long> ids) {
    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Sms.KEY_READ, 1);
    return updateIds(context, ids, values);
  }

  static int setVisibility(Context context, List<Long> ids, int visibility) {
    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Sms.KEY_VISIBILITY, visibility);
    return updateIds(context, ids, values);
  }

  static int changeCategory(Context context, List<Long> ids, long newCategoryId) {
    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Sms.KEY_CATEGORY_ID, newCategoryId);
    return updateIds(context, ids, values);
  }

  static int deleteByIds(Context context, List<Long> ids) {

    if (ids == null || ids.isEmpty()) {
      return 0;
    }

    StringBuilder placeholders = new StringBuilder();
    String[] selectionArgs = new String[ids.size()];
    for (int i = 0; i < ids.size(); i++) {
      placeholders.append("?");
      selectionArgs[i] = String.valueOf(ids.get(i));
      if (i < ids.size() - 1) {
        placeholders.append(",");
      }
    }

    SQLiteDatabase db = AppDatabase.get(context);
    return db.delete(
        DatabaseContract.Sms.TABLE_NAME,
        DatabaseContract.Sms._ID + " IN (" + placeholders + ")",
        selectionArgs);
  }

  /**
   * Batch delete matching the single-row contract: hide self-trained rows so their exemplar
   * survives, delete untrained rows. Chunked for large selections and atomic across the whole
   * batch.
   */
  static int deleteSmsByIds(Context context, List<Long> ids) {
    if (ids == null || ids.isEmpty()) {
      return 0;
    }

    SQLiteDatabase db = AppDatabase.get(context);
    db.beginTransaction();
    try {
      int affected = 0;
      for (int start = 0; start < ids.size(); start += SmsDao.MAX_SQL_VARIABLES) {
        int end = Math.min(start + SmsDao.MAX_SQL_VARIABLES, ids.size());
        List<Long> chunk = ids.subList(start, end);
        StringBuilder placeholders = new StringBuilder();
        String[] selectionArgs = new String[chunk.size()];
        for (int i = 0; i < chunk.size(); i++) {
          placeholders.append("?");
          selectionArgs[i] = String.valueOf(chunk.get(i));
          if (i < chunk.size() - 1) {
            placeholders.append(",");
          }
        }

        ContentValues hidden = new ContentValues();
        hidden.put(DatabaseContract.Sms.KEY_VISIBILITY, 0);
        affected +=
            db.update(
                DatabaseContract.Sms.TABLE_NAME,
                hidden,
                DatabaseContract.Sms._ID
                    + " IN ("
                    + placeholders
                    + ") AND "
                    + DatabaseContract.Sms._ID
                    + " = "
                    + DatabaseContract.Sms.KEY_SIMILAR_TO,
                selectionArgs);
        affected +=
            db.delete(
                DatabaseContract.Sms.TABLE_NAME,
                DatabaseContract.Sms._ID
                    + " IN ("
                    + placeholders
                    + ") AND "
                    + DatabaseContract.Sms._ID
                    + " != "
                    + DatabaseContract.Sms.KEY_SIMILAR_TO,
                selectionArgs);
      }
      db.setTransactionSuccessful();
      return affected;
    } finally {
      db.endTransaction();
    }
  }

  private static int updateIds(Context context, List<Long> ids, ContentValues values) {

    if (ids == null || ids.isEmpty()) {
      return 0;
    }

    SQLiteDatabase db = AppDatabase.get(context);
    int updated = 0;
    // Stay below SQLite's bind-variable limit for large selections.
    for (int start = 0; start < ids.size(); start += SmsDao.MAX_SQL_VARIABLES) {
      int end = Math.min(start + SmsDao.MAX_SQL_VARIABLES, ids.size());
      List<Long> chunk = ids.subList(start, end);
      StringBuilder placeholders = new StringBuilder();
      String[] selectionArgs = new String[chunk.size()];
      for (int i = 0; i < chunk.size(); i++) {
        placeholders.append("?");
        selectionArgs[i] = String.valueOf(chunk.get(i));
        if (i < chunk.size() - 1) {
          placeholders.append(",");
        }
      }
      updated +=
          db.update(
              DatabaseContract.Sms.TABLE_NAME,
              values,
              DatabaseContract.Sms._ID + " IN (" + placeholders + ")",
              selectionArgs);
    }
    return updated;
  }

  static long insertInTransaction(SQLiteDatabase db, Map<String, String> sms) {

    String providerIdValue = sms.get(DatabaseContract.Sms.KEY_PROVIDER_ID);
    if (providerIdValue != null && !providerIdValue.isEmpty()) {
      try (Cursor cursor =
          db.query(
              DatabaseContract.Sms.TABLE_NAME,
              new String[] {DatabaseContract.Sms._ID},
              DatabaseContract.Sms.KEY_PROVIDER_ID + SmsDao.EQUALS_QUESTION,
              new String[] {providerIdValue},
              null,
              null,
              null)) {
        if (cursor != null && cursor.moveToFirst()) {
          return SmsDao.INSERT_DUPLICATE;
        }
      }
    } else {
      // No provider_id: fall back to the content key so a boundary-window
      // re-scan does not duplicate the row.
      StringBuilder selection =
          new StringBuilder(DatabaseContract.Sms.KEY_PROVIDER_ID + " IS NULL");
      List<String> selectionArgs = new ArrayList<>();
      appendEquality(
          selection,
          selectionArgs,
          DatabaseContract.Sms.KEY_DATE,
          sms.get(DatabaseContract.Sms.KEY_DATE));
      appendEquality(
          selection,
          selectionArgs,
          DatabaseContract.Sms.KEY_ADDRESS,
          sms.get(DatabaseContract.Sms.KEY_ADDRESS));
      appendEquality(
          selection,
          selectionArgs,
          DatabaseContract.Sms.KEY_BODY,
          sms.get(DatabaseContract.Sms.KEY_BODY));
      try (Cursor cursor =
          db.query(
              DatabaseContract.Sms.TABLE_NAME,
              new String[] {DatabaseContract.Sms._ID},
              selection.toString(),
              selectionArgs.toArray(new String[0]),
              null,
              null,
              null)) {
        if (cursor != null && cursor.moveToFirst()) {
          return SmsDao.INSERT_DUPLICATE;
        }
      }
    }

    ContentValues values = contentValuesFromMap(sms);
    return db.insertWithOnConflict(
        DatabaseContract.Sms.TABLE_NAME, null, values, SQLiteDatabase.CONFLICT_IGNORE);
  }

  private static void appendEquality(
      StringBuilder selection, List<String> selectionArgs, String column, String value) {
    if (value == null) {
      selection.append(" AND ").append(column).append(" IS NULL");
    } else {
      selection.append(" AND ").append(column).append(SmsDao.EQUALS_QUESTION);
      selectionArgs.add(value);
    }
  }

  private static long updateMap(Context context, Map<String, String> sms) {

    SQLiteDatabase db = AppDatabase.get(context);
    return updateMapInTransaction(db, sms);
  }

  static long updateMapInTransaction(SQLiteDatabase db, Map<String, String> sms) {

    ContentValues values = contentValuesFromMap(sms);

    String selection = DatabaseContract.Sms._ID + SmsDao.EQUALS_QUESTION;
    String[] selectionArgs = {String.valueOf(Long.parseLong(sms.get(DatabaseContract.Sms._ID)))};

    return db.update(DatabaseContract.Sms.TABLE_NAME, values, selection, selectionArgs);
  }

  private static void updateById(Context context, long smsId, ContentValues values) {

    String selection = DatabaseContract.Sms._ID + SmsDao.EQUALS_QUESTION;
    String[] selectionArgs = {String.valueOf(smsId)};

    SQLiteDatabase db = AppDatabase.get(context);
    db.update(DatabaseContract.Sms.TABLE_NAME, values, selection, selectionArgs);
  }

  private static void updateByCategoryId(Context context, long categoryId, ContentValues values) {

    String selection = DatabaseContract.Sms.KEY_CATEGORY_ID + SmsDao.EQUALS_QUESTION;
    String[] selectionArgs = {String.valueOf(categoryId)};

    SQLiteDatabase db = AppDatabase.get(context);
    db.update(DatabaseContract.Sms.TABLE_NAME, values, selection, selectionArgs);
  }

  private static ContentValues contentValuesFromMap(Map<String, String> sms) {

    ContentValues values = new ContentValues();
    values.put(
        DatabaseContract.Sms.KEY_DATE, Long.parseLong(sms.get(DatabaseContract.Sms.KEY_DATE)));
    values.put(
        DatabaseContract.Sms.KEY_PERSON, Long.parseLong(sms.get(DatabaseContract.Sms.KEY_PERSON)));
    values.put(
        DatabaseContract.Sms.KEY_READ, Long.parseLong(sms.get(DatabaseContract.Sms.KEY_READ)));
    values.put(
        DatabaseContract.Sms.KEY_SEEN, Long.parseLong(sms.get(DatabaseContract.Sms.KEY_SEEN)));
    values.put(DatabaseContract.Sms.KEY_SUBJECT, sms.get(DatabaseContract.Sms.KEY_SUBJECT));
    values.put(DatabaseContract.Sms.KEY_BODY, sms.get(DatabaseContract.Sms.KEY_BODY));
    values.put(DatabaseContract.Sms.KEY_CLEANED_SMS, sms.get(DatabaseContract.Sms.KEY_CLEANED_SMS));
    values.put(
        DatabaseContract.Sms.KEY_VISIBILITY,
        Long.parseLong(sms.get(DatabaseContract.Sms.KEY_VISIBILITY)));
    values.put(
        DatabaseContract.Sms.KEY_SENDER_TYPE,
        Long.parseLong(sms.get(DatabaseContract.Sms.KEY_SENDER_TYPE)));
    values.put(DatabaseContract.Sms.KEY_ADDRESS, sms.get(DatabaseContract.Sms.KEY_ADDRESS));
    values.put(
        DatabaseContract.Sms.KEY_SIMILAR_TO,
        Long.parseLong(sms.get(DatabaseContract.Sms.KEY_SIMILAR_TO)));
    values.put(
        DatabaseContract.Sms.KEY_SIM_SCORE,
        Double.parseDouble(sms.get(DatabaseContract.Sms.KEY_SIM_SCORE)));
    values.put(
        DatabaseContract.Sms.KEY_CATEGORY_ID,
        Long.parseLong(sms.get(DatabaseContract.Sms.KEY_CATEGORY_ID)));
    String providerId = sms.get(DatabaseContract.Sms.KEY_PROVIDER_ID);
    if (providerId != null && !providerId.isEmpty()) {
      values.put(DatabaseContract.Sms.KEY_PROVIDER_ID, Long.parseLong(providerId));
    }

    return values;
  }
}
