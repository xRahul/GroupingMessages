package in.rahulja.groupingmessages.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.os.Looper;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.data.provider.SmsProviderGateway;
import in.rahulja.groupingmessages.data.repository.CategoryRepository;
import in.rahulja.groupingmessages.domain.Suggestion;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.vm.AppExecutors;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SmsReviewCoordinatorTest {

  private static final long CATEGORY_ID = 2L;
  private static final String EXEMPLAR = "alpha bravo charlie delta echo foxtrot golf hotel";
  private static final long AWAIT_SECONDS = 10L;

  private Application ctx;
  private FakeGateway gateway;
  private FakeCategoryRepository categoryRepository;
  private RecordingHost host;
  private SmsReviewCoordinator coordinator;

  @Before
  public void setUp() throws Exception {
    Application application = RuntimeEnvironment.getApplication();
    Field f = DatabaseHelper.class.getDeclaredField("sInstance");
    f.setAccessible(true);
    DatabaseHelper inst = (DatabaseHelper) f.get(null);
    if (inst != null) {
      inst.close();
      f.set(null, null);
    }
    ctx = application;
    AppDatabase.get(ctx);
    AppDatabase.get(ctx)
        .execSQL(
            "INSERT OR IGNORE INTO category (_id, name, color, visibility)"
                + " VALUES (2, 'Bank', '-16711936', 1)");
    SmsDao.storeTrainedInboxSms(
        ctx, Collections.singletonList(smsMap(1000L, EXEMPLAR, CATEGORY_ID)));
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      if (String.valueOf(CATEGORY_ID).equals(row.get(DatabaseContract.Sms.KEY_CATEGORY_ID))) {
        row.put(DatabaseContract.Sms.KEY_SIMILAR_TO, row.get(DatabaseContract.Sms._ID));
        row.put(DatabaseContract.Sms.KEY_SIM_SCORE, "1.0");
        SmsDao.updateSmsData(ctx, row);
      }
    }
    shadowOf(Looper.getMainLooper()).idle();
    gateway = new FakeGateway();
    categoryRepository = new FakeCategoryRepository();
    host = new RecordingHost();
    coordinator = new SmsReviewCoordinator(ctx, gateway, categoryRepository, host);
  }

  private static Map<String, String> smsMap(long date, String body, long categoryId) {
    Map<String, String> m = new LinkedHashMap<>();
    m.put(DatabaseContract.Sms.KEY_DATE, String.valueOf(date));
    m.put(DatabaseContract.Sms.KEY_PERSON, "0");
    m.put(DatabaseContract.Sms.KEY_READ, "0");
    m.put(DatabaseContract.Sms.KEY_SEEN, "0");
    m.put(DatabaseContract.Sms.KEY_SUBJECT, "");
    m.put(DatabaseContract.Sms.KEY_BODY, body);
    m.put(DatabaseContract.Sms.KEY_CLEANED_SMS, "");
    m.put(DatabaseContract.Sms.KEY_VISIBILITY, "1");
    m.put(DatabaseContract.Sms.KEY_SENDER_TYPE, "-1");
    m.put(DatabaseContract.Sms.KEY_ADDRESS, "+15550000000");
    m.put(DatabaseContract.Sms.KEY_SIMILAR_TO, "0");
    m.put(DatabaseContract.Sms.KEY_SIM_SCORE, "0.0");
    m.put(DatabaseContract.Sms.KEY_CATEGORY_ID, String.valueOf(categoryId));
    return m;
  }

  private static List<Sms> reviewList(long idBase, int count, String bodyPrefix) {
    List<Sms> list = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      long id = idBase + i;
      list.add(
          new Sms(id, 1L, id, 1, 0, "+15550000000", EXEMPLAR + " " + bodyPrefix + i, 0L, 0.0f));
    }
    return list;
  }

  private static void drainDisk() throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AppExecutors.disk(latch::countDown);
    assertTrue("disk work timed out", latch.await(AWAIT_SECONDS, TimeUnit.SECONDS));
  }

  @Test
  public void earlyInactiveHostGuardPreventsDispatchBeforeGenerationIncrement() throws Exception {
    host.finishingOrDestroyed = true;
    coordinator.load(reviewList(1000L, 3, "inactive"), true);
    drainDisk();
    shadowOf(Looper.getMainLooper()).idle();

    assertEquals(0, gateway.contactCalls.get());
    assertEquals(0, categoryRepository.visibleCalls.get());
    assertTrue(host.applies.isEmpty());

    host.finishingOrDestroyed = false;
    List<Sms> active = reviewList(1100L, 3, "active");
    coordinator.load(active, false);
    drainDisk();
    shadowOf(Looper.getMainLooper()).idle();

    assertEquals("generation must not have advanced while inactive", 1, host.applies.size());
    assertEquals(1, host.applies.get(0).generation);
    assertSame(active, host.applies.get(0).sms);
  }

  @Test
  public void staleGenerationChunksAreDroppedAndOnlyCurrentApplied() throws Exception {
    CountDownLatch releaseDiskGate = new CountDownLatch(1);
    CountDownLatch diskGateEntered = new CountDownLatch(1);
    try {
      AppExecutors.disk(() -> {
        diskGateEntered.countDown();
        try {
          releaseDiskGate.await(AWAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      });
      assertTrue("disk gate did not start", diskGateEntered.await(AWAIT_SECONDS, TimeUnit.SECONDS));

      List<Sms> staleGeneration = reviewList(2000L, 51, "stale");
      List<Sms> currentGeneration = reviewList(3000L, 3, "current");
      coordinator.load(staleGeneration, true);
      coordinator.load(currentGeneration, true);

      CountDownLatch scoringFinished = new CountDownLatch(1);
      AppExecutors.disk(scoringFinished::countDown);
      releaseDiskGate.countDown();
      assertTrue(
          "queued generation scoring did not finish",
          scoringFinished.await(AWAIT_SECONDS, TimeUnit.SECONDS));
      assertTrue("no apply may run before main processes", host.applies.isEmpty());

      // Stale generation's first chunk callback must return false, posting no
      // main-thread runnable ahead of the current generation's apply.
      shadowOf(Looper.getMainLooper()).runOneTask();

      assertEquals(1, host.applies.size());
      Applied current = host.applies.get(0);
      assertEquals(2, current.generation);
      assertSame(currentGeneration, current.sms);
      assertTrue(current.onMainThread);
      Set<Long> expectedIds = new LinkedHashSet<>();
      for (Sms sms : currentGeneration) {
        expectedIds.add(sms.getId());
      }
      assertEquals(expectedIds, current.suggestions.keySet());
      for (Sms sms : staleGeneration) {
        assertNull(
            "stale suggestion applied for id " + sms.getId(), current.suggestions.get(sms.getId()));
      }
      for (Suggestion suggestion : current.suggestions.values()) {
        assertEquals(CATEGORY_ID, suggestion.categoryId);
        assertTrue(suggestion.score > 0.0);
      }
    } finally {
      releaseDiskGate.countDown();
    }
  }

  @Test
  public void inactiveHostMainThreadApplicationIsDiscarded() throws Exception {
    List<Sms> loaded = reviewList(4000L, 3, "discard");
    coordinator.load(loaded, true);
    host.finishingOrDestroyed = true;
    drainDisk();
    shadowOf(Looper.getMainLooper()).idle();

    assertEquals(1, gateway.contactCalls.get());
    assertEquals(1, categoryRepository.visibleCalls.get());
    assertTrue("inactive host must not receive applied suggestions", host.applies.isEmpty());
    assertEquals(0, host.nonMainLifecycleChecks.get());
  }

  @Test
  public void reviewChunksMergeInOrder() throws Exception {
    List<Sms> loaded = reviewList(5000L, 51, "merge");
    coordinator.load(loaded, true);
    drainDisk();
    assertTrue(host.applies.isEmpty());

    shadowOf(Looper.getMainLooper()).runOneTask();
    assertEquals(1, host.applies.size());
    Applied first = host.applies.get(0);
    assertEquals(1, first.generation);
    assertTrue(first.onMainThread);
    assertEquals(50, first.suggestions.size());
    for (int i = 0; i < 50; i++) {
      assertTrue(first.suggestions.containsKey(5000L + i));
      assertNull(first.suggestions.get(5050L));
    }

    shadowOf(Looper.getMainLooper()).runOneTask();
    assertEquals(2, host.applies.size());
    Applied second = host.applies.get(1);
    assertTrue(second.onMainThread);
    assertEquals(51, second.suggestions.size());
    for (long id = 5000L; id < 5051L; id++) {
      assertTrue(second.suggestions.containsKey(id));
      assertEquals(CATEGORY_ID, second.suggestions.get(id).categoryId);
    }
    assertSame(loaded, second.sms);
  }

  @Test
  public void applyIsDispatchedOnMainThreadAfterDiskResolution() throws Exception {
    List<Sms> loaded = reviewList(6000L, 2, "dispatch");
    coordinator.load(loaded, false);
    drainDisk();
    assertTrue("apply must be posted to main, not run on disk", host.applies.isEmpty());

    shadowOf(Looper.getMainLooper()).idle();
    assertEquals(1, host.applies.size());
    Applied applied = host.applies.get(0);
    assertEquals(1, applied.generation);
    assertTrue(applied.onMainThread);
    assertSame(loaded, applied.sms);
    assertTrue(applied.suggestions.isEmpty());
    assertEquals(
        new LinkedHashSet<>(Collections.singletonList("+15550000000")), gateway.lastAddresses);
    assertEquals("Bank", applied.categoryNames.get(CATEGORY_ID));
    assertEquals("name:+15550000000", applied.contactNames.get("+15550000000"));
  }

  private static final class Applied {
    final int generation;
    final List<Sms> sms;
    final Map<String, String> contactNames;
    final Map<Long, String> categoryNames;
    final Map<Long, Suggestion> suggestions;
    final boolean onMainThread;

    Applied(
        int generation,
        List<Sms> sms,
        Map<String, String> contactNames,
        Map<Long, String> categoryNames,
        Map<Long, Suggestion> suggestions) {
      this.generation = generation;
      this.sms = sms;
      this.contactNames = new HashMap<>(contactNames);
      this.categoryNames = new HashMap<>(categoryNames);
      this.suggestions = new HashMap<>(suggestions);
      this.onMainThread = Looper.myLooper() == Looper.getMainLooper();
    }
  }

  private static final class RecordingHost implements SmsReviewCoordinator.Host {
    volatile boolean finishingOrDestroyed;
    final List<Applied> applies = new ArrayList<>();
    final AtomicInteger nonMainLifecycleChecks = new AtomicInteger();

    @Override
    public boolean isFinishingOrDestroyed() {
      if (Looper.myLooper() != Looper.getMainLooper()) {
        nonMainLifecycleChecks.incrementAndGet();
      }
      return finishingOrDestroyed;
    }

    @Override
    public void applyLoaded(
        int generation,
        List<Sms> sms,
        Map<String, String> contactNames,
        Map<Long, String> categoryNames,
        Map<Long, Suggestion> suggestions) {
      applies.add(new Applied(generation, sms, contactNames, categoryNames, suggestions));
    }
  }

  private static final class FakeGateway implements SmsProviderGateway {
    final AtomicInteger contactCalls = new AtomicInteger();
    Set<String> lastAddresses = Collections.emptySet();

    @Override
    public void fetchLatestSmsInBatches(Context context, BatchConsumer consumer) {}

    @Override
    public Map<String, String> getContactNames(Context context, Set<String> addressSet) {
      contactCalls.incrementAndGet();
      lastAddresses = new LinkedHashSet<>(addressSet);
      Map<String, String> names = new HashMap<>();
      for (String address : addressSet) {
        names.put(address, "name:" + address);
      }
      return names;
    }
  }

  private static final class FakeCategoryRepository implements CategoryRepository {
    final AtomicInteger visibleCalls = new AtomicInteger();
    final Map<Long, String> categoryNames = new HashMap<>();

    FakeCategoryRepository() {
      categoryNames.put(CATEGORY_ID, "Bank");
    }

    @Override
    public List<Map<String, String>> getAllVisibleCategories(Context context) {
      return Collections.emptyList();
    }

    @Override
    public Boolean addCategory(Context context, Map<String, String> category) {
      return false;
    }

    @Override
    public void deleteCategory(Context context, long categoryId) {}

    @Override
    public Map<Long, String> getVisibleCategoryNameMap(Context context) {
      visibleCalls.incrementAndGet();
      return new HashMap<>(categoryNames);
    }
  }
}
