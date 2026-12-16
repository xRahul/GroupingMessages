package in.rahulja.groupingmessages.data.db;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import in.rahulja.groupingmessages.model.Sms;
import java.util.List;
import java.util.Map;

public final class SmsDao {

  static final String TAG = "GM/SmsDao";
  private static final String GM_CURSOR = "GM/cursor";
  private static final String CURSOR_IS_NULL = "Cursor is null: ";
  static final String GM_STORE_TRAINED_INBOX_SMS = "GM/storeTrainedInboxSms";
  static final String LAST_SMS_TIME_CONFIG = "lastSmsTime";
  static final String SMS_COUNT = "sms_count";
  static final String EQUALS_QUESTION = " = ? ";
  static final long UNKNOWN_CATEGORY_ID = 1L;
  static final long INSERT_DUPLICATE = -2L;
  static final int MAX_SQL_VARIABLES = 900;

  /** Bounded page size for keyset list consumption (SmsListViewModel refresh loop). */
  public static final int PAGE_SIZE = 200;

  // Keyset order: deterministic across pages even when rows share one date-ms.
  static final String KEYSET_SORT_ORDER =
      DatabaseContract.Sms.KEY_DATE + " DESC, " + DatabaseContract.Sms._ID + " DESC";

  private SmsDao() {}

  public static List<Map<String, String>> getAll(Context context) {
    return SmsDaoQueries.getAll(context);
  }

  public static List<Map<String, String>> getSelfTrained(Context context) {
    return SmsDaoQueries.getSelfTrained(context);
  }

  public static List<Map<String, String>> getByIds(Context context, List<Long> ids) {
    return SmsDaoQueries.getByIds(context, ids);
  }

  public static int restoreSms(Context context, List<Map<String, String>> rows) {
    return SmsDaoMutations.restoreSms(context, rows);
  }

  public static Map<String, String> getById(Context context, long smsId) {
    return SmsDaoQueries.getById(context, smsId);
  }

  public static List<Map<String, String>> getVisibleMapsByCategory(
      Context context, long categoryId) {
    return SmsDaoQueries.getVisibleMapsByCategory(context, categoryId);
  }

  public static List<Sms> getVisibleByCategory(Context context, long categoryId) {
    return SmsDaoQueries.getVisibleByCategory(context, categoryId);
  }

  public static List<Sms> getAllVisible(Context context) {
    return SmsDaoQueries.getAllVisible(context);
  }

  public static List<Sms> getVisibleByCategoryPage(
      Context context, long categoryId, long afterDate, long afterId, int limit) {
    return SmsDaoQueries.getVisibleByCategoryPage(context, categoryId, afterDate, afterId, limit);
  }

  public static List<Sms> getAllVisiblePage(
      Context context, long afterDate, long afterId, int limit) {
    return SmsDaoQueries.getAllVisiblePage(context, afterDate, afterId, limit);
  }

  /** Per-batch inbox store outcome: stored count plus carried watermark state. */
  public static final class InboxStoreResult {
    public final long storedCount;
    public final long watermarkMs;
    public final boolean watermarkFrozen;

    InboxStoreResult(long storedCount, long watermarkMs, boolean watermarkFrozen) {
      this.storedCount = storedCount;
      this.watermarkMs = watermarkMs;
      this.watermarkFrozen = watermarkFrozen;
    }
  }

  public static long getInboxWatermark(Context context) {
    return SmsDaoInbox.getInboxWatermark(context);
  }

  public static void persistInboxWatermark(Context context, long watermarkMs) {
    SmsDaoInbox.persistInboxWatermark(context, watermarkMs);
  }

  public static long storeTrainedInboxSms(
      Context context, List<Map<String, String>> trainedInboxSms) {
    return SmsDaoInbox.storeTrainedInboxSms(context, trainedInboxSms);
  }

  public static InboxStoreResult storeTrainedInboxSmsBatch(
      Context context,
      List<Map<String, String>> trainedInboxSms,
      long watermarkMs,
      boolean watermarkFrozen) {
    return SmsDaoInbox.storeTrainedInboxSmsBatch(
        context, trainedInboxSms, watermarkMs, watermarkFrozen);
  }

  /** Updated rows plus rows skipped because their id no longer exists. */
  public static final class RetrainResult {
    public final long updatedCount;
    public final long skippedCount;

    RetrainResult(long updatedCount, long skippedCount) {
      this.updatedCount = updatedCount;
      this.skippedCount = skippedCount;
    }
  }

  public static RetrainResult storeReTrainedSms(
      Context context, List<Map<String, String>> retrainedSmsList) {
    return SmsDaoInbox.storeReTrainedSms(context, retrainedSmsList);
  }

  public static void updateSmsData(Context context, Map<String, String> sms) {
    SmsDaoMutations.updateSmsData(context, sms);
  }

  public static void setSmsAsRead(Context context, String smsId) {
    SmsDaoMutations.setSmsAsRead(context, smsId);
  }

  public static void setAllCategorySmsAsRead(Context context, String categoryId) {
    SmsDaoMutations.setAllCategorySmsAsRead(context, categoryId);
  }

  public static void deleteSmsByMap(Context context, Map<String, String> data) {
    SmsDaoMutations.deleteSmsByMap(context, data);
  }

  public static void deleteAllSmsOfCategoryById(Context context, long categoryId) {
    SmsDaoMutations.deleteAllSmsOfCategoryById(context, categoryId);
  }

  public static void deleteModel(Context context) {
    SmsDaoMutations.deleteModel(context);
  }

  static void deleteModel(SQLiteDatabase db) {
    SmsDaoMutations.deleteModel(db);
  }

  static void deleteModelForCategory(Context context, long categoryId) {
    SmsDaoMutations.deleteModelForCategory(context, categoryId);
  }

  static void deleteModelForCategory(SQLiteDatabase db, long categoryId) {
    SmsDaoMutations.deleteModelForCategory(db, categoryId);
  }

  public static List<Map<String, String>> getCategoryIdsWithSmsCount(Context context) {
    return SmsDaoQueries.getCategoryIdsWithSmsCount(context);
  }

  public static int markRead(Context context, List<Long> ids) {
    return SmsDaoMutations.markRead(context, ids);
  }

  public static int setVisibility(Context context, List<Long> ids, int visibility) {
    return SmsDaoMutations.setVisibility(context, ids, visibility);
  }

  public static int changeCategory(Context context, List<Long> ids, long newCategoryId) {
    return SmsDaoMutations.changeCategory(context, ids, newCategoryId);
  }

  public static int deleteByIds(Context context, List<Long> ids) {
    return SmsDaoMutations.deleteByIds(context, ids);
  }

  public static int deleteSmsByIds(Context context, List<Long> ids) {
    return SmsDaoMutations.deleteSmsByIds(context, ids);
  }

  public static int countAll(Context context) {
    return SmsDaoQueries.countAll(context);
  }

  public static int countUnreadInCategory(Context context, long categoryId) {
    return SmsDaoQueries.countUnreadInCategory(context, categoryId);
  }
}
