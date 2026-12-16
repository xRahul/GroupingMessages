package in.rahulja.groupingmessages.data.repository;

import android.content.Context;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.model.Sms;
import java.util.List;
import java.util.Map;

public interface SmsRepository {

  int PAGE_SIZE = SmsDao.PAGE_SIZE;

  /** Immutable per-batch inbox store outcome mirrored from the DAO layer. */
  final class InboxStoreResult {
    public final long storedCount;
    public final long watermarkMs;
    public final boolean watermarkFrozen;

    public InboxStoreResult(long storedCount, long watermarkMs, boolean watermarkFrozen) {
      this.storedCount = storedCount;
      this.watermarkMs = watermarkMs;
      this.watermarkFrozen = watermarkFrozen;
    }
  }

  List<Map<String, String>> getSelfTrained(Context context);

  List<Map<String, String>> getByIds(Context context, List<Long> ids);

  int restoreSms(Context context, List<Map<String, String>> rows);

  List<Sms> getVisibleByCategoryPage(
      Context context, long categoryId, long afterDate, long afterId, int limit);

  List<Sms> getAllVisiblePage(Context context, long afterDate, long afterId, int limit);

  long getInboxWatermark(Context context);

  void persistInboxWatermark(Context context, long watermarkMs);

  InboxStoreResult storeTrainedInboxSmsBatch(
      Context context,
      List<Map<String, String>> trainedInboxSms,
      long watermarkMs,
      boolean watermarkFrozen);

  List<Map<String, String>> getCategoryIdsWithSmsCount(Context context);

  int markRead(Context context, List<Long> ids);

  int changeCategory(Context context, List<Long> ids, long newCategoryId);

  int deleteSmsByIds(Context context, List<Long> ids);
}
