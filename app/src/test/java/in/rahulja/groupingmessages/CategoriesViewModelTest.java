package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Looper;
import in.rahulja.groupingmessages.data.backup.DatabaseBackup;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.ConfigDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.data.provider.SmsProviderGateway;
import in.rahulja.groupingmessages.data.repository.CategoryRepository;
import in.rahulja.groupingmessages.data.repository.SmsRepository;
import in.rahulja.groupingmessages.model.Category;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.CategoriesViewModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class CategoriesViewModelTest {

  private Context ctx;
  private CategoriesViewModel viewModel;

  @Before
  public void setUp() throws Exception {
    Application application = RuntimeEnvironment.getApplication();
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
    ctx = application;
    AppDatabase.get(ctx);
    viewModel = new CategoriesViewModel(application);
  }

  private void runPendingWorkToCompletion() throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AppExecutors.disk(latch::countDown);
    assertTrue(latch.await(10, TimeUnit.SECONDS));
    shadowOf(Looper.getMainLooper()).idle();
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
  public void refreshEmitsVisibleCategoriesInLegacyOrderWithZeroedCounts()
      throws InterruptedException {
    long bananaId = CategoryDao.insert(ctx, "banana");
    long appleId = CategoryDao.insert(ctx, "apple");

    viewModel.refresh();
    runPendingWorkToCompletion();

    List<Category> emitted = viewModel.getCategories().getValue();
    assertNotNull(emitted);
    assertEquals(3, emitted.size());
    assertEquals("Unknown", emitted.get(0).getName());
    assertEquals(appleId, emitted.get(1).getId());
    assertEquals(bananaId, emitted.get(2).getId());

    assertEquals("0", viewModel.getUnreadCounts().getValue().get(appleId));
    assertEquals("0", viewModel.getReadCounts().getValue().get(bananaId));
  }

  @Test
  public void refreshJoinsSmsCountsPerCategory() throws InterruptedException {
    long newsId = CategoryDao.insert(ctx, "News");
    SmsDao.storeTrainedInboxSms(
        ctx, Collections.singletonList(smsMap(1000L, "unread one", newsId)));
    SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(smsMap(2000L, "read one", newsId)));
    SmsDao.setAllCategorySmsAsRead(ctx, String.valueOf(newsId));

    viewModel.refresh();
    runPendingWorkToCompletion();

    List<Category> emitted = viewModel.getCategories().getValue();
    assertNotNull(emitted);
    assertEquals(2, emitted.size());
    assertEquals("2", viewModel.getReadCounts().getValue().get(newsId));
    assertEquals("0", viewModel.getUnreadCounts().getValue().get(newsId));
  }

  @Test
  public void refreshExcludesHiddenCategoriesLikeLegacyVisibleList() throws InterruptedException {
    long tempId = CategoryDao.insert(ctx, "Temporary");
    CategoryDao.deleteCategory(ctx, tempId);

    viewModel.refresh();
    runPendingWorkToCompletion();

    List<Category> emitted = viewModel.getCategories().getValue();
    assertNotNull(emitted);
    assertEquals(1, emitted.size());
    assertEquals("Unknown", emitted.get(0).getName());
    assertFalse(viewModel.getUnreadCounts().getValue().containsKey(tempId));
  }

  @Test
  public void addCategoryPersistsNameAndColorAndRefreshesList() throws InterruptedException {
    viewModel.addCategory("News", Color.RED);
    runPendingWorkToCompletion();
    runPendingWorkToCompletion();

    List<Category> emitted = viewModel.getCategories().getValue();
    assertNotNull(emitted);
    assertEquals(2, emitted.size());
    assertEquals("News", emitted.get(0).getName());
    assertEquals(Color.RED, emitted.get(0).getColor());
    assertEquals("Unknown", emitted.get(1).getName());

    Category stored = CategoryDao.getById(ctx, emitted.get(0).getId());
    assertNotNull(stored);
    assertEquals("News", stored.getName());
    assertEquals(Color.RED, stored.getColor());

    assertEquals("News", viewModel.getAddedCategoryName().getValue());
  }

  @Test
  public void addCategoryInsertFailureSurfacesErrorInsteadOfSilentFailure()
      throws InterruptedException {
    // Category names have no UNIQUE constraint; a BEFORE INSERT trigger with
    // RAISE(ABORT) makes db.insert return -1, so CategoryDao.addCategory
    // returns false without throwing (the silent path).
    AppDatabase.get(ctx)
        .execSQL(
            "CREATE TRIGGER fail_cat_insert BEFORE INSERT ON category "
                + "BEGIN SELECT RAISE(ABORT, 'forced insert failure'); END");

    viewModel.addCategory("News", Color.RED);
    runPendingWorkToCompletion();
    runPendingWorkToCompletion();

    assertEquals(null, viewModel.getAddedCategoryName().getValue());
    assertNotNull(viewModel.getError().getValue());
    assertTrue(viewModel.getError().getValue().contains("News"));
  }

  @Test
  public void deleteCategoryRemovesFromListAndCascadesSmsToUnknown() throws InterruptedException {
    long newsId = CategoryDao.insert(ctx, "News");
    SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(smsMap(123456L, "hello", newsId)));
    assertEquals(1, CategoryDao.getCountPerCategory(ctx, newsId));

    viewModel.deleteCategory(newsId);
    runPendingWorkToCompletion();
    runPendingWorkToCompletion();

    List<Category> emitted = viewModel.getCategories().getValue();
    assertNotNull(emitted);
    assertEquals(1, emitted.size());
    assertEquals("Unknown", emitted.get(0).getName());

    for (Map<String, String> sms : SmsDao.getAll(ctx)) {
      assertEquals("1", sms.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
    }
    assertEquals(0, CategoryDao.getCountPerCategory(ctx, newsId));
  }

  @Test
  public void deleteCategoryFailureRollsBackAndSurfacesError() throws InterruptedException {
    long newsId = CategoryDao.insert(ctx, "News");
    Map<String, String> sms = smsMap(123456L, "hello", newsId);
    sms.put(DatabaseContract.Sms.KEY_SIMILAR_TO, String.valueOf(newsId));
    sms.put(DatabaseContract.Sms.KEY_SIM_SCORE, "0.9");
    SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(sms));
    // Second-step failure: hide the category after SMS were reassigned.
    AppDatabase.get(ctx)
        .execSQL(
            "CREATE TRIGGER fail_cat_update BEFORE UPDATE ON category "
                + "BEGIN SELECT RAISE(ABORT, 'forced category hide failure'); END");

    viewModel.deleteCategory(newsId);
    runPendingWorkToCompletion();
    runPendingWorkToCompletion();

    // Task 5 boundary: the failure reaches the error channel, not swallowed.
    assertNotNull(viewModel.getError().getValue());
    assertTrue(viewModel.getError().getValue().contains("forced category hide failure"));
    Map<String, String> stored = SmsDao.getAll(ctx).get(0);
    assertEquals(String.valueOf(newsId), stored.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
    assertEquals(String.valueOf(newsId), stored.get(DatabaseContract.Sms.KEY_SIMILAR_TO));
    boolean visible = false;
    for (Map<String, String> c : CategoryDao.getAllVisibleCategories(ctx)) {
      if (String.valueOf(newsId).equals(c.get(DatabaseContract.Category._ID))) {
        visible = true;
      }
    }
    assertTrue(visible);
  }

  @Test
  public void queuedDeleteCallbackShowsDeleteEffectThenImportWinsFinalDb() throws Exception {
    long newsId = CategoryDao.insert(ctx, "News");
    SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(smsMap(123456L, "hello", newsId)));
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    DatabaseBackup.exportTo(ctx, out);
    AppDatabase.get(ctx);
    byte[] payload = out.toByteArray();
    // Live-only marker written after export: absent from the import payload.
    ConfigDao.put(ctx, "task8_probe", "live-only");

    CountDownLatch blockerStarted = new CountDownLatch(1);
    CountDownLatch releaseBlocker = new CountDownLatch(1);
    AppExecutors.disk(() -> {
      blockerStarted.countDown();
      try {
        releaseBlocker.await(10, TimeUnit.SECONDS);
      } catch (InterruptedException ignored) {
      }
    });
    assertTrue(blockerStarted.await(10, TimeUnit.SECONDS));

    // Task 1 (delete) and task 2 (import) both queued on the single disk
    // thread while it is blocked; FIFO submission order serializes them.
    viewModel.deleteCategory(newsId);
    java.util.List<Throwable> importErrors = Collections.synchronizedList(new ArrayList<>());
    AppExecutors.disk(
        () -> {
          try {
            DatabaseBackup.importFrom(ctx, new ByteArrayInputStream(payload));
          } catch (IOException e) {
            throw new RuntimeException(e);
          }
        },
        importErrors::add);
    releaseBlocker.countDown();
    runPendingWorkToCompletion();
    runPendingWorkToCompletion();

    // Task 1 effect reached the callback: snapshot taken inside task 1 lists
    // only Unknown, even though task 2 has since replaced the database.
    List<Category> emitted = viewModel.getCategories().getValue();
    assertNotNull(emitted);
    assertEquals(1, emitted.size());
    assertEquals("Unknown", emitted.get(0).getName());
    assertTrue(importErrors.toString(), importErrors.isEmpty());
    assertEquals(null, viewModel.getError().getValue());

    // Final DB equals the import payload: live-only probe gone, News and its
    // SMS restored by the import.
    assertEquals(null, ConfigDao.getValue(ctx, "task8_probe"));
    boolean newsVisible = false;
    for (Map<String, String> c : CategoryDao.getAllVisibleCategories(ctx)) {
      if (String.valueOf(newsId).equals(c.get(DatabaseContract.Category._ID))) {
        newsVisible = true;
      }
    }
    assertTrue(newsVisible);
    assertEquals(
        String.valueOf(newsId),
        SmsDao.getAll(ctx).get(0).get(DatabaseContract.Sms.KEY_CATEGORY_ID));
  }

  // Simulates READ_SMS revoked after grant: inbox provider throws SecurityException.
  // VM must still post a completion on main (count 0) so MainActivity hides its
  // spinner — see MainActivityPermissionTest#revokedPermissionSyncHidesSpinner.
  public static class ThrowingSmsProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
      return true;
    }

    @Override
    public Cursor query(
        Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
      throw new SecurityException("permission revoked in test");
    }

    @Override
    public String getType(Uri uri) {
      return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
      return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
      return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
      return 0;
    }
  }

  @Test
  public void revokedPermissionHidesSpinner() throws InterruptedException {
    ShadowContentResolver.registerProviderInternal("sms", new ThrowingSmsProvider());
    viewModel.syncLatestSms();
    runPendingWorkToCompletion();
    assertEquals(Long.valueOf(0L), viewModel.getNewlyAddedSmsCount().getValue());
    assertNotNull(viewModel.getError().getValue());
    assertTrue(viewModel.getError().getValue().contains("revoked"));
  }

  // I5 preservation: streamed sync over a multi-batch window stores every
  // row once, advances the watermark, and dedupes the overlap re-scan.
  @Test
  public void syncLatestSmsStreamsLargeWindowAndDedupesOnResync() throws InterruptedException {
    ExternalContentBridgeTest.MockSmsProvider provider =
        new ExternalContentBridgeTest.MockSmsProvider();
    ShadowContentResolver.registerProviderInternal("sms", provider);
    long date = 1700000000000L;
    for (long id = 1; id <= 1200; id++) {
      provider.addRow(id, date, "body-" + id);
    }

    viewModel.syncLatestSms();
    runPendingWorkToCompletion();

    assertEquals(Long.valueOf(1200L), viewModel.getNewlyAddedSmsCount().getValue());
    assertEquals(1200, SmsDao.getAll(ctx).size());
    assertEquals(String.valueOf(date), ConfigDao.getValue(ctx, "lastSmsTime"));

    viewModel.syncLatestSms();
    runPendingWorkToCompletion();

    assertEquals(Long.valueOf(0L), viewModel.getNewlyAddedSmsCount().getValue());
    assertEquals(1200, SmsDao.getAll(ctx).size());
  }

  @Test
  public void deleteUnknownCategoryIsIgnored() throws InterruptedException {
    viewModel.deleteCategory(1L);
    viewModel.refresh();
    runPendingWorkToCompletion();
    runPendingWorkToCompletion();

    List<Category> emitted = viewModel.getCategories().getValue();
    assertNotNull(emitted);
    assertEquals(1, emitted.size());
    assertEquals("Unknown", emitted.get(0).getName());
    assertNotNull(CategoryDao.getById(ctx, 1L));
  }

  @Test
  public void fakeRepositoriesDriveRefreshAddAndDeleteOnDiskThread() throws InterruptedException {
    FakeCategoryRepository fakeCategories = new FakeCategoryRepository();
    Map<String, String> fakeCategory = new HashMap<>();
    fakeCategory.put(DatabaseContract.Category._ID, "9");
    fakeCategory.put(DatabaseContract.Category.KEY_NAME, "Fake");
    fakeCategory.put(DatabaseContract.Category.KEY_COLOR, String.valueOf(Color.BLUE));
    fakeCategories.visibleCategories = Collections.singletonList(fakeCategory);

    FakeSmsRepository fakeSms = new FakeSmsRepository();
    Map<String, String> unread = new HashMap<>();
    unread.put(DatabaseContract.Sms.KEY_CATEGORY_ID, "9");
    unread.put(DatabaseContract.Sms.KEY_READ, "0");
    unread.put("sms_count", "4");
    Map<String, String> read = new HashMap<>();
    read.put(DatabaseContract.Sms.KEY_CATEGORY_ID, "9");
    read.put(DatabaseContract.Sms.KEY_READ, "1");
    read.put("sms_count", "2");
    fakeSms.categoryCounts = java.util.Arrays.asList(unread, read);

    CategoriesViewModel vm =
        new CategoriesViewModel(RuntimeEnvironment.getApplication(), fakeCategories, fakeSms);
    assertTrue("construction must not touch disk repos", fakeCategories.callThreads.isEmpty());

    vm.refresh();
    runPendingWorkToCompletion();
    List<Category> emitted = vm.getCategories().getValue();
    assertNotNull(emitted);
    assertEquals(1, emitted.size());
    assertEquals(9L, emitted.get(0).getId());
    assertEquals("Fake", emitted.get(0).getName());
    assertEquals(Color.BLUE, emitted.get(0).getColor());
    assertEquals("4", vm.getUnreadCounts().getValue().get(9L));
    assertEquals("2", vm.getReadCounts().getValue().get(9L));

    vm.addCategory("Added", Color.RED);
    runPendingWorkToCompletion();
    runPendingWorkToCompletion();
    assertNotNull(fakeCategories.lastAdded);
    assertEquals("Added", fakeCategories.lastAdded.get(DatabaseContract.Category.KEY_NAME));
    assertEquals(
        String.valueOf(1), fakeCategories.lastAdded.get(DatabaseContract.Category.KEY_VISIBILITY));
    assertEquals(
        String.valueOf(Color.RED),
        fakeCategories.lastAdded.get(DatabaseContract.Category.KEY_COLOR));
    assertEquals("Added", vm.getAddedCategoryName().getValue());

    vm.deleteCategory(9L);
    runPendingWorkToCompletion();
    runPendingWorkToCompletion();
    assertEquals(9L, fakeCategories.deletedCategoryId);

    assertAllOnDiskThread(fakeCategories.callThreads);
    assertAllOnDiskThread(fakeSms.callThreads);
  }

  @Test
  public void fakeInboxStoreResultMapsStoredCountWatermarkAndFrozenAcrossBatches()
      throws InterruptedException {
    ExternalContentBridgeTest.MockSmsProvider provider =
        new ExternalContentBridgeTest.MockSmsProvider();
    ShadowContentResolver.registerProviderInternal("sms", provider);
    long date = 1700000000000L;
    for (long id = 1; id <= 501; id++) {
      provider.addRow(id, date, "sync-" + id);
    }

    FakeCategoryRepository fakeCategories = new FakeCategoryRepository();
    FakeSmsRepository fakeSms = new FakeSmsRepository();
    fakeSms.storeResults.add(new SmsRepository.InboxStoreResult(2L, 111L, true));
    fakeSms.storeResults.add(new SmsRepository.InboxStoreResult(3L, 222L, false));

    CategoriesViewModel vm =
        new CategoriesViewModel(RuntimeEnvironment.getApplication(), fakeCategories, fakeSms);
    vm.syncLatestSms();
    runPendingWorkToCompletion();
    runPendingWorkToCompletion();

    assertEquals(Long.valueOf(5L), vm.getNewlyAddedSmsCount().getValue());
    assertEquals(2, fakeSms.storeWatermarks.size());
    assertEquals(Long.valueOf(0L), fakeSms.storeWatermarks.get(0));
    assertFalse(fakeSms.storeFrozenFlags.get(0));
    assertEquals(Long.valueOf(111L), fakeSms.storeWatermarks.get(1));
    assertTrue(fakeSms.storeFrozenFlags.get(1));
    assertEquals(Long.valueOf(222L), fakeSms.persistedWatermark);
    assertAllOnDiskThread(fakeCategories.callThreads);
    assertAllOnDiskThread(fakeSms.callThreads);

    SmsRepository.InboxStoreResult mapped = new SmsRepository.InboxStoreResult(7L, 333L, true);
    assertEquals(7L, mapped.storedCount);
    assertEquals(333L, mapped.watermarkMs);
    assertTrue(mapped.watermarkFrozen);
  }

  @Test
  public void fakeProviderGatewayCalledOnceAndPersistsWatermarkOnlyAfterCompletion()
      throws InterruptedException {
    FakeCategoryRepository fakeCategories = new FakeCategoryRepository();
    FakeSmsRepository fakeSms = new FakeSmsRepository();
    fakeSms.storeResults.add(new SmsRepository.InboxStoreResult(2L, 111L, true));
    fakeSms.storeResults.add(new SmsRepository.InboxStoreResult(3L, 222L, false));

    FakeSmsProviderGateway fakeGateway = new FakeSmsProviderGateway(fakeSms);
    fakeGateway.batches.add(Collections.singletonList(smsMap(1700000000000L, "fake-first", 1L)));
    fakeGateway.batches.add(Collections.singletonList(smsMap(1700000001000L, "fake-second", 1L)));

    CategoriesViewModel vm =
        new CategoriesViewModel(
            RuntimeEnvironment.getApplication(), fakeCategories, fakeSms, fakeGateway);
    vm.syncLatestSms();
    runPendingWorkToCompletion();
    runPendingWorkToCompletion();

    assertEquals(1, fakeGateway.fetchCalls);
    assertFalse(
        "watermark must be persisted only after gateway batches complete",
        fakeGateway.watermarkPersistedDuringFetch);
    assertEquals(Long.valueOf(5L), vm.getNewlyAddedSmsCount().getValue());
    assertEquals(2, fakeSms.storeWatermarks.size());
    assertEquals(Long.valueOf(0L), fakeSms.storeWatermarks.get(0));
    assertFalse(fakeSms.storeFrozenFlags.get(0));
    assertEquals(Long.valueOf(111L), fakeSms.storeWatermarks.get(1));
    assertTrue(fakeSms.storeFrozenFlags.get(1));
    assertEquals(Long.valueOf(222L), fakeSms.persistedWatermark);
    assertAllOnDiskThread(fakeCategories.callThreads);
    assertAllOnDiskThread(fakeSms.callThreads);
    assertAllOnDiskThread(fakeGateway.callThreads);
  }

  private static void assertAllOnDiskThread(List<Thread> threads) {
    assertFalse(threads.isEmpty());
    Thread mainThread = Looper.getMainLooper().getThread();
    for (Thread thread : threads) {
      assertFalse("repository call must run on disk thread", thread == mainThread);
      assertTrue("disk executor thread is daemon", thread.isDaemon());
    }
  }

  private static final class FakeCategoryRepository implements CategoryRepository {
    final List<Thread> callThreads = new ArrayList<>();
    List<Map<String, String>> visibleCategories = Collections.emptyList();
    Map<String, String> lastAdded;
    long deletedCategoryId = -1L;

    private void recordCall() {
      callThreads.add(Thread.currentThread());
    }

    @Override
    public List<Map<String, String>> getAllVisibleCategories(Context context) {
      recordCall();
      return visibleCategories;
    }

    @Override
    public Boolean addCategory(Context context, Map<String, String> category) {
      recordCall();
      lastAdded = new HashMap<>(category);
      return Boolean.TRUE;
    }

    @Override
    public void deleteCategory(Context context, long categoryId) {
      recordCall();
      deletedCategoryId = categoryId;
    }

    @Override
    public Map<Long, String> getVisibleCategoryNameMap(Context context) {
      recordCall();
      Map<Long, String> map = new HashMap<>();
      for (Map<String, String> category : visibleCategories) {
        map.put(
            Long.parseLong(category.get(DatabaseContract.Category._ID)),
            category.get(DatabaseContract.Category.KEY_NAME));
      }
      return map;
    }
  }

  private static final class FakeSmsRepository implements SmsRepository {
    final List<Thread> callThreads = new ArrayList<>();
    List<Map<String, String>> categoryCounts = Collections.emptyList();
    final List<SmsRepository.InboxStoreResult> storeResults = new ArrayList<>();
    final List<Long> storeWatermarks = new ArrayList<>();
    final List<Boolean> storeFrozenFlags = new ArrayList<>();
    Long persistedWatermark;
    private int storeCalls;

    private void recordCall() {
      callThreads.add(Thread.currentThread());
    }

    @Override
    public List<Map<String, String>> getSelfTrained(Context context) {
      recordCall();
      return Collections.emptyList();
    }

    @Override
    public List<Map<String, String>> getByIds(Context context, List<Long> ids) {
      recordCall();
      return Collections.emptyList();
    }

    @Override
    public int restoreSms(Context context, List<Map<String, String>> rows) {
      recordCall();
      return 0;
    }

    @Override
    public List<Sms> getVisibleByCategoryPage(
        Context context, long categoryId, long afterDate, long afterId, int limit) {
      recordCall();
      return Collections.emptyList();
    }

    @Override
    public List<Sms> getAllVisiblePage(Context context, long afterDate, long afterId, int limit) {
      recordCall();
      return Collections.emptyList();
    }

    @Override
    public long getInboxWatermark(Context context) {
      recordCall();
      return 0L;
    }

    @Override
    public void persistInboxWatermark(Context context, long watermarkMs) {
      recordCall();
      persistedWatermark = watermarkMs;
    }

    @Override
    public InboxStoreResult storeTrainedInboxSmsBatch(
        Context context,
        List<Map<String, String>> trainedInboxSms,
        long watermarkMs,
        boolean watermarkFrozen) {
      recordCall();
      storeWatermarks.add(watermarkMs);
      storeFrozenFlags.add(watermarkFrozen);
      int index = storeCalls++;
      if (index < storeResults.size()) {
        return storeResults.get(index);
      }
      return new InboxStoreResult(0L, watermarkMs, watermarkFrozen);
    }

    @Override
    public List<Map<String, String>> getCategoryIdsWithSmsCount(Context context) {
      recordCall();
      return categoryCounts;
    }

    @Override
    public int markRead(Context context, List<Long> ids) {
      recordCall();
      return 0;
    }

    @Override
    public int changeCategory(Context context, List<Long> ids, long newCategoryId) {
      recordCall();
      return 0;
    }

    @Override
    public int deleteSmsByIds(Context context, List<Long> ids) {
      recordCall();
      return 0;
    }
  }

  private static final class FakeSmsProviderGateway implements SmsProviderGateway {
    final List<Thread> callThreads = new ArrayList<>();
    final List<List<Map<String, String>>> batches = new ArrayList<>();
    private final FakeSmsRepository smsRepository;
    int fetchCalls;
    boolean watermarkPersistedDuringFetch;

    FakeSmsProviderGateway(FakeSmsRepository smsRepository) {
      this.smsRepository = smsRepository;
    }

    @Override
    public void fetchLatestSmsInBatches(Context context, BatchConsumer consumer) {
      callThreads.add(Thread.currentThread());
      fetchCalls++;
      for (List<Map<String, String>> batch : batches) {
        consumer.onBatch(batch);
        if (smsRepository.persistedWatermark != null) {
          watermarkPersistedDuringFetch = true;
        }
      }
      if (smsRepository.persistedWatermark != null) {
        watermarkPersistedDuringFetch = true;
      }
    }

    @Override
    public Map<String, String> getContactNames(Context context, Set<String> addressSet) {
      return Collections.emptyMap();
    }
  }
}
