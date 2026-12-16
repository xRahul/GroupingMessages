package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.os.Looper;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.data.repository.SmsRepository;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.SmsListViewModel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SmsListViewModelTest {

  private Context ctx;
  private SmsListViewModel viewModel;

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
    viewModel = new SmsListViewModel(application);
  }

  private void runPendingWorkToCompletion() throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AppExecutors.disk(latch::countDown);
    assertTrue(latch.await(10, TimeUnit.SECONDS));
    shadowOf(Looper.getMainLooper()).idle();
  }

  private static Map<String, String> smsMap(
      long date, String body, long categoryId, long similarTo) {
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
    sms.put(DatabaseContract.Sms.KEY_SIMILAR_TO, String.valueOf(similarTo));
    sms.put(DatabaseContract.Sms.KEY_SIM_SCORE, similarTo == 0 ? "0.0" : "1.0");
    sms.put(DatabaseContract.Sms.KEY_CATEGORY_ID, String.valueOf(categoryId));
    return sms;
  }

  private static Sms smsFromMap(Map<String, String> data) {
    return new Sms(
        Long.parseLong(data.get(DatabaseContract.Sms._ID)),
        Long.parseLong(data.get(DatabaseContract.Sms.KEY_CATEGORY_ID)),
        Long.parseLong(data.get(DatabaseContract.Sms.KEY_DATE)),
        Integer.parseInt(data.get(DatabaseContract.Sms.KEY_VISIBILITY)),
        Integer.parseInt(data.get(DatabaseContract.Sms.KEY_READ)),
        data.get(DatabaseContract.Sms.KEY_ADDRESS),
        data.get(DatabaseContract.Sms.KEY_BODY),
        Long.parseLong(data.get(DatabaseContract.Sms.KEY_SIMILAR_TO)));
  }

  /** Inserts an untrained sms and returns its stored row (with real _ID). */
  private Map<String, String> insertSms(long date, String body, long categoryId) {
    SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(smsMap(date, body, categoryId, 0)));
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      if (body.equals(row.get(DatabaseContract.Sms.KEY_BODY))) {
        return row;
      }
    }
    throw new IllegalStateException("sms not stored: " + body);
  }

  /** Marks a stored sms as self-trained, like legacy change-category flow does. */
  private void trainSelf(Map<String, String> row) {
    row.put(DatabaseContract.Sms.KEY_SIMILAR_TO, row.get(DatabaseContract.Sms._ID));
    row.put(DatabaseContract.Sms.KEY_SIM_SCORE, "1.0");
    SmsDao.updateSmsData(ctx, row);
  }

  @Test
  public void swipeDeleteOnTrainedSmsHidesRowInsteadOfDeleting() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Map<String, String> row = insertSms(1000L, "trained one", categoryId);
    trainSelf(row);

    Sms sms = smsFromMap(SmsDao.getAll(ctx).get(0));
    assertEquals(sms.getId(), sms.getSimilarTo());

    viewModel.swipeDelete(sms, categoryId);
    runPendingWorkToCompletion();

    List<Map<String, String>> allRows = SmsDao.getAll(ctx);
    assertEquals(1, allRows.size());
    assertEquals("0", allRows.get(0).get(DatabaseContract.Sms.KEY_VISIBILITY));

    List<Sms> emitted = viewModel.getSms(categoryId).getValue();
    assertNotNull(emitted);
    assertEquals(0, emitted.size());
  }

  @Test
  public void swipeDeleteOnUntrainedSmsDeletesRow() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(1000L, "untrained one", categoryId);
    assertEquals(1, SmsDao.getAll(ctx).size());

    Sms sms = smsFromMap(SmsDao.getAll(ctx).get(0));
    assertEquals(0L, sms.getSimilarTo());

    viewModel.swipeDelete(sms, categoryId);
    runPendingWorkToCompletion();

    assertEquals(0, SmsDao.getAll(ctx).size());
    List<Sms> emitted = viewModel.getSms(categoryId).getValue();
    assertNotNull(emitted);
    assertEquals(0, emitted.size());
  }

  @Test
  public void deleteSmsRemovesRowsAndRefreshesTheList() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(1000L, "delete one", categoryId);
    insertSms(2000L, "delete two", categoryId);
    List<Long> ids = new ArrayList<>();
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      ids.add(Long.parseLong(row.get(DatabaseContract.Sms._ID)));
    }

    viewModel.deleteSms(ids, categoryId);
    runPendingWorkToCompletion();

    assertEquals(0, SmsDao.getAll(ctx).size());
    List<Sms> emitted = viewModel.getSms(categoryId).getValue();
    assertNotNull(emitted);
    assertEquals(0, emitted.size());
  }

  @Test
  public void restoreSmsUndoesBatchDelete() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(1000L, "undo one", categoryId);
    insertSms(2000L, "undo two", categoryId);
    List<Long> ids = new ArrayList<>();
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      ids.add(Long.parseLong(row.get(DatabaseContract.Sms._ID)));
    }

    AtomicReference<List<Map<String, String>>> snapshot = new AtomicReference<>();
    viewModel.deleteSms(ids, categoryId, snapshot::set);
    runPendingWorkToCompletion();

    assertEquals(0, SmsDao.getAll(ctx).size());
    assertNotNull(snapshot.get());
    assertEquals(2, snapshot.get().size());

    viewModel.restoreSms(snapshot.get(), categoryId);
    runPendingWorkToCompletion();
    assertEquals(2, SmsDao.getAll(ctx).size());
  }

  @Test
  public void markReadUpdatesRows() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Map<String, String> first = insertSms(1000L, "one", categoryId);
    Map<String, String> second = insertSms(2000L, "two", categoryId);

    viewModel.markRead(
        Collections.singletonList(Long.parseLong(first.get(DatabaseContract.Sms._ID))));
    runPendingWorkToCompletion();

    int unreadAfterFirst = 0;
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      if ("0".equals(row.get(DatabaseContract.Sms.KEY_READ))) {
        unreadAfterFirst++;
      }
    }
    assertEquals(1, unreadAfterFirst);

    viewModel.markRead(
        Collections.singletonList(Long.parseLong(second.get(DatabaseContract.Sms._ID))));
    runPendingWorkToCompletion();

    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      assertEquals("1", row.get(DatabaseContract.Sms.KEY_READ));
    }
  }

  @Test
  public void moveToCategoryMovesRowsToTargetCategory() throws InterruptedException {
    long sourceId = CategoryDao.insert(ctx, "Source");
    long targetId = CategoryDao.insert(ctx, "Target");
    insertSms(1000L, "movable", sourceId);
    insertSms(2000L, "movable too", sourceId);

    List<Long> ids = new ArrayList<>();
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      ids.add(Long.parseLong(row.get(DatabaseContract.Sms._ID)));
    }

    viewModel.moveToCategory(ids, targetId);
    runPendingWorkToCompletion();

    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      assertEquals(String.valueOf(targetId), row.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
    }
  }

  @Test
  public void refreshAllCategoriesEmitsVisibleRowsAcrossCategories() throws InterruptedException {
    long firstCategory = CategoryDao.insert(ctx, "First");
    long secondCategory = CategoryDao.insert(ctx, "Second");
    insertSms(1000L, "first category", firstCategory);
    insertSms(2000L, "second category", secondCategory);
    Map<String, String> hidden = insertSms(3000L, "hidden row", secondCategory);
    SmsDao.setVisibility(
        ctx, Collections.singletonList(Long.parseLong(hidden.get(DatabaseContract.Sms._ID))), 0);

    viewModel.refresh(SmsListViewModel.ALL_CATEGORIES);
    runPendingWorkToCompletion();

    List<Sms> emitted = viewModel.getSms(SmsListViewModel.ALL_CATEGORIES).getValue();
    assertNotNull(emitted);
    assertEquals(2, emitted.size());
  }

  @Test
  public void refreshEmitsSameOrderAsLegacyCategoryQuery() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(3000L, "newest", categoryId);
    insertSms(1000L, "oldest", categoryId);
    insertSms(2000L, "middle", categoryId);

    viewModel.refresh(categoryId);
    runPendingWorkToCompletion();

    List<Sms> emitted = viewModel.getSms(categoryId).getValue();
    assertNotNull(emitted);

    List<Long> emittedIds = new ArrayList<>();
    for (Sms sms : emitted) {
      emittedIds.add(sms.getId());
    }

    List<Long> legacyIds = new ArrayList<>();
    for (Map<String, String> legacyRow : SmsDao.getVisibleMapsByCategory(ctx, categoryId)) {
      legacyIds.add(Long.parseLong(legacyRow.get(DatabaseContract.Sms._ID)));
    }

    assertEquals(3, legacyIds.size());
    assertEquals(legacyIds, emittedIds);
  }

  @Test
  public void refreshConsumesKeysetPagesAcrossPageBoundary() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "Paged");
    int total = SmsDao.PAGE_SIZE + 3;
    List<Map<String, String>> batch = new ArrayList<>();
    for (int i = 0; i < total; i++) {
      batch.add(smsMap(1000L + i, "paged-body-" + i, categoryId, 0));
    }
    SmsDao.storeTrainedInboxSms(ctx, batch);

    viewModel.refresh(categoryId);
    runPendingWorkToCompletion();

    List<Sms> emitted = viewModel.getSms(categoryId).getValue();
    assertNotNull(emitted);
    assertEquals(total, emitted.size());
    Set<Long> ids = new HashSet<>();
    for (Sms sms : emitted) {
      assertTrue(ids.add(sms.getId()));
    }
  }

  private static List<Map<String, String>> copyOf(List<Map<String, String>> rows) {
    List<Map<String, String>> copy = new ArrayList<>();
    for (Map<String, String> row : rows) {
      copy.add(new HashMap<>(row));
    }
    return copy;
  }

  private void seedUndoHandle(
      androidx.lifecycle.SavedStateHandle handle,
      List<Map<String, String>> snapshot,
      long categoryId,
      long createdElapsedMs,
      long deadlineElapsedMs,
      long deadlineWallMs) {
    handle.set(SmsListViewModel.KEY_UNDO_SNAPSHOT, new ArrayList<>(copyOf(snapshot)));
    handle.set(SmsListViewModel.KEY_UNDO_CATEGORY_ID, categoryId);
    handle.set(SmsListViewModel.KEY_UNDO_CREATED_ELAPSED_MS, createdElapsedMs);
    handle.set(SmsListViewModel.KEY_UNDO_DEADLINE_ELAPSED_MS, deadlineElapsedMs);
    handle.set(SmsListViewModel.KEY_UNDO_DEADLINE_WALL_MS, deadlineWallMs);
  }

  @Test
  public void undoDeadlineElapsedGovernsPureFunction() {
    // live window, boundary counts as expired
    org.junit.Assert.assertFalse(SmsListViewModel.isUndoExpired(1000L, 4000L, 2000L));
    org.junit.Assert.assertFalse(SmsListViewModel.isUndoExpired(1000L, 4000L, 3999L));
    org.junit.Assert.assertTrue(SmsListViewModel.isUndoExpired(1000L, 4000L, 4000L));
    org.junit.Assert.assertTrue(SmsListViewModel.isUndoExpired(1000L, 4000L, 5000L));
    // simulated reboot: monotonic clock reset below the stored creation time
    org.junit.Assert.assertTrue(SmsListViewModel.isUndoExpired(1000000L, 1003000L, 2000L));
  }

  @Test
  public void savedStateRestoresSelectionQueryScrollAndMode() {
    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    SmsListViewModel first = new SmsListViewModel(getApplication(), handle);
    first.setSavedSelectedIds(java.util.Arrays.asList(7L, 9L));
    first.setSavedQuery("hello");
    first.setSavedScrollPosition(4);
    first.setSavedScrollOffset(-36);
    first.setSavedReviewMode(true);

    SmsListViewModel recreated = new SmsListViewModel(getApplication(), handle);
    assertEquals(java.util.Arrays.asList(7L, 9L), recreated.getSavedSelectedIds());
    assertEquals("hello", recreated.getSavedQuery());
    assertEquals(4, recreated.getSavedScrollPosition());
    assertEquals(-36, recreated.getSavedScrollOffset());
    assertEquals(Boolean.TRUE, recreated.getSavedReviewMode());
  }

  private Application getApplication() {
    return RuntimeEnvironment.getApplication();
  }

  @Test
  public void killBeforeDeadlineUndoOfferedAfterRecreationAndRestores()
      throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(1000L, "durable one", categoryId);
    Sms sms = smsFromMap(SmsDao.getAll(ctx).get(0));

    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    SmsListViewModel first = new SmsListViewModel(getApplication(), handle);
    first.swipeDelete(sms, categoryId);
    runPendingWorkToCompletion();
    assertEquals(0, SmsDao.getAll(ctx).size());
    assertTrue(first.hasLiveUndo());

    // process death + recreation with the same saved-state handle
    SmsListViewModel recreated = new SmsListViewModel(getApplication(), handle);
    runPendingWorkToCompletion();
    assertTrue(recreated.hasLiveUndo());
    assertNotNull(recreated.getPendingUndo().getValue());
    assertEquals(1, recreated.getPendingUndo().getValue().size());

    recreated.restorePendingUndo();
    runPendingWorkToCompletion();
    assertEquals(1, SmsDao.getAll(ctx).size());
    assertFalse(recreated.hasLiveUndo());
  }

  @Test
  public void killAfterDeadlinePurgeDeletionStands() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Map<String, String> row = insertSms(1000L, "expired one", categoryId);
    long id = Long.parseLong(row.get(DatabaseContract.Sms._ID));
    List<Map<String, String>> snapshot = SmsDao.getByIds(ctx, Collections.singletonList(id));
    SmsDao.deleteSmsByIds(ctx, Collections.singletonList(id));
    assertEquals(0, SmsDao.getAll(ctx).size());

    long nowElapsed = android.os.SystemClock.elapsedRealtime();
    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    seedUndoHandle(
        handle,
        snapshot,
        categoryId,
        nowElapsed - 5000L,
        nowElapsed - 1000L,
        System.currentTimeMillis() - 1000L);

    SmsListViewModel recreated = new SmsListViewModel(getApplication(), handle);
    runPendingWorkToCompletion();

    assertFalse(recreated.hasLiveUndo());
    assertEquals(null, handle.get(SmsListViewModel.KEY_UNDO_SNAPSHOT));
    assertEquals(0, SmsDao.getAll(ctx).size());
  }

  @Test
  public void wallClockDisagreementElapsedWins() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Map<String, String> row = insertSms(1000L, "wall disagreement", categoryId);
    long id = Long.parseLong(row.get(DatabaseContract.Sms._ID));
    List<Map<String, String>> snapshot = SmsDao.getByIds(ctx, Collections.singletonList(id));
    SmsDao.deleteSmsByIds(ctx, Collections.singletonList(id));

    long nowElapsed = android.os.SystemClock.elapsedRealtime();
    long wallDeadline = System.currentTimeMillis() - 999999L;
    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    seedUndoHandle(
        handle, snapshot, categoryId, nowElapsed - 1000L, nowElapsed + 60000L, wallDeadline);

    SmsListViewModel recreated = new SmsListViewModel(getApplication(), handle);
    runPendingWorkToCompletion();

    assertTrue(recreated.hasLiveUndo());
    assertEquals(wallDeadline, recreated.getPendingUndoDeadlineWallMs());
  }

  @Test
  public void simulatedRebootDeletionStandsAndSweepLeavesDbUnchanged() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Map<String, String> row = insertSms(1000L, "rebooted away", categoryId);
    long id = Long.parseLong(row.get(DatabaseContract.Sms._ID));
    List<Map<String, String>> snapshot = SmsDao.getByIds(ctx, Collections.singletonList(id));
    SmsDao.deleteSmsByIds(ctx, Collections.singletonList(id));
    assertEquals(0, SmsDao.getAll(ctx).size());

    long nowElapsed = android.os.SystemClock.elapsedRealtime();
    long createdAfterResetUptime = nowElapsed + 3600000L;
    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    seedUndoHandle(
        handle,
        snapshot,
        categoryId,
        createdAfterResetUptime,
        createdAfterResetUptime + 3000L,
        System.currentTimeMillis() + 3000L);

    SmsListViewModel recreated = new SmsListViewModel(getApplication(), handle);
    runPendingWorkToCompletion();

    assertFalse(recreated.hasLiveUndo());
    assertEquals(null, handle.get(SmsListViewModel.KEY_UNDO_SNAPSHOT));
    assertEquals(0, SmsDao.getAll(ctx).size());
  }

  @Test
  public void absentSnapshotInitSweepIsNoOp() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(1000L, "still here", categoryId);

    SmsListViewModel recreated =
        new SmsListViewModel(getApplication(), new androidx.lifecycle.SavedStateHandle());
    runPendingWorkToCompletion();

    assertFalse(recreated.hasLiveUndo());
    assertEquals(1, SmsDao.getAll(ctx).size());
  }

  @Test
  public void secondSwipeCommitsPriorSnapshot() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(1000L, "first swiped", categoryId);
    insertSms(2000L, "second swiped", categoryId);
    Sms first = null;
    Sms second = null;
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      if ("first swiped".equals(row.get(DatabaseContract.Sms.KEY_BODY))) {
        first = smsFromMap(row);
      } else {
        second = smsFromMap(row);
      }
    }

    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    SmsListViewModel vm = new SmsListViewModel(getApplication(), handle);
    vm.swipeDelete(first, categoryId);
    runPendingWorkToCompletion();
    assertTrue(vm.hasLiveUndo());

    vm.swipeDelete(second, categoryId);
    runPendingWorkToCompletion();
    assertEquals(0, SmsDao.getAll(ctx).size());
    assertNotNull(vm.getPendingUndo().getValue());
    assertEquals(
        "second swiped", vm.getPendingUndo().getValue().get(0).get(DatabaseContract.Sms.KEY_BODY));

    vm.restorePendingUndo();
    runPendingWorkToCompletion();
    assertEquals(1, SmsDao.getAll(ctx).size());
    assertEquals("second swiped", SmsDao.getAll(ctx).get(0).get(DatabaseContract.Sms.KEY_BODY));

    // the prior deletion stands: no second undo can bring the first row back
    vm.restorePendingUndo();
    runPendingWorkToCompletion();
    assertEquals(1, SmsDao.getAll(ctx).size());
  }

  @Test
  public void swipeDeleteTrainedUndoRestoresVisibility() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Map<String, String> row = insertSms(1000L, "trained undo", categoryId);
    trainSelf(row);

    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    SmsListViewModel vm = new SmsListViewModel(getApplication(), handle);
    vm.swipeDelete(smsFromMap(row), categoryId);
    runPendingWorkToCompletion();
    assertEquals(1, SmsDao.getAll(ctx).size());
    assertEquals("0", SmsDao.getAll(ctx).get(0).get(DatabaseContract.Sms.KEY_VISIBILITY));

    vm.restorePendingUndo();
    runPendingWorkToCompletion();
    assertEquals("1", SmsDao.getAll(ctx).get(0).get(DatabaseContract.Sms.KEY_VISIBILITY));
    assertEquals(1, SmsDao.getVisibleByCategory(ctx, categoryId).size());
  }

  @Test
  public void repeatedSwipeSameRowDoesNotClobberLiveUndo() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(1000L, "swiped twice", categoryId);
    Sms sms = smsFromMap(SmsDao.getAll(ctx).get(0));

    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    SmsListViewModel vm = new SmsListViewModel(getApplication(), handle);
    vm.swipeDelete(sms, categoryId);
    runPendingWorkToCompletion();
    vm.swipeDelete(sms, categoryId);
    runPendingWorkToCompletion();

    assertTrue(vm.hasLiveUndo());
    assertNotNull(vm.getPendingUndo().getValue());
    assertEquals(1, vm.getPendingUndo().getValue().size());
    vm.restorePendingUndo();
    runPendingWorkToCompletion();
    assertEquals(1, SmsDao.getAll(ctx).size());
  }

  private Sms smsByBody(String body) {
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      if (body.equals(row.get(DatabaseContract.Sms.KEY_BODY))) {
        return smsFromMap(row);
      }
    }
    throw new IllegalStateException("no sms with body " + body);
  }

  @Test
  public void batchDeleteCommitsPriorSwipeSnapshot() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(1000L, "swiped first", categoryId);
    insertSms(2000L, "batch deleted", categoryId);
    Sms swiped = smsByBody("swiped first");
    Sms batched = smsByBody("batch deleted");

    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    SmsListViewModel vm = new SmsListViewModel(getApplication(), handle);
    vm.swipeDelete(swiped, categoryId);
    runPendingWorkToCompletion();
    assertTrue(vm.hasLiveUndo());

    AtomicReference<List<Map<String, String>>> batchSnapshot = new AtomicReference<>();
    vm.deleteSms(Collections.singletonList(batched.getId()), categoryId, batchSnapshot::set);
    runPendingWorkToCompletion();

    assertEquals(0, SmsDao.getAll(ctx).size());
    assertNotNull(batchSnapshot.get());
    assertEquals("batch deleted", batchSnapshot.get().get(0).get(DatabaseContract.Sms.KEY_BODY));
    // one live snapshot max: the batch delete committed the prior swipe undo
    assertFalse(vm.hasLiveUndo());
    assertEquals(null, handle.get(SmsListViewModel.KEY_UNDO_SNAPSHOT));
    assertEquals(null, vm.getPendingUndo().getValue());

    // recreation must not re-offer the swiped row
    SmsListViewModel recreated = new SmsListViewModel(getApplication(), handle);
    runPendingWorkToCompletion();
    assertFalse(recreated.hasLiveUndo());
    assertEquals(null, recreated.getPendingUndo().getValue());
  }

  @Test
  public void queuedSwipeUndoWindowStartsWhenDiskTaskRuns() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(1000L, "queued swipe", categoryId);
    Sms sms = smsByBody("queued swipe");

    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    SmsListViewModel vm = new SmsListViewModel(getApplication(), handle);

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

    vm.swipeDelete(sms, categoryId);
    // Queue delay before the disk task runs must not consume the undo
    // window: the deadline is captured inside the disk task, so advancing
    // the clock past a call-time deadline changes nothing.
    ShadowSystemClock.advanceBy(4, TimeUnit.SECONDS);
    releaseBlocker.countDown();
    runPendingWorkToCompletion();

    assertEquals(0, SmsDao.getAll(ctx).size());
    assertTrue("undo window must start at disk execution, not at call time", vm.hasLiveUndo());
    assertNotNull(vm.getPendingUndo().getValue());
    assertTrue(vm.pendingUndoRemainingMs() > 2500L);
  }

  @Test
  public void remainingUndoMsPureFunction() {
    assertEquals(2000L, SmsListViewModel.remainingUndoMs(1000L, 4000L, 2000L));
    assertEquals(1L, SmsListViewModel.remainingUndoMs(1000L, 4000L, 3999L));
    assertEquals(0L, SmsListViewModel.remainingUndoMs(1000L, 4000L, 4000L));
    assertEquals(0L, SmsListViewModel.remainingUndoMs(1000L, 4000L, 9000L));
    // reboot: monotonic reset below creation time leaves no remaining window
    assertEquals(0L, SmsListViewModel.remainingUndoMs(1000000L, 1003000L, 2000L));
  }

  @Test
  public void rebindLateRemainingMsReflectsPersistedDeadline() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Map<String, String> row = insertSms(1000L, "rebind late", categoryId);
    long id = Long.parseLong(row.get(DatabaseContract.Sms._ID));
    List<Map<String, String>> snapshot = SmsDao.getByIds(ctx, Collections.singletonList(id));
    SmsDao.deleteSmsByIds(ctx, Collections.singletonList(id));

    long nowElapsed = android.os.SystemClock.elapsedRealtime();
    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    seedUndoHandle(
        handle,
        snapshot,
        categoryId,
        nowElapsed - 1800L,
        nowElapsed + 1200L,
        System.currentTimeMillis() + 1200L);

    SmsListViewModel recreated = new SmsListViewModel(getApplication(), handle);
    runPendingWorkToCompletion();

    assertNotNull(recreated.getPendingUndo().getValue());
    long remaining = recreated.pendingUndoRemainingMs();
    assertTrue(
        "remaining must be positive and within the seeded window, was " + remaining,
        remaining > 0L && remaining <= 1200L);
  }

  @Test
  public void expiredSnapshotHasZeroRemainingMs() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Map<String, String> row = insertSms(1000L, "expired remaining", categoryId);
    long id = Long.parseLong(row.get(DatabaseContract.Sms._ID));
    List<Map<String, String>> snapshot = SmsDao.getByIds(ctx, Collections.singletonList(id));
    SmsDao.deleteSmsByIds(ctx, Collections.singletonList(id));

    long nowElapsed = android.os.SystemClock.elapsedRealtime();
    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    seedUndoHandle(
        handle,
        snapshot,
        categoryId,
        nowElapsed - 5000L,
        nowElapsed - 1000L,
        System.currentTimeMillis() - 1000L);

    SmsListViewModel recreated = new SmsListViewModel(getApplication(), handle);
    runPendingWorkToCompletion();
    assertEquals(0L, recreated.pendingUndoRemainingMs());
  }

  @Test
  public void fakeRepositoryRefreshUsesRepositoryPagesAndDiskThread() throws InterruptedException {
    assertEquals(SmsDao.PAGE_SIZE, SmsRepository.PAGE_SIZE);
    FakeSmsRepository fake = new FakeSmsRepository();
    List<Sms> page = new ArrayList<>();
    for (int i = 0; i < SmsRepository.PAGE_SIZE; i++) {
      page.add(new Sms(1000L + i, 7L, 50000L - i, 1, 0, "addr", "body-" + i, 0L));
    }
    fake.categoryPageRows = page;
    Sms allRow = new Sms(2000L, 7L, 60000L, 1, 0, "addr", "all", 0L);
    fake.allPageRows = Collections.singletonList(allRow);
    SmsListViewModel vm = new SmsListViewModel(getApplication(), fake);

    vm.refresh(7L);
    runPendingWorkToCompletion();

    List<Sms> emitted = vm.getSms(7L).getValue();
    assertNotNull(emitted);
    assertEquals(SmsRepository.PAGE_SIZE, emitted.size());
    assertEquals(2, fake.pageLimits.size());
    assertEquals(Integer.valueOf(SmsRepository.PAGE_SIZE), fake.pageLimits.get(0));
    assertEquals(Long.valueOf(7L), fake.pageCategoryIds.get(0));
    assertEquals(Long.valueOf(0L), fake.pageAfterDates.get(0));
    assertEquals(Long.valueOf(-1L), fake.pageAfterIds.get(0));
    assertEquals(Integer.valueOf(SmsRepository.PAGE_SIZE), fake.pageLimits.get(1));
    Sms last = page.get(page.size() - 1);
    assertEquals(Long.valueOf(last.getDate()), fake.pageAfterDates.get(1));
    assertEquals(Long.valueOf(last.getId()), fake.pageAfterIds.get(1));

    vm.refresh(SmsListViewModel.ALL_CATEGORIES);
    runPendingWorkToCompletion();

    assertEquals(1, fake.allPageLimits.size());
    assertEquals(Integer.valueOf(SmsRepository.PAGE_SIZE), fake.allPageLimits.get(0));
    assertEquals(Long.valueOf(0L), fake.allPageAfterDates.get(0));
    assertEquals(Long.valueOf(-1L), fake.allPageAfterIds.get(0));
    List<Sms> allEmitted = vm.getSms(SmsListViewModel.ALL_CATEGORIES).getValue();
    assertNotNull(allEmitted);
    assertEquals(1, allEmitted.size());
    assertEquals(2000L, allEmitted.get(0).getId());
    assertAllOnDiskThread(fake.callThreads);
  }

  @Test
  public void fakeRepositoryDeleteRestoreReadAndMoveMapResultsOnDiskThread()
      throws InterruptedException {
    FakeSmsRepository fake = new FakeSmsRepository();
    Map<String, String> snapshotRow = smsMap(1000L, "snap", 4L, 0);
    fake.getByIdsResult = Collections.singletonList(snapshotRow);
    fake.restoreResult = 3;
    androidx.lifecycle.SavedStateHandle handle = new androidx.lifecycle.SavedStateHandle();
    SmsListViewModel vm = new SmsListViewModel(getApplication(), handle, fake);

    vm.markRead(java.util.Arrays.asList(1L, 2L));
    vm.moveToCategory(java.util.Arrays.asList(3L, 4L), 9L);
    AtomicReference<List<Map<String, String>>> callback = new AtomicReference<>();
    vm.deleteSms(Collections.singletonList(5L), 4L, callback::set);
    runPendingWorkToCompletion();

    assertEquals(java.util.Arrays.asList(1L, 2L), fake.markedReadIds);
    assertEquals(java.util.Arrays.asList(3L, 4L), fake.changedIds);
    assertEquals(9L, fake.changedCategoryId);
    assertEquals(1, fake.deletedBatches.size());
    assertEquals(Collections.singletonList(5L), fake.deletedBatches.get(0));
    assertNotNull(callback.get());
    assertEquals("snap", callback.get().get(0).get(DatabaseContract.Sms.KEY_BODY));

    vm.restoreSms(Collections.singletonList(snapshotRow), 4L);
    runPendingWorkToCompletion();
    assertEquals(Integer.valueOf(3), vm.getLastRestoreCount().getValue());
    assertAllOnDiskThread(fake.callThreads);
  }

  private static void assertAllOnDiskThread(List<Thread> threads) {
    assertFalse(threads.isEmpty());
    Thread mainThread = Looper.getMainLooper().getThread();
    for (Thread thread : threads) {
      assertFalse("repository call must run on disk thread", thread == mainThread);
      assertTrue("disk executor thread is daemon", thread.isDaemon());
    }
  }

  private static final class FakeSmsRepository implements SmsRepository {
    final List<Thread> callThreads = new ArrayList<>();
    final List<Integer> pageLimits = new ArrayList<>();
    final List<Long> pageCategoryIds = new ArrayList<>();
    final List<Long> pageAfterDates = new ArrayList<>();
    final List<Long> pageAfterIds = new ArrayList<>();
    final List<Integer> allPageLimits = new ArrayList<>();
    final List<Long> allPageAfterDates = new ArrayList<>();
    final List<Long> allPageAfterIds = new ArrayList<>();
    final List<List<Long>> deletedBatches = new ArrayList<>();
    final List<Long> markedReadIds = new ArrayList<>();
    final List<Long> changedIds = new ArrayList<>();
    long changedCategoryId = -1L;
    List<Sms> categoryPageRows = Collections.emptyList();
    List<Sms> allPageRows = Collections.emptyList();
    List<Map<String, String>> getByIdsResult = Collections.emptyList();
    int restoreResult;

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
      return getByIdsResult;
    }

    @Override
    public int restoreSms(Context context, List<Map<String, String>> rows) {
      recordCall();
      return restoreResult;
    }

    @Override
    public List<Sms> getVisibleByCategoryPage(
        Context context, long categoryId, long afterDate, long afterId, int limit) {
      recordCall();
      pageCategoryIds.add(categoryId);
      pageAfterDates.add(afterDate);
      pageAfterIds.add(afterId);
      pageLimits.add(limit);
      return pageLimits.size() == 1 ? categoryPageRows : Collections.emptyList();
    }

    @Override
    public List<Sms> getAllVisiblePage(Context context, long afterDate, long afterId, int limit) {
      recordCall();
      allPageAfterDates.add(afterDate);
      allPageAfterIds.add(afterId);
      allPageLimits.add(limit);
      return allPageRows;
    }

    @Override
    public long getInboxWatermark(Context context) {
      recordCall();
      return 0L;
    }

    @Override
    public void persistInboxWatermark(Context context, long watermarkMs) {
      recordCall();
    }

    @Override
    public InboxStoreResult storeTrainedInboxSmsBatch(
        Context context,
        List<Map<String, String>> trainedInboxSms,
        long watermarkMs,
        boolean watermarkFrozen) {
      recordCall();
      return new InboxStoreResult(0L, watermarkMs, watermarkFrozen);
    }

    @Override
    public List<Map<String, String>> getCategoryIdsWithSmsCount(Context context) {
      recordCall();
      return Collections.emptyList();
    }

    @Override
    public int markRead(Context context, List<Long> ids) {
      recordCall();
      markedReadIds.addAll(ids);
      return ids.size();
    }

    @Override
    public int changeCategory(Context context, List<Long> ids, long newCategoryId) {
      recordCall();
      changedIds.addAll(ids);
      changedCategoryId = newCategoryId;
      return ids.size();
    }

    @Override
    public int deleteSmsByIds(Context context, List<Long> ids) {
      recordCall();
      deletedBatches.add(new ArrayList<>(ids));
      return ids.size();
    }
  }
}
