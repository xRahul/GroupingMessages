package in.rahulja.groupingmessages.data.repository;

import android.content.Context;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.model.Sms;
import java.util.List;
import java.util.Map;

public class SmsRepositoryImpl implements SmsRepository {

  @Override
  public List<Map<String, String>> getSelfTrained(Context context) {
    return SmsDao.getSelfTrained(context);
  }

  @Override
  public List<Map<String, String>> getByIds(Context context, List<Long> ids) {
    return SmsDao.getByIds(context, ids);
  }

  @Override
  public int restoreSms(Context context, List<Map<String, String>> rows) {
    return SmsDao.restoreSms(context, rows);
  }

  @Override
  public List<Sms> getVisibleByCategoryPage(
      Context context, long categoryId, long afterDate, long afterId, int limit) {
    return SmsDao.getVisibleByCategoryPage(context, categoryId, afterDate, afterId, limit);
  }

  @Override
  public List<Sms> getAllVisiblePage(Context context, long afterDate, long afterId, int limit) {
    return SmsDao.getAllVisiblePage(context, afterDate, afterId, limit);
  }

  @Override
  public long getInboxWatermark(Context context) {
    return SmsDao.getInboxWatermark(context);
  }

  @Override
  public void persistInboxWatermark(Context context, long watermarkMs) {
    SmsDao.persistInboxWatermark(context, watermarkMs);
  }

  @Override
  public InboxStoreResult storeTrainedInboxSmsBatch(
      Context context,
      List<Map<String, String>> trainedInboxSms,
      long watermarkMs,
      boolean watermarkFrozen) {
    SmsDao.InboxStoreResult result =
        SmsDao.storeTrainedInboxSmsBatch(context, trainedInboxSms, watermarkMs, watermarkFrozen);
    return new InboxStoreResult(result.storedCount, result.watermarkMs, result.watermarkFrozen);
  }

  @Override
  public List<Map<String, String>> getCategoryIdsWithSmsCount(Context context) {
    return SmsDao.getCategoryIdsWithSmsCount(context);
  }

  @Override
  public int markRead(Context context, List<Long> ids) {
    return SmsDao.markRead(context, ids);
  }

  @Override
  public int changeCategory(Context context, List<Long> ids, long newCategoryId) {
    return SmsDao.changeCategory(context, ids, newCategoryId);
  }

  @Override
  public int deleteSmsByIds(Context context, List<Long> ids) {
    return SmsDao.deleteSmsByIds(context, ids);
  }
}
