package in.rahulja.groupingmessages;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import androidx.lifecycle.ViewModelProvider;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.SmsListViewModel;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SmsActivityPendingUndoTest {

  private Context ctx;
  private SmsActivity activity;
  private org.robolectric.android.controller.ActivityController<SmsActivity> controller;
  private SmsListViewModel viewModel;

  @Before
  public void setUp() throws Exception {
    Application application = RuntimeEnvironment.getApplication();
    java.lang.reflect.Field f = DatabaseHelper.class.getDeclaredField("sInstance");
    f.setAccessible(true);
    DatabaseHelper inst = (DatabaseHelper) f.get(null);
    if (inst != null) {
      inst.close();
      f.set(null, null);
    }
    ctx = application;
    AppDatabase.get(ctx);

    Intent intent = new Intent(application, SmsActivity.class);
    intent.putExtra(SmsActivity.CATEGORY_ID, String.valueOf(SmsListViewModel.ALL_CATEGORIES));
    controller = Robolectric.buildActivity(SmsActivity.class, intent);
    activity = controller.create().start().resume().visible().get();
    viewModel = new ViewModelProvider(activity).get(SmsListViewModel.class);
  }

  private void drainDisk() throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AppExecutors.disk(latch::countDown);
    assertTrue(latch.await(10, TimeUnit.SECONDS));
    shadowOf(Looper.getMainLooper()).idle();
  }

  private Sms insertSms(long date, String body, long categoryId) {
    Map<String, String> map = new HashMap<>();
    map.put(DatabaseContract.Sms.KEY_DATE, String.valueOf(date));
    map.put(DatabaseContract.Sms.KEY_PERSON, "0");
    map.put(DatabaseContract.Sms.KEY_READ, "0");
    map.put(DatabaseContract.Sms.KEY_SEEN, "0");
    map.put(DatabaseContract.Sms.KEY_SUBJECT, "subject");
    map.put(DatabaseContract.Sms.KEY_BODY, body);
    map.put(DatabaseContract.Sms.KEY_CLEANED_SMS, "");
    map.put(DatabaseContract.Sms.KEY_VISIBILITY, "1");
    map.put(DatabaseContract.Sms.KEY_SENDER_TYPE, "-1");
    map.put(DatabaseContract.Sms.KEY_ADDRESS, "+15551234567");
    map.put(DatabaseContract.Sms.KEY_SIMILAR_TO, "0");
    map.put(DatabaseContract.Sms.KEY_SIM_SCORE, "0.0");
    map.put(DatabaseContract.Sms.KEY_CATEGORY_ID, String.valueOf(categoryId));
    SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(map));
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      if (body.equals(row.get(DatabaseContract.Sms.KEY_BODY))) {
        return new Sms(
            Long.parseLong(row.get(DatabaseContract.Sms._ID)),
            Long.parseLong(row.get(DatabaseContract.Sms.KEY_CATEGORY_ID)),
            Long.parseLong(row.get(DatabaseContract.Sms.KEY_DATE)),
            1,
            0,
            row.get(DatabaseContract.Sms.KEY_ADDRESS),
            body,
            0L);
      }
    }
    throw new IllegalStateException("sms not stored: " + body);
  }

  @Test
  public void swipeShowsPendingUndoSnackbarAndBatchCommitDismissesIt() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Sms swiped = insertSms(1000L, "activity swiped", categoryId);
    Sms batched = insertSms(2000L, "activity batched", categoryId);

    viewModel.swipeDelete(swiped, SmsListViewModel.ALL_CATEGORIES);
    drainDisk();

    assertNotNull(activity.pendingUndoSnackbar);
    assertTrue(
        activity.pendingUndoSnackbar.isShown() || activity.pendingUndoSnackbar.isShownOrQueued());

    // Batch delete commits the prior swipe snapshot: the pending-undo
    // Snackbar must be dismissed even though its own timeout has not elapsed.
    viewModel.deleteSms(
        Collections.singletonList(batched.getId()),
        SmsListViewModel.ALL_CATEGORIES,
        snapshot -> {});
    drainDisk();

    assertFalse(
        activity.pendingUndoSnackbar.isShown() || activity.pendingUndoSnackbar.isShownOrQueued());
  }

  @Test
  public void rebindLateSnackbarDurationIsRemainingDeadline() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Sms swiped = insertSms(1000L, "rebind snackbar", categoryId);

    viewModel.swipeDelete(swiped, SmsListViewModel.ALL_CATEGORIES);
    drainDisk();
    assertNotNull(activity.pendingUndoSnackbar);

    // Rebind at T+1800ms of the 3000ms window: the re-offered Snackbar must
    // live only for the remaining persisted deadline, not a fresh window.
    ShadowSystemClock.advanceBy(1800, TimeUnit.MILLISECONDS);
    shadowOf(Looper.getMainLooper()).idle();

    SmsActivity recreated = controller.recreate().visible().get();
    drainDisk();

    assertNotNull(recreated.pendingUndoSnackbar);
    int duration = recreated.pendingUndoSnackbar.getDuration();
    assertTrue(
        "duration must be within remaining window (1200ms), was " + duration,
        duration > 0 && duration <= 1200);
  }
}
