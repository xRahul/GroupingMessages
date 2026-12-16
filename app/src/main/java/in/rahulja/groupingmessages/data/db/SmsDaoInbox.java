package in.rahulja.groupingmessages.data.db;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;
import java.util.List;
import java.util.Map;

final class SmsDaoInbox {

  private SmsDaoInbox() {}

  /** Current persisted inbox watermark (lastSmsTime), 0 when never synced. */
  static long getInboxWatermark(Context context) {
    return ConfigDao.getLong(context, SmsDao.LAST_SMS_TIME_CONFIG, 0L);
  }

  /** Persists the inbox watermark if it advanced past the stored value. */
  static void persistInboxWatermark(Context context, long watermarkMs) {
    if (watermarkMs != getInboxWatermark(context)) {
      ConfigDao.put(context, SmsDao.LAST_SMS_TIME_CONFIG, String.valueOf(watermarkMs));
    }
  }

  static long storeTrainedInboxSms(Context context, List<Map<String, String>> trainedInboxSms) {
    SmsDao.InboxStoreResult result =
        storeTrainedInboxSmsBatch(context, trainedInboxSms, getInboxWatermark(context), false);
    persistInboxWatermark(context, result.watermarkMs);
    return result.storedCount;
  }

  /**
   * Stores one inbox batch in a single transaction without persisting the watermark: the caller
   * carries {@code watermarkMs}/{@code watermarkFrozen} across batches and persists once at sync
   * end via {@link #persistInboxWatermark}. This preserves the whole-list semantics (watermark
   * advances only over the contiguously succeeded prefix, frozen after the first failure) while the
   * sync loop streams bounded batches.
   */
  static SmsDao.InboxStoreResult storeTrainedInboxSmsBatch(
      Context context,
      List<Map<String, String>> trainedInboxSms,
      long watermarkMs,
      boolean watermarkFrozen) {

    long numSmsStored = 0;
    long numSmsDuplicate = 0;
    long numSmsError = 0;
    long tempLastSmsTime = watermarkMs;
    // Watermark may only advance over the contiguously succeeded prefix:
    // after the first failure it stays put so the failed row (and the whole
    // boundary window) is re-fetched and retried on the next sync.
    boolean frozen = watermarkFrozen;

    SQLiteDatabase localDb = AppDatabase.get(context);
    localDb.beginTransaction();
    try {
      for (Map<String, String> trainedSmsMap : trainedInboxSms) {

        long longDate;
        long insertResult;
        try {
          longDate = Long.parseLong(trainedSmsMap.get(DatabaseContract.Sms.KEY_DATE));
          insertResult = SmsDaoMutations.insertInTransaction(localDb, trainedSmsMap);
        } catch (Exception e) {
          numSmsError += 1;
          frozen = true;
          // Never log the row: it contains the sender address and message body.
          Log.e("GM/insertSms", "Some error occured while inserting sms", e);
          continue;
        }

        if (insertResult >= 0) {
          numSmsStored += 1;
          if (!frozen) {
            tempLastSmsTime = Math.max(tempLastSmsTime, longDate);
          }
        } else if (insertResult == SmsDao.INSERT_DUPLICATE) {
          numSmsDuplicate += 1;
          if (!frozen) {
            tempLastSmsTime = Math.max(tempLastSmsTime, longDate);
          }
        } else {
          numSmsError += 1;
          frozen = true;
          // Never log the row: it contains the sender address and message body.
          Log.e("GM/insertSms", "Insert failed with result " + insertResult);
        }
      }
      localDb.setTransactionSuccessful();
    } finally {
      localDb.endTransaction();
    }

    Log.i(
        SmsDao.GM_STORE_TRAINED_INBOX_SMS, "Number of sms inserted successfully: " + numSmsStored);
    Log.i(SmsDao.GM_STORE_TRAINED_INBOX_SMS, "Number of duplicate sms skipped: " + numSmsDuplicate);

    if (numSmsError > 0) {
      Log.e(SmsDao.GM_STORE_TRAINED_INBOX_SMS, "Number of sms failed to insert: " + numSmsError);
    }

    return new SmsDao.InboxStoreResult(numSmsStored, tempLastSmsTime, frozen);
  }

  static SmsDao.RetrainResult storeReTrainedSms(
      Context context, List<Map<String, String>> retrainedSmsList) {

    long numSmsUpdated = 0;
    long numSmsSkipped = 0;

    SQLiteDatabase localDb = AppDatabase.get(context);
    localDb.beginTransaction();
    try {
      for (Map<String, String> reTrainedSmsMap : retrainedSmsList) {

        long updateSmsRowId = SmsDaoMutations.updateMapInTransaction(localDb, reTrainedSmsMap);

        if (updateSmsRowId > 0) {
          numSmsUpdated += 1;
        } else {
          numSmsSkipped += 1;
        }
      }
      localDb.setTransactionSuccessful();
    } finally {
      localDb.endTransaction();
    }

    return new SmsDao.RetrainResult(numSmsUpdated, numSmsSkipped);
  }
}
