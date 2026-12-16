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
import in.rahulja.groupingmessages.db.AppDatabase;
import in.rahulja.groupingmessages.db.CategoryDao;
import in.rahulja.groupingmessages.db.ConfigDao;
import in.rahulja.groupingmessages.db.DatabaseBackup;
import in.rahulja.groupingmessages.db.SmsDao;
import in.rahulja.groupingmessages.model.Category;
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
}
