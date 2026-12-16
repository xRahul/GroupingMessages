package in.rahulja.groupingmessages.data.db;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;
import in.rahulja.groupingmessages.data.mapping.SmsMapper;
import in.rahulja.groupingmessages.model.Sms;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class SmsDaoQueries {

  private SmsDaoQueries() {}

  static List<Map<String, String>> getAll(Context context) {
    return queryMaps(context, null, null);
  }

  static List<Map<String, String>> getSelfTrained(Context context) {

    String selection = DatabaseContract.Sms._ID + " = " + DatabaseContract.Sms.KEY_SIMILAR_TO;

    Log.i(SmsDao.TAG, "getSelfTrained, selection= " + selection);
    return queryMaps(context, selection, null);
  }

  static List<Map<String, String>> getByIds(Context context, List<Long> ids) {
    List<Map<String, String>> rows = new ArrayList<>();
    if (ids == null || ids.isEmpty()) {
      return rows;
    }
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
      rows.addAll(
          queryMaps(
              context, DatabaseContract.Sms._ID + " IN (" + placeholders + ")", selectionArgs));
    }
    return rows;
  }

  static Map<String, String> getById(Context context, long smsId) {

    Map<String, String> smsMap = null;

    String selection = DatabaseContract.Sms._ID + SmsDao.EQUALS_QUESTION;
    String[] selectionArgs = {String.valueOf(smsId)};

    SQLiteDatabase db = AppDatabase.get(context);
    try (Cursor cursor =
        db.query(
            DatabaseContract.Sms.TABLE_NAME,
            DatabaseContract.Sms.KEY_ARRAY,
            selection,
            selectionArgs,
            null,
            null,
            null)) {
      if (cursor != null && cursor.moveToFirst()) {
        smsMap = smsMapFromCursor(cursor);
      }
    }
    return smsMap;
  }

  static List<Map<String, String>> getVisibleMapsByCategory(Context context, long categoryId) {

    String selection =
        DatabaseContract.Sms.KEY_CATEGORY_ID
            + SmsDao.EQUALS_QUESTION
            + " AND "
            + DatabaseContract.Sms.KEY_VISIBILITY
            + SmsDao.EQUALS_QUESTION;
    String[] selectionArgs = {String.valueOf(categoryId), String.valueOf(1)};

    return queryMaps(context, selection, selectionArgs);
  }

  static List<Sms> getVisibleByCategory(Context context, long categoryId) {

    String selection =
        DatabaseContract.Sms.KEY_CATEGORY_ID
            + SmsDao.EQUALS_QUESTION
            + " AND "
            + DatabaseContract.Sms.KEY_VISIBILITY
            + SmsDao.EQUALS_QUESTION;
    String[] selectionArgs = {String.valueOf(categoryId), String.valueOf(1)};

    return querySms(context, selection, selectionArgs);
  }

  static List<Sms> getAllVisible(Context context) {
    return querySms(
        context,
        DatabaseContract.Sms.KEY_VISIBILITY + SmsDao.EQUALS_QUESTION,
        new String[] {String.valueOf(1)});
  }

  /**
   * One bounded keyset page of visible rows in a category, newest first (date DESC, _id DESC). Pass
   * afterId &lt; 0 for the first page; otherwise only rows strictly after (afterDate, afterId) in
   * that order return, so concatenated pages are disjoint and union-complete even when rows share
   * one date-ms. limit &lt;= 0 returns an empty list.
   */
  static List<Sms> getVisibleByCategoryPage(
      Context context, long categoryId, long afterDate, long afterId, int limit) {
    if (limit <= 0) {
      return new ArrayList<>();
    }
    List<String> selectionArgs = new ArrayList<>();
    selectionArgs.add(String.valueOf(categoryId));
    selectionArgs.add(String.valueOf(1));
    String selection =
        DatabaseContract.Sms.KEY_CATEGORY_ID
            + SmsDao.EQUALS_QUESTION
            + " AND "
            + DatabaseContract.Sms.KEY_VISIBILITY
            + SmsDao.EQUALS_QUESTION
            + keysetClause(afterDate, afterId, selectionArgs);
    return querySms(
        context,
        selection,
        selectionArgs.toArray(new String[0]),
        SmsDao.KEYSET_SORT_ORDER,
        String.valueOf(limit));
  }

  /** All-categories counterpart of {@link #getVisibleByCategoryPage}. */
  static List<Sms> getAllVisiblePage(Context context, long afterDate, long afterId, int limit) {
    if (limit <= 0) {
      return new ArrayList<>();
    }
    List<String> selectionArgs = new ArrayList<>();
    selectionArgs.add(String.valueOf(1));
    String selection =
        DatabaseContract.Sms.KEY_VISIBILITY
            + SmsDao.EQUALS_QUESTION
            + keysetClause(afterDate, afterId, selectionArgs);
    return querySms(
        context,
        selection,
        selectionArgs.toArray(new String[0]),
        SmsDao.KEYSET_SORT_ORDER,
        String.valueOf(limit));
  }

  // Appends "AND (date < ? OR (date = ? AND _id < ?))" for follow-up pages.
  private static String keysetClause(long afterDate, long afterId, List<String> selectionArgs) {
    if (afterId < 0) {
      return "";
    }
    selectionArgs.add(String.valueOf(afterDate));
    selectionArgs.add(String.valueOf(afterDate));
    selectionArgs.add(String.valueOf(afterId));
    return " AND ("
        + DatabaseContract.Sms.KEY_DATE
        + " < ? OR ("
        + DatabaseContract.Sms.KEY_DATE
        + " = ? AND "
        + DatabaseContract.Sms._ID
        + " < ?))";
  }

  private static List<Sms> querySms(Context context, String selection, String[] selectionArgs) {
    return querySms(
        context, selection, selectionArgs, DatabaseContract.Sms.DEFAULT_SORT_ORDER, null);
  }

  private static List<Sms> querySms(
      Context context, String selection, String[] selectionArgs, String orderBy, String limit) {

    List<Sms> smsList = new ArrayList<>();
    SQLiteDatabase db = AppDatabase.get(context);
    try (Cursor cursor =
        db.query(
            DatabaseContract.Sms.TABLE_NAME,
            DatabaseContract.Sms.KEY_ARRAY,
            selection,
            selectionArgs,
            null,
            null,
            orderBy,
            limit)) {
      while (cursor != null && cursor.moveToNext()) {
        smsList.add(SmsMapper.fromCursor(cursor));
      }
    }
    return smsList;
  }

  static List<Map<String, String>> getCategoryIdsWithSmsCount(Context context) {

    List<Map<String, String>> categoryIdsWithSmsCount = new ArrayList<>();

    String[] projection = {
      DatabaseContract.Sms.KEY_CATEGORY_ID,
      DatabaseContract.Sms.KEY_READ,
      "COUNT(" + DatabaseContract.Sms.KEY_CATEGORY_ID + ") as " + SmsDao.SMS_COUNT
    };

    String selection = DatabaseContract.Sms.KEY_VISIBILITY + SmsDao.EQUALS_QUESTION;
    String[] selectionArgs = {String.valueOf(1)};

    SQLiteDatabase db = AppDatabase.get(context);
    try (Cursor cursor =
        db.query(
            DatabaseContract.Sms.TABLE_NAME,
            projection,
            selection,
            selectionArgs,
            DatabaseContract.Sms.KEY_CATEGORY_ID + ", " + DatabaseContract.Sms.KEY_READ,
            null,
            DatabaseContract.Sms.DEFAULT_SORT_ORDER)) {
      while (cursor != null && cursor.moveToNext()) {
        int indexCategoryId = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_CATEGORY_ID);
        int indexRead = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_READ);
        int indexSmsCount = cursor.getColumnIndexOrThrow(SmsDao.SMS_COUNT);

        Map<String, String> categorySmsCount = new HashMap<>();
        categorySmsCount.put(
            DatabaseContract.Sms.KEY_CATEGORY_ID, String.valueOf(cursor.getLong(indexCategoryId)));
        categorySmsCount.put(
            DatabaseContract.Sms.KEY_READ, String.valueOf(cursor.getLong(indexRead)));
        categorySmsCount.put(SmsDao.SMS_COUNT, String.valueOf(cursor.getLong(indexSmsCount)));

        categoryIdsWithSmsCount.add(categorySmsCount);
      }
    }

    Log.i("GM/getCatsSmsCount", categoryIdsWithSmsCount.toString());
    return categoryIdsWithSmsCount;
  }

  static int countAll(Context context) {

    SQLiteDatabase db = AppDatabase.get(context);
    try (Cursor cursor =
        db.query(
            DatabaseContract.Sms.TABLE_NAME,
            new String[] {"COUNT(*)"},
            null,
            null,
            null,
            null,
            null)) {
      if (cursor != null && cursor.moveToFirst()) {
        return cursor.getInt(0);
      }
    }
    return 0;
  }

  static int countUnreadInCategory(Context context, long categoryId) {

    String selection =
        DatabaseContract.Sms.KEY_CATEGORY_ID
            + SmsDao.EQUALS_QUESTION
            + " AND "
            + DatabaseContract.Sms.KEY_READ
            + " = 0";
    String[] selectionArgs = {String.valueOf(categoryId)};

    SQLiteDatabase db = AppDatabase.get(context);
    try (Cursor cursor =
        db.query(
            DatabaseContract.Sms.TABLE_NAME,
            new String[] {"COUNT(*)"},
            selection,
            selectionArgs,
            null,
            null,
            null)) {
      if (cursor != null && cursor.moveToFirst()) {
        return cursor.getInt(0);
      }
    }
    return 0;
  }

  private static List<Map<String, String>> queryMaps(
      Context context, String selection, String[] selectArgs) {

    List<Map<String, String>> smsList = new ArrayList<>();

    SQLiteDatabase db = AppDatabase.get(context);
    try (Cursor cursor =
        db.query(
            DatabaseContract.Sms.TABLE_NAME,
            DatabaseContract.Sms.KEY_ARRAY,
            selection,
            selectArgs,
            null,
            null,
            DatabaseContract.Sms.DEFAULT_SORT_ORDER)) {
      while (cursor != null && cursor.moveToNext()) {
        smsList.add(smsMapFromCursor(cursor));
      }
    }

    return smsList;
  }

  private static Map<String, String> smsMapFromCursor(Cursor cursor) {

    Map<String, String> tempSms = new HashMap<>();

    for (String key : DatabaseContract.Sms.KEY_ARRAY) {
      int index = cursor.getColumnIndexOrThrow(key);
      switch (key) {
        case DatabaseContract.Sms._ID:
        case DatabaseContract.Sms.KEY_DATE:
        case DatabaseContract.Sms.KEY_PERSON:
        case DatabaseContract.Sms.KEY_READ:
        case DatabaseContract.Sms.KEY_SEEN:
        case DatabaseContract.Sms.KEY_VISIBILITY:
        case DatabaseContract.Sms.KEY_SENDER_TYPE:
        case DatabaseContract.Sms.KEY_CATEGORY_ID:
        case DatabaseContract.Sms.KEY_SIMILAR_TO:
          tempSms.put(key, String.valueOf(cursor.getLong(index)));
          break;
        case DatabaseContract.Sms.KEY_PROVIDER_ID:
          tempSms.put(key, cursor.isNull(index) ? null : String.valueOf(cursor.getLong(index)));
          break;
        case DatabaseContract.Sms.KEY_CREATED_AT:
        case DatabaseContract.Sms.KEY_UPDATED_AT:
          // legacy maps excluded timestamp columns
          continue;
        case DatabaseContract.Sms.KEY_SIM_SCORE:
          tempSms.put(key, String.valueOf(cursor.getFloat(index)));
          break;
        default:
          tempSms.put(key, cursor.getString(index));
          break;
      }
    }

    return tempSms;
  }
}
