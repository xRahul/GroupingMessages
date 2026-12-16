package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.graphics.Color;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.ConfigDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.model.Category;
import in.rahulja.groupingmessages.model.Sms;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class DaoTest {

  private Context ctx;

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
  }

  private void seedCategory(long id) {
    AppDatabase.get(ctx)
        .execSQL(
            "INSERT OR IGNORE INTO category (_id, name, color, visibility)"
                + " VALUES ("
                + id
                + ", 'Test"
                + id
                + "', '-16711936', 1)");
  }

  private static Map<String, String> smsMap(
      long date, String body, long categoryId, long similarTo, double simScore) {
    Map<String, String> m = new HashMap<>();
    m.put(DatabaseContract.Sms.KEY_DATE, String.valueOf(date));
    m.put(DatabaseContract.Sms.KEY_PERSON, "0");
    m.put(DatabaseContract.Sms.KEY_READ, "0");
    m.put(DatabaseContract.Sms.KEY_SEEN, "0");
    m.put(DatabaseContract.Sms.KEY_SUBJECT, "subject");
    m.put(DatabaseContract.Sms.KEY_BODY, body);
    m.put(DatabaseContract.Sms.KEY_CLEANED_SMS, "");
    m.put(DatabaseContract.Sms.KEY_VISIBILITY, "1");
    m.put(DatabaseContract.Sms.KEY_SENDER_TYPE, "-1");
    m.put(DatabaseContract.Sms.KEY_ADDRESS, "+15551234567");
    m.put(DatabaseContract.Sms.KEY_SIMILAR_TO, String.valueOf(similarTo));
    m.put(DatabaseContract.Sms.KEY_SIM_SCORE, String.valueOf(simScore));
    m.put(DatabaseContract.Sms.KEY_CATEGORY_ID, String.valueOf(categoryId));
    return m;
  }

  private List<Map<String, String>> storedSmsMaps() {
    return SmsDao.getAll(ctx);
  }

  private static List<Long> idsOf(List<Map<String, String>> smsList) {
    List<Long> ids = new ArrayList<>();
    for (Map<String, String> sms : smsList) {
      ids.add(Long.parseLong(sms.get(DatabaseContract.Sms._ID)));
    }
    return ids;
  }

  @Test
  public void configRoundTripAndReplace() {
    assertEquals("0", ConfigDao.getValue(ctx, "lastSmsTime"));
    assertNull(ConfigDao.getValue(ctx, "missingKey"));

    ConfigDao.put(ctx, "lastSmsTime", "123456");
    assertEquals("123456", ConfigDao.getValue(ctx, "lastSmsTime"));

    ConfigDao.put(ctx, "customKey", "customValue");
    assertEquals("customValue", ConfigDao.getValue(ctx, "customKey"));
  }

  @Test
  public void ensureDefaultsExistIsIdempotent() {
    Category unknown = CategoryDao.getById(ctx, 1L);
    assertNotNull(unknown);
    assertEquals("Unknown", unknown.getName());

    CategoryDao.ensureDefaultsExist(ctx);
    CategoryDao.ensureDefaultsExist(ctx);

    assertEquals(1, CategoryDao.getAllOrderedByPipelineOrder(ctx).size());
    assertEquals(Color.WHITE, CategoryDao.getById(ctx, 1L).getColor());
  }

  @Test
  public void categoryCrudTypedMethods() {
    long newsId = CategoryDao.insert(ctx, "News");
    assertTrue(newsId > 0);

    Category fetched = CategoryDao.getById(ctx, newsId);
    assertNotNull(fetched);
    assertEquals("News", fetched.getName());
    assertEquals(Color.WHITE, fetched.getColor());

    assertEquals(1, CategoryDao.rename(ctx, newsId, "NewsFeed"));
    assertEquals("NewsFeed", CategoryDao.getById(ctx, newsId).getName());

    assertEquals(1, CategoryDao.deleteById(ctx, newsId));
    assertNull(CategoryDao.getById(ctx, newsId));
  }

  @Test
  public void categoriesOrderMatchesLegacyNameAsc() {
    CategoryDao.insert(ctx, "Zebra");
    CategoryDao.insert(ctx, "Alpha");

    List<Category> ordered = CategoryDao.getAllOrderedByPipelineOrder(ctx);
    List<String> names = new ArrayList<>();
    for (Category c : ordered) {
      names.add(c.getName());
    }
    assertEquals(Arrays.asList("Alpha", "Unknown", "Zebra"), names);
  }

  @Test
  public void categoryMapPathAddUpdateColorRoundTrip() {
    Map<String, String> category = new HashMap<>();
    int purple = Color.rgb(128, 0, 128);
    category.put(DatabaseContract.Category.KEY_NAME, "Promos");
    category.put(DatabaseContract.Category.KEY_VISIBILITY, "1");
    category.put(DatabaseContract.Category.KEY_COLOR, String.valueOf(purple));

    assertTrue(CategoryDao.addCategory(ctx, category));

    Map<String, String> promos = null;
    for (Map<String, String> c : CategoryDao.getAllVisibleCategories(ctx)) {
      if ("Promos".equals(c.get(DatabaseContract.Category.KEY_NAME))) {
        promos = c;
      }
    }
    assertNotNull(promos);
    assertEquals(purple, Integer.parseInt(promos.get(DatabaseContract.Category.KEY_COLOR)));

    promos.put(DatabaseContract.Category.KEY_NAME, "Offers");
    assertTrue(CategoryDao.updateCategory(ctx, promos));
    assertEquals(
        "Offers",
        CategoryDao.getById(ctx, Long.parseLong(promos.get(DatabaseContract.Category._ID)))
            .getName());
  }

  @Test
  public void storeTrainedInboxSmsTransactionalInsertAndUpdateWatermark() {
    List<Map<String, String>> batch =
        Arrays.asList(
            smsMap(1000L, "first", 1L, 0L, 0.5d),
            smsMap(2000L, "second", 1L, 0L, 0.75d),
            smsMap(3000L, "third", 1L, 0L, 0.85d));

    assertEquals(3, SmsDao.storeTrainedInboxSms(ctx, batch));
    assertEquals("3000", ConfigDao.getValue(ctx, "lastSmsTime"));
    assertEquals(3, SmsDao.countAll(ctx));
  }

  @Test
  public void smsOrderingMatchesLegacyDateDesc() {
    SmsDao.storeTrainedInboxSms(
        ctx,
        Arrays.asList(
            smsMap(1000L, "old", 1L, 0L, 0.0d),
            smsMap(3000L, "newest", 1L, 0L, 0.0d),
            smsMap(2000L, "middle", 1L, 0L, 0.0d)));

    List<Map<String, String>> all = storedSmsMaps();
    assertEquals(Arrays.asList("newest", "middle", "old"), bodiesOf(all));
  }

  private static List<String> bodiesOf(List<Map<String, String>> smsList) {
    List<String> bodies = new ArrayList<>();
    for (Map<String, String> sms : smsList) {
      bodies.add(sms.get(DatabaseContract.Sms.KEY_BODY));
    }
    return bodies;
  }

  @Test
  public void floatPrecisionRoundTripWithinFloatTolerance() {
    SmsDao.storeTrainedInboxSms(
        ctx, Collections.singletonList(smsMap(1000L, "scored", 1L, 0L, 0.85d)));

    Map<String, String> stored = storedSmsMaps().get(0);
    double roundTripped = Double.parseDouble(stored.get(DatabaseContract.Sms.KEY_SIM_SCORE));
    assertEquals(0.85f, (float) roundTripped, 1e-6f);
  }

  @Test
  public void getSelfTrainedReturnsOnlySelfSimilarFullScoreRows() {
    seedCategory(2L);
    SmsDao.storeTrainedInboxSms(
        ctx,
        Arrays.asList(
            smsMap(1000L, "untrained", 1L, 0L, 0.4d), smsMap(2000L, "trained", 2L, 2L, 1.0d)));

    List<Map<String, String>> selfTrained = SmsDao.getSelfTrained(ctx);
    assertEquals(1, selfTrained.size());
    assertEquals("trained", selfTrained.get(0).get(DatabaseContract.Sms.KEY_BODY));
  }

  @Test
  public void visibleByCategoryFiltersAndOrdersBothShapes() {
    seedCategory(2L);
    SmsDao.storeTrainedInboxSms(
        ctx,
        Arrays.asList(
            smsMap(1000L, "catOneVisible", 1L, 0L, 0.0d),
            smsMap(2000L, "catTwoHidden", 2L, 0L, 0.0d)));
    SmsDao.setVisibility(ctx, idsOf(SmsDao.getAll(ctx)), 0);

    SmsDao.storeTrainedInboxSms(ctx, Arrays.asList(smsMap(1500L, "catTwoShown", 2L, 0L, 0.0d)));

    List<Sms> typed = SmsDao.getVisibleByCategory(ctx, 2L);
    assertEquals(1, typed.size());
    assertEquals("catTwoShown", typed.get(0).getBody());

    List<Map<String, String>> maps = SmsDao.getVisibleMapsByCategory(ctx, 2L);
    assertEquals(Arrays.asList("catTwoShown"), bodiesOf(maps));
  }

  @Test
  public void repeatedProviderMessageIsStoredOnce() {
    Map<String, String> first = smsMap(1000L, "same provider message", 1L, 0L, 0.0d);
    first.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "424242");
    Map<String, String> duplicate = smsMap(1000L, "same provider message", 1L, 0L, 0.0d);
    duplicate.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "424242");

    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(first)));
    assertEquals(0, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(duplicate)));
    assertEquals(1, SmsDao.getAll(ctx).size());
  }

  @Test
  public void failedInsertFreezesWatermarkAndRowLandsOnRetry() {
    Map<String, String> okBefore = smsMap(1000L, "ok-before", 1L, 0L, 0.0d);
    okBefore.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "7101");
    Map<String, String> failing = smsMap(2000L, "retry-me", 999L, 0L, 0.0d);
    failing.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "7102");
    Map<String, String> okAfter = smsMap(3000L, "ok-after", 1L, 0L, 0.0d);
    okAfter.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "7103");
    List<Map<String, String>> batch = Arrays.asList(okBefore, failing, okAfter);

    assertEquals(2, SmsDao.storeTrainedInboxSms(ctx, batch));
    assertEquals("1000", ConfigDao.getValue(ctx, "lastSmsTime"));
    assertEquals(2, SmsDao.countAll(ctx));

    seedCategory(999L);
    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, batch));
    assertEquals(3, SmsDao.countAll(ctx));
    assertEquals("3000", ConfigDao.getValue(ctx, "lastSmsTime"));
  }

  @Test
  public void nullProviderRowsDedupeOnBoundaryRescan() {
    Map<String, String> row = smsMap(5000L, "null-provider-body", 1L, 0L, 0.0d);
    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(row)));
    assertEquals(0, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(row)));
    assertEquals(1, SmsDao.countAll(ctx));

    Map<String, String> otherBody = smsMap(5000L, "different-body", 1L, 0L, 0.0d);
    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(otherBody)));
    Map<String, String> otherDate = smsMap(6000L, "null-provider-body", 1L, 0L, 0.0d);
    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(otherDate)));
    assertEquals(3, SmsDao.countAll(ctx));
  }

  @Test
  public void sharedMillisecondBoundaryRescanStoresExactlyOnce() {
    List<Map<String, String>> rows = new ArrayList<>();
    for (int i = 0; i < 501; i++) {
      Map<String, String> row = smsMap(9000L, "bulk-" + i, 1L, 0L, 0.0d);
      row.put(DatabaseContract.Sms.KEY_PROVIDER_ID, String.valueOf(800000L + i));
      rows.add(row);
    }

    assertEquals(501, SmsDao.storeTrainedInboxSms(ctx, rows));
    assertEquals("9000", ConfigDao.getValue(ctx, "lastSmsTime"));
    assertEquals(0, SmsDao.storeTrainedInboxSms(ctx, rows));
    assertEquals(501, SmsDao.countAll(ctx));
    assertEquals("9000", ConfigDao.getValue(ctx, "lastSmsTime"));
  }

  @Test
  public void delayedRowOlderThanWatermarkStoresExactlyOnce() {
    assertEquals(
        1,
        SmsDao.storeTrainedInboxSms(
            ctx, Collections.singletonList(smsMap(3000L, "newest", 1L, 0L, 0.0d))));
    assertEquals("3000", ConfigDao.getValue(ctx, "lastSmsTime"));

    Map<String, String> delayed = smsMap(2000L, "delayed", 1L, 0L, 0.0d);
    delayed.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "7202");
    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(delayed)));
    assertEquals(2, SmsDao.countAll(ctx));
    assertEquals("3000", ConfigDao.getValue(ctx, "lastSmsTime"));

    assertEquals(0, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(delayed)));
    assertEquals(2, SmsDao.countAll(ctx));
  }

  @Test
  public void orphanCategoryIsRejectedWhenForeignKeysAreOn() {
    Map<String, String> orphan = smsMap(1000L, "orphan", 999L, 0L, 0.0d);
    assertEquals(0, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(orphan)));
    assertEquals(0, SmsDao.getAll(ctx).size());
  }

  @Test
  public void batchMutatorsUpdateAndDeleteInBulk() {
    SmsDao.storeTrainedInboxSms(
        ctx,
        Arrays.asList(
            smsMap(1000L, "one", 1L, 0L, 0.0d),
            smsMap(2000L, "two", 1L, 0L, 0.0d),
            smsMap(3000L, "three", 1L, 0L, 0.0d)));

    List<Long> allIds = idsOf(SmsDao.getAll(ctx));
    List<Long> firstTwo = allIds.subList(0, 2);

    assertEquals(2, SmsDao.markRead(ctx, firstTwo));
    assertEquals(1, SmsDao.countUnreadInCategory(ctx, 1L));

    assertEquals(2, SmsDao.changeCategory(ctx, firstTwo, 1L));
    assertEquals(3, CategoryDao.getCountPerCategory(ctx, 1L));

    assertEquals(1, SmsDao.deleteByIds(ctx, Collections.singletonList(allIds.get(2))));
    assertEquals(2, SmsDao.countAll(ctx));

    assertEquals(0, SmsDao.markRead(ctx, Collections.<Long>emptyList()));
    assertEquals(0, SmsDao.deleteByIds(ctx, null));
  }

  @Test
  public void visibleRowsExposeSimilarityScore() {
    SmsDao.storeTrainedInboxSms(
        ctx, Collections.singletonList(smsMap(1000L, "scored", 1L, 0L, 0.42d)));

    List<Sms> visible = SmsDao.getVisibleByCategory(ctx, 1L);
    assertEquals(1, visible.size());
    assertEquals(0.42f, visible.get(0).getSimScore(), 0.001f);
  }

  @Test
  public void deleteSmsByIdsHidesTrainedRowsAndChunksLargeSelections() {
    List<Map<String, String>> rows = new ArrayList<>();
    for (int i = 0; i < 1000; i++) {
      rows.add(smsMap(1000L + i, "delete-" + i, 1L, 0L, 0.0d));
    }
    SmsDao.storeTrainedInboxSms(ctx, rows);

    List<Map<String, String>> stored = SmsDao.getAll(ctx);
    assertEquals(1000, stored.size());
    Map<String, String> trained = stored.get(0);
    trained.put(DatabaseContract.Sms.KEY_SIMILAR_TO, trained.get(DatabaseContract.Sms._ID));
    trained.put(DatabaseContract.Sms.KEY_SIM_SCORE, "1.0");
    SmsDao.updateSmsData(ctx, trained);

    List<Long> ids = idsOf(stored);
    assertEquals(1000, SmsDao.deleteSmsByIds(ctx, ids));

    List<Map<String, String>> remaining = SmsDao.getAll(ctx);
    assertEquals(1, remaining.size());
    assertEquals("0", remaining.get(0).get(DatabaseContract.Sms.KEY_VISIBILITY));
  }

  @Test
  public void batchMutatorsChunkLargeSelections() {
    List<Map<String, String>> rows = new ArrayList<>();
    for (int i = 0; i < 1000; i++) {
      rows.add(smsMap(1000L + i, "chunk-" + i, 1L, 0L, 0.0d));
    }
    SmsDao.storeTrainedInboxSms(ctx, rows);

    List<Long> ids = idsOf(SmsDao.getAll(ctx));
    assertEquals(1000, ids.size());
    assertEquals(1000, SmsDao.markRead(ctx, ids));
    assertEquals(0, SmsDao.countUnreadInCategory(ctx, 1L));
  }

  @Test
  public void storeReTrainedSmsUpdatesAllRowsInTransaction() {
    SmsDao.storeTrainedInboxSms(
        ctx,
        Arrays.asList(smsMap(1000L, "alpha", 1L, 0L, 0.0d), smsMap(2000L, "beta", 1L, 0L, 0.0d)));

    List<Map<String, String>> retrained = new ArrayList<>();
    for (Map<String, String> sms : SmsDao.getAll(ctx)) {
      sms.put(DatabaseContract.Sms.KEY_CATEGORY_ID, "1");
      sms.put(DatabaseContract.Sms.KEY_SIMILAR_TO, sms.get(DatabaseContract.Sms._ID));
      sms.put(DatabaseContract.Sms.KEY_SIM_SCORE, "0.95");
      retrained.add(sms);
    }

    SmsDao.RetrainResult result = SmsDao.storeReTrainedSms(ctx, retrained);
    assertEquals(retrained.size(), result.updatedCount);
    assertEquals(0L, result.skippedCount);

    for (Map<String, String> sms : SmsDao.getAll(ctx)) {
      assertEquals(0.95f, Float.parseFloat(sms.get(DatabaseContract.Sms.KEY_SIM_SCORE)), 1e-6f);
    }
  }

  @Test
  public void storeReTrainedSmsReportsUpdatedAndSkippedForStaleIds() {
    SmsDao.storeTrainedInboxSms(
        ctx,
        Arrays.asList(smsMap(1000L, "alpha", 1L, 0L, 0.0d), smsMap(2000L, "beta", 1L, 0L, 0.0d)));

    List<Map<String, String>> all = SmsDao.getAll(ctx);
    Map<String, String> valid = all.get(0);
    valid.put(DatabaseContract.Sms.KEY_SIM_SCORE, "0.95");
    Map<String, String> stale = new HashMap<>(all.get(1));
    stale.put(DatabaseContract.Sms._ID, "999999");
    stale.put(DatabaseContract.Sms.KEY_SIM_SCORE, "0.95");

    SmsDao.RetrainResult result = SmsDao.storeReTrainedSms(ctx, Arrays.asList(valid, stale));

    assertEquals(1L, result.updatedCount);
    assertEquals(1L, result.skippedCount);
    assertEquals(
        0.95f,
        Float.parseFloat(
            SmsDao.getById(ctx, Long.parseLong(valid.get(DatabaseContract.Sms._ID)))
                .get(DatabaseContract.Sms.KEY_SIM_SCORE)),
        1e-6f);
  }

  @Test
  public void deleteSmsByMapHidesSelfTrainedAndDeletesUntrained() {
    SmsDao.storeTrainedInboxSms(
        ctx,
        Arrays.asList(
            smsMap(1000L, "plain", 1L, 0L, 0.0d), smsMap(2000L, "selftrained", 1L, 0L, 0.0d)));

    List<Map<String, String>> all = SmsDao.getAll(ctx);
    Map<String, String> plain = null;
    Map<String, String> selfTrained = null;
    for (Map<String, String> sms : all) {
      if ("plain".equals(sms.get(DatabaseContract.Sms.KEY_BODY))) {
        plain = sms;
      } else {
        selfTrained = sms;
      }
    }

    selfTrained.put(DatabaseContract.Sms.KEY_SIMILAR_TO, selfTrained.get(DatabaseContract.Sms._ID));
    SmsDao.updateSmsData(ctx, selfTrained);

    SmsDao.deleteSmsByMap(ctx, selfTrained);
    // self-trained row is hidden, not removed; only "plain" stays visible
    List<Map<String, String>> visibleAfterHide = SmsDao.getVisibleMapsByCategory(ctx, 1L);
    assertEquals(1, visibleAfterHide.size());
    assertEquals("plain", visibleAfterHide.get(0).get(DatabaseContract.Sms.KEY_BODY));
    assertEquals(2, SmsDao.countAll(ctx));

    SmsDao.deleteSmsByMap(ctx, plain);
    assertEquals(1, SmsDao.countAll(ctx));
  }

  @Test
  public void deleteAllSmsOfCategoryByIdDeletesUntrainedHidesTrained() {
    long targetCat = CategoryDao.insert(ctx, "Target");
    SmsDao.storeTrainedInboxSms(
        ctx,
        Arrays.asList(
            smsMap(1000L, "untrainedA", targetCat, 0L, 0.0d),
            smsMap(2000L, "untrainedB", targetCat, 0L, 0.0d)));

    // make newest row trained (self-similar)
    List<Map<String, String>> all = SmsDao.getAll(ctx);
    all.get(0).put(DatabaseContract.Sms.KEY_SIMILAR_TO, all.get(0).get(DatabaseContract.Sms._ID));
    SmsDao.updateSmsData(ctx, all.get(0));

    SmsDao.deleteAllSmsOfCategoryById(ctx, targetCat);

    assertEquals(1, SmsDao.countAll(ctx));
    List<Map<String, String>> remaining = SmsDao.getAll(ctx);
    assertEquals("0", remaining.get(0).get(DatabaseContract.Sms.KEY_VISIBILITY));
  }

  @Test
  public void deleteCategoriesResetsModelAndKeepsUnknownOnly() {
    long tempCat = CategoryDao.insert(ctx, "Temporary");
    SmsDao.storeTrainedInboxSms(
        ctx, Collections.singletonList(smsMap(1000L, "somewhere", tempCat, 0L, 0.9d)));

    CategoryDao.deleteCategories(ctx);

    assertEquals(1, CategoryDao.getAllOrderedByPipelineOrder(ctx).size());
    for (Map<String, String> sms : SmsDao.getAll(ctx)) {
      assertEquals("1", sms.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
      assertEquals("0", sms.get(DatabaseContract.Sms.KEY_SIMILAR_TO));
      assertEquals(0.0f, Float.parseFloat(sms.get(DatabaseContract.Sms.KEY_SIM_SCORE)), 0.0f);
    }
  }

  @Test
  public void setSmsAsReadAndSetAllCategorySmsAsRead() {
    SmsDao.storeTrainedInboxSms(
        ctx, Arrays.asList(smsMap(1000L, "a", 1L, 0L, 0.0d), smsMap(2000L, "b", 1L, 0L, 0.0d)));

    SmsDao.setSmsAsRead(ctx, storedSmsMaps().get(0).get(DatabaseContract.Sms._ID));
    assertEquals(1, SmsDao.countUnreadInCategory(ctx, 1L));

    SmsDao.setAllCategorySmsAsRead(ctx, "1");
    assertEquals(0, SmsDao.countUnreadInCategory(ctx, 1L));
  }

  @Test
  public void repeatedQueriesDoNotLeakCursors() {
    SmsDao.storeTrainedInboxSms(
        ctx, Arrays.asList(smsMap(1000L, "x", 1L, 0L, 0.0d), smsMap(2000L, "y", 1L, 0L, 0.0d)));
    for (int i = 0; i < 50; i++) {
      SmsDao.getAll(ctx);
      CategoryDao.getAllVisibleCategories(ctx);
      ConfigDao.getValue(ctx, "lastSmsTime");
      SmsDao.getCategoryIdsWithSmsCount(ctx);
    }
    assertEquals(2, SmsDao.countAll(ctx));
  }

  private boolean unknownCategoryVisible() {
    for (Map<String, String> c : CategoryDao.getAllVisibleCategories(ctx)) {
      if ("1".equals(c.get(DatabaseContract.Category._ID))) {
        return true;
      }
    }
    return false;
  }

  @Test
  public void deleteCategoryRollsBackSmsReassignWhenCategoryHideFails() {
    long tempCat = CategoryDao.insert(ctx, "Temporary");
    SmsDao.storeTrainedInboxSms(
        ctx, Collections.singletonList(smsMap(1000L, "keep-me", tempCat, tempCat, 0.9d)));
    // Failure injected at the second step (hide the category), after the
    // SMS reassign-to-Unknown step has already executed.
    AppDatabase.get(ctx)
        .execSQL(
            "CREATE TRIGGER fail_cat_update BEFORE UPDATE ON category "
                + "BEGIN SELECT RAISE(ABORT, 'forced category hide failure'); END");

    try {
      CategoryDao.deleteCategory(ctx, tempCat);
      fail("forced category hide failure should propagate");
    } catch (RuntimeException expected) {
      assertTrue(
          expected.getMessage(), expected.getMessage().contains("forced category hide failure"));
    }

    Map<String, String> sms = SmsDao.getAll(ctx).get(0);
    assertEquals(String.valueOf(tempCat), sms.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
    assertEquals(String.valueOf(tempCat), sms.get(DatabaseContract.Sms.KEY_SIMILAR_TO));
    assertEquals(0.9f, Float.parseFloat(sms.get(DatabaseContract.Sms.KEY_SIM_SCORE)), 0.0f);
    boolean visible = false;
    for (Map<String, String> c : CategoryDao.getAllVisibleCategories(ctx)) {
      if (String.valueOf(tempCat).equals(c.get(DatabaseContract.Category._ID))) {
        visible = true;
      }
    }
    assertTrue(visible);
  }

  @Test
  public void deleteCategoriesRollsBackSmsResetWhenCategoryDeleteFails() {
    long tempCat = CategoryDao.insert(ctx, "Temporary");
    SmsDao.storeTrainedInboxSms(
        ctx, Collections.singletonList(smsMap(1000L, "keep-me-too", tempCat, tempCat, 0.9d)));
    AppDatabase.get(ctx)
        .execSQL(
            "CREATE TRIGGER fail_cat_delete BEFORE DELETE ON category "
                + "BEGIN SELECT RAISE(ABORT, 'forced category delete failure'); END");

    try {
      CategoryDao.deleteCategories(ctx);
      fail("forced category delete failure should propagate");
    } catch (RuntimeException expected) {
      assertTrue(
          expected.getMessage(), expected.getMessage().contains("forced category delete failure"));
    }

    Map<String, String> sms = SmsDao.getAll(ctx).get(0);
    assertEquals(String.valueOf(tempCat), sms.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
    assertEquals(String.valueOf(tempCat), sms.get(DatabaseContract.Sms.KEY_SIMILAR_TO));
    assertEquals(2, CategoryDao.getAllOrderedByPipelineOrder(ctx).size());
  }

  @Test
  public void deleteByIdUnknownCategoryRefused() {
    assertEquals(0, CategoryDao.deleteById(ctx, 1L));
    assertNotNull(CategoryDao.getById(ctx, 1L));
    assertTrue(unknownCategoryVisible());
  }

  @Test
  public void deleteCategoryUnknownCategoryRefused() {
    CategoryDao.deleteCategory(ctx, 1L);
    assertNotNull(CategoryDao.getById(ctx, 1L));
    assertTrue(unknownCategoryVisible());
  }

  @Test
  public void updateCategoryHidingUnknownCategoryRefused() {
    Map<String, String> unknown = new HashMap<>();
    unknown.put(DatabaseContract.Category._ID, "1");
    unknown.put(DatabaseContract.Category.KEY_NAME, "Unknown");
    unknown.put(DatabaseContract.Category.KEY_VISIBILITY, "0");
    unknown.put(DatabaseContract.Category.KEY_COLOR, String.valueOf(android.graphics.Color.WHITE));
    assertEquals(Boolean.FALSE, CategoryDao.updateCategory(ctx, unknown));
    assertTrue(unknownCategoryVisible());
  }

  @Test
  public void unknownCategorySeedRestoredOnReopenIdempotently() {
    AppDatabase.get(ctx)
        .execSQL(
            "DELETE FROM "
                + DatabaseContract.Category.TABLE_NAME
                + " WHERE "
                + DatabaseContract.Category._ID
                + " = 1");
    AppDatabase.close(ctx);
    AppDatabase.get(ctx);
    Category unknown = CategoryDao.getById(ctx, 1L);
    assertNotNull(unknown);
    assertEquals("Unknown", unknown.getName());
    assertTrue(unknownCategoryVisible());

    AppDatabase.close(ctx);
    AppDatabase.get(ctx);
    assertEquals(1, CategoryDao.getAllOrderedByPipelineOrder(ctx).size());
    assertEquals("Unknown", CategoryDao.getById(ctx, 1L).getName());
  }

  private Map<String, String> onlyRowWithProvider(String providerId) {
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      if (providerId.equals(row.get(DatabaseContract.Sms.KEY_PROVIDER_ID))) {
        return row;
      }
    }
    throw new IllegalStateException("no row with provider_id " + providerId);
  }

  @Test
  public void restoreSmsProviderConflictMergesTrainedGroupAndReportsInsertedCount() {
    seedCategory(50L);
    seedCategory(51L);
    Map<String, String> existing = smsMap(1000L, "existing body", 51L, 0L, 0.0d);
    existing.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "9101");
    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(existing)));
    Map<String, String> existingRow = onlyRowWithProvider("9101");
    String existingId = existingRow.get(DatabaseContract.Sms._ID);

    // Snapshot of a since-deleted self-trained row carrying the same provider_id:
    // category 50 / score 1.0 must merge into the untrained existing row.
    Map<String, String> snapshot = smsMap(1000L, "snapshot body", 50L, 424242L, 1.0d);
    snapshot.put(DatabaseContract.Sms._ID, "424242");
    snapshot.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "9101");

    int restored = SmsDao.restoreSms(ctx, Collections.singletonList(snapshot));

    assertEquals(0, restored);
    assertEquals(1, SmsDao.getAll(ctx).size());
    Map<String, String> merged = onlyRowWithProvider("9101");
    assertEquals(existingId, merged.get(DatabaseContract.Sms._ID));
    assertEquals("50", merged.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
    assertEquals(existingId, merged.get(DatabaseContract.Sms.KEY_SIMILAR_TO));
    assertEquals("1.0", merged.get(DatabaseContract.Sms.KEY_SIM_SCORE));
  }

  @Test
  public void restoreSmsProviderConflictKeepsExistingTrainedGroup() {
    seedCategory(50L);
    seedCategory(51L);
    Map<String, String> existing = smsMap(1000L, "existing trained body", 51L, 0L, 0.0d);
    existing.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "9102");
    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(existing)));
    Map<String, String> existingRow = onlyRowWithProvider("9102");
    existingRow.put(DatabaseContract.Sms.KEY_SIMILAR_TO, existingRow.get(DatabaseContract.Sms._ID));
    existingRow.put(DatabaseContract.Sms.KEY_SIM_SCORE, "0.7");
    SmsDao.updateSmsData(ctx, existingRow);
    String existingId = existingRow.get(DatabaseContract.Sms._ID);

    Map<String, String> snapshot = smsMap(1000L, "snapshot body", 50L, 424243L, 1.0d);
    snapshot.put(DatabaseContract.Sms._ID, "424243");
    snapshot.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "9102");

    int restored = SmsDao.restoreSms(ctx, Collections.singletonList(snapshot));

    assertEquals(0, restored);
    Map<String, String> kept = onlyRowWithProvider("9102");
    assertEquals(existingId, kept.get(DatabaseContract.Sms._ID));
    assertEquals("51", kept.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
    assertEquals(existingId, kept.get(DatabaseContract.Sms.KEY_SIMILAR_TO));
    assertEquals("0.7", kept.get(DatabaseContract.Sms.KEY_SIM_SCORE));
  }

  // I6: rows whose similar_to referenced the snapshot row must be remapped
  // to the surviving existing row, mirroring the Task 3 dedupe remap.
  @Test
  public void restoreSmsProviderConflictRemapsSimilarToPointingAtSnapshotId() {
    seedCategory(50L);
    seedCategory(51L);
    Map<String, String> existing = smsMap(1000L, "existing body", 51L, 0L, 0.0d);
    existing.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "9201");
    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(existing)));
    String existingId = onlyRowWithProvider("9201").get(DatabaseContract.Sms._ID);

    Map<String, String> dependent = smsMap(2000L, "dependent body", 51L, 424242L, 0.5d);
    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(dependent)));

    Map<String, String> snapshot = smsMap(1000L, "snapshot body", 50L, 424242L, 1.0d);
    snapshot.put(DatabaseContract.Sms._ID, "424242");
    snapshot.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "9201");

    int restored = SmsDao.restoreSms(ctx, Collections.singletonList(snapshot));

    assertEquals(0, restored);
    Map<String, String> merged = onlyRowWithProvider("9201");
    assertEquals("50", merged.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
    assertEquals(existingId, merged.get(DatabaseContract.Sms.KEY_SIMILAR_TO));
    Map<String, String> remapped = null;
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      if ("dependent body".equals(row.get(DatabaseContract.Sms.KEY_BODY))) {
        remapped = row;
      }
    }
    assertNotNull(remapped);
    assertEquals(
        "similar_to must be remapped snapshotId -> existing row id",
        existingId,
        remapped.get(DatabaseContract.Sms.KEY_SIMILAR_TO));
  }

  // I6: null category/score in the snapshot must merge as SQL NULL (mirroring
  // the dedupe path), not throw and roll back the whole restore transaction.
  @Test
  public void restoreSmsProviderConflictWithNullTrainedFieldsMergesWithoutRollback() {
    seedCategory(51L);
    Map<String, String> existing = smsMap(1000L, "existing body", 51L, 0L, 0.0d);
    existing.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "9202");
    assertEquals(1, SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(existing)));
    String existingId = onlyRowWithProvider("9202").get(DatabaseContract.Sms._ID);

    Map<String, String> snapshot = smsMap(1000L, "snapshot body", 51L, 424243L, 1.0d);
    snapshot.put(DatabaseContract.Sms._ID, "424243");
    snapshot.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "9202");
    snapshot.put(DatabaseContract.Sms.KEY_CATEGORY_ID, null);
    snapshot.put(DatabaseContract.Sms.KEY_SIM_SCORE, null);

    int restored = SmsDao.restoreSms(ctx, Collections.singletonList(snapshot));

    assertEquals(0, restored);
    Map<String, String> merged = onlyRowWithProvider("9202");
    assertEquals(existingId, merged.get(DatabaseContract.Sms.KEY_SIMILAR_TO));
    // Map reads coerce SQL NULL to 0, so assert nullness at the DB level.
    try (android.database.Cursor cursor =
        AppDatabase.get(ctx)
            .rawQuery(
                "SELECT category_id, "
                    + DatabaseContract.Sms.KEY_SIM_SCORE
                    + " FROM "
                    + DatabaseContract.Sms.TABLE_NAME
                    + " WHERE "
                    + DatabaseContract.Sms._ID
                    + " = ?",
                new String[] {existingId})) {
      assertTrue(cursor.moveToFirst());
      assertTrue("null snapshot category must merge as SQL NULL", cursor.isNull(0));
      assertTrue("null snapshot score must merge as SQL NULL", cursor.isNull(1));
    }
  }

  // I5: per-batch store must carry the watermark freeze across batches so a
  // failure in batch 1 still blocks watermark advancement over later batches
  // (whole-list contiguous-prefix semantics preserved while streaming).
  @Test
  public void inboxBatchStoreWatermarkStaysFrozenAcrossBatchesAfterFailure() {
    Map<String, String> good1 = smsMap(1000L, "good one", 1L, 0L, 0.0d);
    Map<String, String> bad = smsMap(2000L, "bad category", 999L, 0L, 0.0d);
    SmsDao.InboxStoreResult first =
        SmsDao.storeTrainedInboxSmsBatch(ctx, Arrays.asList(good1, bad), 0L, false);
    assertEquals(1, first.storedCount);
    assertEquals(1000L, first.watermarkMs);
    assertTrue(first.watermarkFrozen);

    Map<String, String> good2 = smsMap(3000L, "good two", 1L, 0L, 0.0d);
    SmsDao.InboxStoreResult second =
        SmsDao.storeTrainedInboxSmsBatch(
            ctx, Collections.singletonList(good2), first.watermarkMs, first.watermarkFrozen);
    assertEquals(1, second.storedCount);
    assertEquals(
        "watermark must not advance past the failed row in an earlier batch",
        1000L,
        second.watermarkMs);

    SmsDao.persistInboxWatermark(ctx, second.watermarkMs);
    assertEquals("1000", ConfigDao.getValue(ctx, "lastSmsTime"));
  }

  @Test
  public void restoreSmsReinsertReportsActualInsertedCount() {
    Map<String, String> snapshot = smsMap(2000L, "reinsert body", 1L, 0L, 0.0d);
    snapshot.put(DatabaseContract.Sms._ID, "424244");
    snapshot.put(DatabaseContract.Sms.KEY_PROVIDER_ID, "9103");

    assertEquals(1, SmsDao.restoreSms(ctx, Collections.singletonList(snapshot)));
    assertEquals(0, SmsDao.restoreSms(ctx, Collections.singletonList(snapshot)));
    assertEquals(1, SmsDao.getAll(ctx).size());
  }

  private static Set<Long> typedIds(List<Sms> smsList) {
    Set<Long> ids = new HashSet<>();
    for (Sms sms : smsList) {
      ids.add(sms.getId());
    }
    return ids;
  }

  private static void assertKeysetOrder(List<Sms> rows) {
    for (int i = 1; i < rows.size(); i++) {
      Sms prev = rows.get(i - 1);
      Sms cur = rows.get(i);
      assertTrue(
          "date DESC, _id DESC violated at " + i,
          prev.getDate() > cur.getDate()
              || (prev.getDate() == cur.getDate() && prev.getId() > cur.getId()));
    }
  }

  @Test
  public void keysetCategoryPagesAreDisjointAndUnionComplete() {
    seedCategory(2L);
    long[] dates = {3000L, 3000L, 2000L, 2000L, 2000L, 1000L, 500L};
    List<Map<String, String>> batch = new ArrayList<>();
    for (int i = 0; i < dates.length; i++) {
      batch.add(smsMap(dates[i], "page-body-" + i, 2L, 0L, 0.0d));
    }
    SmsDao.storeTrainedInboxSms(ctx, batch);
    SmsDao.storeTrainedInboxSms(
        ctx,
        Arrays.asList(
            smsMap(2500L, "page-hidden", 2L, 0L, 0.0d),
            smsMap(2500L, "page-other-cat", 1L, 0L, 0.0d)));
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      if ("page-hidden".equals(row.get(DatabaseContract.Sms.KEY_BODY))) {
        SmsDao.setVisibility(
            ctx, Collections.singletonList(Long.parseLong(row.get(DatabaseContract.Sms._ID))), 0);
      }
    }

    List<Sms> concatenated = new ArrayList<>();
    List<Integer> pageSizes = new ArrayList<>();
    long afterDate = 0L;
    long afterId = -1L;
    while (true) {
      List<Sms> page = SmsDao.getVisibleByCategoryPage(ctx, 2L, afterDate, afterId, 3);
      assertTrue(page.size() <= 3);
      if (page.isEmpty()) {
        break;
      }
      pageSizes.add(page.size());
      concatenated.addAll(page);
      Sms last = page.get(page.size() - 1);
      afterDate = last.getDate();
      afterId = last.getId();
      if (page.size() < 3) {
        break;
      }
    }

    assertEquals(Arrays.asList(3, 3, 1), pageSizes);
    assertEquals(typedIds(SmsDao.getVisibleByCategory(ctx, 2L)), typedIds(concatenated));
    assertEquals(7, concatenated.size());
    assertKeysetOrder(concatenated);
    assertTrue(SmsDao.getVisibleByCategoryPage(ctx, 2L, 0L, -1L, 0).isEmpty());
  }

  @Test
  public void keysetAllVisiblePagesAreDisjointAndUnionComplete() {
    seedCategory(2L);
    SmsDao.storeTrainedInboxSms(
        ctx,
        Arrays.asList(
            smsMap(1000L, "all-a", 1L, 0L, 0.0d),
            smsMap(2000L, "all-b", 2L, 0L, 0.0d),
            smsMap(2000L, "all-c", 1L, 0L, 0.0d),
            smsMap(3000L, "all-d", 2L, 0L, 0.0d)));

    List<Sms> concatenated = new ArrayList<>();
    List<Integer> pageSizes = new ArrayList<>();
    long afterDate = 0L;
    long afterId = -1L;
    while (true) {
      List<Sms> page = SmsDao.getAllVisiblePage(ctx, afterDate, afterId, 2);
      if (page.isEmpty()) {
        break;
      }
      pageSizes.add(page.size());
      concatenated.addAll(page);
      Sms last = page.get(page.size() - 1);
      afterDate = last.getDate();
      afterId = last.getId();
      if (page.size() < 2) {
        break;
      }
    }

    assertEquals(Arrays.asList(2, 2), pageSizes);
    assertEquals(typedIds(SmsDao.getAllVisible(ctx)), typedIds(concatenated));
    assertEquals(4, concatenated.size());
    assertKeysetOrder(concatenated);
  }
}
