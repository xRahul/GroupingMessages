package in.rahulja.groupingmessages;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.MenuItem;
import android.view.View;
import androidx.appcompat.view.menu.MenuBuilder;
import androidx.appcompat.widget.PopupMenu;
import androidx.lifecycle.ViewModelProvider;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.SmsListViewModel;
import java.lang.reflect.Field;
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

/**
 * Task 10 visible swipe equivalents: overflow Delete/Undo and long-press row Delete/Undo/Select
 * dispatch the same durable path as a swipe ({@code SmsListViewModel.swipeDelete} via {@code
 * onSmsRemovedByUser} / {@code restorePendingUndo}), never a parallel delete path.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SmsActivityVisibleDeleteTest {

  private Context ctx;
  private SmsActivity activity;
  private SmsListViewModel viewModel;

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
    in.rahulja.groupingmessages.data.db.AppDatabase.get(ctx);

    Intent intent = new Intent(application, SmsActivity.class);
    intent.putExtra(SmsActivity.CATEGORY_ID, String.valueOf(SmsListViewModel.ALL_CATEGORIES));
    activity =
        Robolectric.buildActivity(SmsActivity.class, intent)
            .create()
            .start()
            .resume()
            .visible()
            .get();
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

  private void drainUntilAdapterPopulated() throws InterruptedException {
    Field f;
    try {
      f = SmsActivity.class.getDeclaredField("smsItemsAdapter");
    } catch (NoSuchFieldException e) {
      throw new AssertionError(e);
    }
    f.setAccessible(true);
    for (int i = 0; i < 50; i++) {
      drainDisk();
      Object adapter;
      try {
        adapter = f.get(activity);
      } catch (IllegalAccessException e) {
        throw new AssertionError(e);
      }
      if (adapter != null
          && ((androidx.recyclerview.widget.RecyclerView.Adapter<?>) adapter).getItemCount() > 0) {
        return;
      }
      Thread.sleep(20);
    }
    throw new IllegalStateException("adapter never populated");
  }

  private boolean storedContainsBody(String body) {
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      if (body.equals(row.get(DatabaseContract.Sms.KEY_BODY))) {
        return true;
      }
    }
    return false;
  }

  @Test
  public void overflowMenuHasDeleteAndHiddenUndoWithoutSnapshot() {
    MenuBuilder menu = new MenuBuilder(activity);
    activity.onCreateOptionsMenu(menu);

    assertNotNull(menu.findItem(R.id.action_sms_delete));
    MenuItem undo = menu.findItem(R.id.action_sms_undo_delete);
    assertNotNull(undo);

    activity.onPrepareOptionsMenu(menu);
    assertFalse("undo overflow item must hide while no snapshot lives", undo.isVisible());
  }

  @Test
  public void overflowDeleteAndUndoReuseSwipeUndoPath() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Sms target = insertSms(1000L, "overflow visible delete", categoryId);
    viewModel.refresh(SmsListViewModel.ALL_CATEGORIES);
    drainUntilAdapterPopulated();

    // Overflow Delete now targets the last touched row: touch the only row.
    androidx.recyclerview.widget.RecyclerView.ViewHolder holder = holderAt(0);
    assertNotNull(holder);
    holder.itemView.performClick();

    MenuBuilder menu = new MenuBuilder(activity);
    activity.onCreateOptionsMenu(menu);
    MenuItem delete = menu.findItem(R.id.action_sms_delete);
    assertTrue(activity.onOptionsItemSelected(delete));
    drainDisk();

    assertTrue("overflow delete must store a live M5 undo snapshot", viewModel.hasLiveUndo());
    assertFalse(storedContainsBody("overflow visible delete"));

    activity.onPrepareOptionsMenu(menu);
    MenuItem undo = menu.findItem(R.id.action_sms_undo_delete);
    assertTrue("undo overflow item must show while snapshot lives", undo.isVisible());
    assertTrue(activity.onOptionsItemSelected(undo));
    drainDisk();

    assertTrue(storedContainsBody("overflow visible delete"));
    assertFalse(viewModel.hasLiveUndo());
    assertNotNull(target);
  }

  private androidx.recyclerview.widget.RecyclerView.ViewHolder holderAt(int position) {
    try {
      Field f = SmsActivity.class.getDeclaredField("listView");
      f.setAccessible(true);
      androidx.recyclerview.widget.RecyclerView list =
          (androidx.recyclerview.widget.RecyclerView) f.get(activity);
      return list.findViewHolderForAdapterPosition(position);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  // I4: overflow Delete targets the last touched/focused row, not whatever
  // happens to be first visible.
  @Test
  public void overflowDeleteTargetsLastTouchedRow() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    insertSms(1000L, "oldest body", categoryId);
    insertSms(2000L, "middle body", categoryId);
    insertSms(3000L, "newest body", categoryId);
    viewModel.refresh(SmsListViewModel.ALL_CATEGORIES);
    drainUntilAdapterPopulated();
    drainDisk();

    // Adapter order is newest first: position 2 is the oldest row.
    androidx.recyclerview.widget.RecyclerView.ViewHolder holder = holderAt(2);
    assertNotNull("row 2 holder must be laid out to touch it", holder);
    holder.itemView.performClick();

    MenuBuilder menu = new MenuBuilder(activity);
    activity.onCreateOptionsMenu(menu);
    assertTrue(activity.onOptionsItemSelected(menu.findItem(R.id.action_sms_delete)));
    drainDisk();

    assertFalse("overflow delete must hit the touched row", storedContainsBody("oldest body"));
    assertTrue(storedContainsBody("middle body"));
    assertTrue(storedContainsBody("newest body"));
  }

  // I4: with no row touched/focused, overflow Delete is disabled and a
  // dispatched click deletes nothing (overflow Undo still works).
  @Test
  public void overflowDeleteWithoutRowFocusIsDisabledNoOp() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Sms target = insertSms(1000L, "untouched body", categoryId);
    viewModel.refresh(SmsListViewModel.ALL_CATEGORIES);
    drainUntilAdapterPopulated();
    drainDisk();

    MenuBuilder menu = new MenuBuilder(activity);
    activity.onCreateOptionsMenu(menu);
    activity.onPrepareOptionsMenu(menu);
    MenuItem delete = menu.findItem(R.id.action_sms_delete);
    assertFalse("delete must be disabled until a row is touched/focused", delete.isEnabled());
    assertTrue(activity.onOptionsItemSelected(delete));
    drainDisk();
    assertTrue(
        "no-focus overflow delete must not delete anything", storedContainsBody("untouched body"));
    assertFalse(viewModel.hasLiveUndo());

    // Overflow Undo is unaffected by focus: a swipe-path delete still undoes.
    viewModel.swipeDelete(target, SmsListViewModel.ALL_CATEGORIES);
    drainDisk();
    assertFalse(storedContainsBody("untouched body"));
    activity.onPrepareOptionsMenu(menu);
    MenuItem undo = menu.findItem(R.id.action_sms_undo_delete);
    assertTrue(undo.isVisible());
    assertTrue(activity.onOptionsItemSelected(undo));
    drainDisk();
    assertTrue(storedContainsBody("untouched body"));
  }

  @Test
  public void longPressRowMenuDispatchesSameSwipePath() throws InterruptedException {
    long categoryId = CategoryDao.insert(ctx, "News");
    Sms target = insertSms(1000L, "long press visible delete", categoryId);
    drainDisk();

    PopupMenu popup = activity.showSmsRowMenu(target, new View(activity));
    assertNotNull(popup.getMenu().findItem(R.id.action_row_sms_delete));
    MenuItem rowUndo = popup.getMenu().findItem(R.id.action_row_sms_undo_delete);
    assertNotNull(rowUndo);
    assertNotNull(popup.getMenu().findItem(R.id.action_row_sms_select));
    assertFalse("row undo hides while no snapshot lives", rowUndo.isVisible());

    activity.deleteSmsViaVisibleEquivalent(target);
    drainDisk();
    assertTrue(viewModel.hasLiveUndo());
    assertFalse(storedContainsBody("long press visible delete"));

    PopupMenu popup2 = activity.showSmsRowMenu(target, new View(activity));
    assertTrue(popup2.getMenu().findItem(R.id.action_row_sms_undo_delete).isVisible());

    assertTrue(activity.undoVisibleDelete());
    drainDisk();
    assertTrue(storedContainsBody("long press visible delete"));
  }
}
