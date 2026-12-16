package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import in.rahulja.groupingmessages.data.backup.DatabaseBackup;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.data.repository.CategoryRepository;
import in.rahulja.groupingmessages.data.repository.CategoryRepositoryImpl;
import in.rahulja.groupingmessages.data.repository.SmsRepository;
import in.rahulja.groupingmessages.data.repository.SmsRepositoryImpl;
import in.rahulja.groupingmessages.model.Sms;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class RepositoryImportTest {

  private Context ctx;
  private SmsRepository smsRepository;
  private CategoryRepository categoryRepository;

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
    smsRepository = new SmsRepositoryImpl();
    categoryRepository = new CategoryRepositoryImpl();
  }

  private static Map<String, String> smsMap(long date, String body, long categoryId) {
    Map<String, String> sms = new HashMap<>();
    sms.put(DatabaseContract.Sms.KEY_DATE, String.valueOf(date));
    sms.put(DatabaseContract.Sms.KEY_PERSON, "0");
    sms.put(DatabaseContract.Sms.KEY_READ, "0");
    sms.put(DatabaseContract.Sms.KEY_SEEN, "0");
    sms.put(DatabaseContract.Sms.KEY_SUBJECT, "subject");
    sms.put(DatabaseContract.Sms.KEY_BODY, body);
    sms.put(DatabaseContract.Sms.KEY_CLEANED_SMS, "");
    sms.put(DatabaseContract.Sms.KEY_VISIBILITY, "1");
    sms.put(DatabaseContract.Sms.KEY_SENDER_TYPE, "-1");
    sms.put(DatabaseContract.Sms.KEY_ADDRESS, "+15551234567");
    sms.put(DatabaseContract.Sms.KEY_SIMILAR_TO, "0");
    sms.put(DatabaseContract.Sms.KEY_SIM_SCORE, "0.0");
    sms.put(DatabaseContract.Sms.KEY_CATEGORY_ID, String.valueOf(categoryId));
    return sms;
  }

  @Test
  public void repositoryReadsSeeImportedDataAfterBackupSwap() throws Exception {
    long importedCategoryId = CategoryDao.insert(ctx, "Imported");
    SmsDao.storeTrainedInboxSms(
        ctx, Collections.singletonList(smsMap(1000L, "imported body", importedCategoryId)));

    List<Map<String, String>> beforeCategories = categoryRepository.getAllVisibleCategories(ctx);
    boolean sawImportedBefore = false;
    for (Map<String, String> category : beforeCategories) {
      if (String.valueOf(importedCategoryId).equals(category.get(DatabaseContract.Category._ID))) {
        sawImportedBefore = true;
      }
    }
    assertTrue(sawImportedBefore);
    List<Sms> smsBefore = smsRepository.getAllVisiblePage(ctx, 0L, -1L, SmsRepository.PAGE_SIZE);
    assertEquals(1, smsBefore.size());
    assertEquals("imported body", smsBefore.get(0).getBody());

    ByteArrayOutputStream out = new ByteArrayOutputStream();
    DatabaseBackup.exportTo(ctx, out);
    byte[] payload = out.toByteArray();

    long liveOnlyCategoryId = CategoryDao.insert(ctx, "LiveOnly");
    assertEquals(
        "LiveOnly", categoryRepository.getVisibleCategoryNameMap(ctx).get(liveOnlyCategoryId));

    DatabaseBackup.importFrom(ctx, new ByteArrayInputStream(payload));

    Map<Long, String> namesAfter = categoryRepository.getVisibleCategoryNameMap(ctx);
    assertEquals("Imported", namesAfter.get(importedCategoryId));
    assertFalse(namesAfter.containsKey(liveOnlyCategoryId));
    List<Sms> smsAfter = smsRepository.getAllVisiblePage(ctx, 0L, -1L, SmsRepository.PAGE_SIZE);
    assertEquals(1, smsAfter.size());
    assertEquals("imported body", smsAfter.get(0).getBody());
    List<Sms> categoryPage =
        smsRepository.getVisibleByCategoryPage(
            ctx, importedCategoryId, 0L, -1L, SmsRepository.PAGE_SIZE);
    assertEquals(1, categoryPage.size());
    List<Map<String, String>> byIds =
        smsRepository.getByIds(ctx, Collections.singletonList(smsAfter.get(0).getId()));
    assertEquals(1, byIds.size());
    assertEquals("imported body", byIds.get(0).get(DatabaseContract.Sms.KEY_BODY));
  }

  @Test
  public void repositoryImplCopiesInboxStoreResultFields() {
    long categoryId = CategoryDao.insert(ctx, "Inbox");
    SmsRepository.InboxStoreResult result =
        smsRepository.storeTrainedInboxSmsBatch(
            ctx, Collections.singletonList(smsMap(1234L, "stored", categoryId)), 0L, false);
    assertEquals(1L, result.storedCount);
    assertEquals(1234L, result.watermarkMs);
    assertFalse(result.watermarkFrozen);
    assertEquals(0L, smsRepository.getInboxWatermark(ctx));

    SmsRepository.InboxStoreResult frozen =
        smsRepository.storeTrainedInboxSmsBatch(ctx, Collections.emptyList(), 77L, true);
    assertEquals(0L, frozen.storedCount);
    assertEquals(77L, frozen.watermarkMs);
    assertTrue(frozen.watermarkFrozen);

    smsRepository.persistInboxWatermark(ctx, result.watermarkMs);
    assertEquals(1234L, smsRepository.getInboxWatermark(ctx));
  }
}
