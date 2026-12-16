package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.domain.Suggestion;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.ui.SmsReviewCoordinator;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.SmsListViewModel;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SmsActivitySuggestionGenerationTest {

  private static final long CATEGORY_ID = 2L;
  private static final String EXEMPLAR = "alpha bravo charlie delta echo foxtrot golf hotel";
  private static final long AWAIT_SECONDS = 10L;

  private Context ctx;
  private SmsActivity activity;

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

    Intent intent = new Intent(application, SmsActivity.class);
    intent.putExtra(SmsActivity.CATEGORY_ID, String.valueOf(SmsListViewModel.ALL_CATEGORIES));
    intent.putExtra(SmsActivity.EXTRA_REVIEW, true);
    activity =
        Robolectric.buildActivity(SmsActivity.class, intent)
            .create()
            .start()
            .resume()
            .visible()
            .get();
    settleBackgroundWork();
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

  private static void settleBackgroundWork() throws InterruptedException {
    // Drains the refresh -> onSmsLoaded -> suggestion -> filter chain queued by
    // activity resume, with latches plus main-looper idle and no sleeps.
    for (int i = 0; i < 4; i++) {
      CountDownLatch latch = new CountDownLatch(1);
      AppExecutors.disk(latch::countDown);
      assertTrue("background work timed out", latch.await(AWAIT_SECONDS, TimeUnit.SECONDS));
      shadowOf(Looper.getMainLooper()).idle();
    }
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

  @SuppressWarnings("unchecked")
  private static Map<Long, Suggestion> suggestionsOf(SmsActivity target) throws Exception {
    Field field = SmsActivity.class.getDeclaredField("suggestions");
    field.setAccessible(true);
    return (Map<Long, Suggestion>) field.get(target);
  }

  @SuppressWarnings("unchecked")
  private static List<Sms> loadedSmsOf(SmsActivity target) throws Exception {
    Field field = SmsActivity.class.getDeclaredField("allLoadedSms");
    field.setAccessible(true);
    return (List<Sms>) field.get(target);
  }

  private static SmsReviewCoordinator coordinatorOf(SmsActivity target) throws Exception {
    Field field = SmsActivity.class.getDeclaredField("reviewCoordinator");
    field.setAccessible(true);
    return (SmsReviewCoordinator) field.get(target);
  }

  @Test
  public void staleGenerationChunksAreDroppedAndOnlyLatestSuggestionsApply() throws Exception {
    assertTrue(activity.isReviewMode());
    Method onSmsLoaded = SmsActivity.class.getDeclaredMethod("onSmsLoaded", List.class);
    onSmsLoaded.setAccessible(true);
    SmsReviewCoordinator coordinator = coordinatorOf(activity);
    Field loadGeneration = SmsReviewCoordinator.class.getDeclaredField("loadGeneration");
    loadGeneration.setAccessible(true);
    Field coordinatorSuggestionsField = SmsReviewCoordinator.class.getDeclaredField("suggestions");
    coordinatorSuggestionsField.setAccessible(true);
    // Resume already delivered the seed load; reset state so the two explicit
    // loads below are generations 1 and 2 and nothing is pre-applied.
    loadGeneration.setInt(coordinator, 0);
    coordinatorSuggestionsField.set(coordinator, new LinkedHashMap<Long, Suggestion>());
    Field suggestionsField = SmsActivity.class.getDeclaredField("suggestions");
    suggestionsField.setAccessible(true);
    suggestionsField.set(activity, new LinkedHashMap<Long, Suggestion>());
    Field loadedField = SmsActivity.class.getDeclaredField("allLoadedSms");
    loadedField.setAccessible(true);
    loadedField.set(activity, new ArrayList<Sms>());
    assertTrue(
        "activity must start without applied suggestions", suggestionsOf(activity).isEmpty());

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

      List<Sms> staleGeneration = reviewList(1000L, 51, "stale");
      List<Sms> currentGeneration = reviewList(2000L, 3, "current");

      onSmsLoaded.invoke(activity, staleGeneration);
      assertEquals(1, loadGeneration.getInt(coordinator));
      onSmsLoaded.invoke(activity, currentGeneration);
      assertEquals(2, loadGeneration.getInt(coordinator));

      shadowOf(Looper.getMainLooper()).idle();
      assertTrue(
          "no generation may apply while disk scoring is blocked",
          suggestionsOf(activity).isEmpty());

      CountDownLatch scoringFinished = new CountDownLatch(1);
      AppExecutors.disk(scoringFinished::countDown);
      releaseDiskGate.countDown();
      assertTrue(
          "queued generation scoring did not finish",
          scoringFinished.await(AWAIT_SECONDS, TimeUnit.SECONDS));

      // Stale generation's first chunk callback must return false, posting no
      // main-thread runnable ahead of the current generation's apply.
      shadowOf(Looper.getMainLooper()).runOneTask();

      Map<Long, Suggestion> applied = suggestionsOf(activity);
      Set<Long> expectedIds = new LinkedHashSet<>();
      for (Sms sms : currentGeneration) {
        expectedIds.add(sms.getId());
      }
      assertEquals(
          "only current-generation suggestions should apply", expectedIds, applied.keySet());
      for (Sms sms : staleGeneration) {
        assertNull("stale suggestion applied for id " + sms.getId(), applied.get(sms.getId()));
      }
      for (Suggestion suggestion : applied.values()) {
        assertEquals(CATEGORY_ID, suggestion.categoryId);
        assertTrue(suggestion.score > 0.0);
      }
      assertSame(currentGeneration, loadedSmsOf(activity));
    } finally {
      releaseDiskGate.countDown();
    }
    settleBackgroundWork();
  }
}
