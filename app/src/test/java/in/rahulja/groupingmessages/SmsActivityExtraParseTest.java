package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.provider.SmsProviderGateway;
import in.rahulja.groupingmessages.data.repository.CategoryRepository;
import in.rahulja.groupingmessages.domain.Suggestion;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.ui.SmsReviewCoordinator;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.SmsListViewModel;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SmsActivityExtraParseTest {

  private Application application;

  @Before
  public void setUp() throws Exception {
    java.lang.reflect.Field f = DatabaseHelper.class.getDeclaredField("sInstance");
    f.setAccessible(true);
    DatabaseHelper inst = (DatabaseHelper) f.get(null);
    if (inst != null) {
      inst.close();
      f.set(null, null);
    }
    application = RuntimeEnvironment.getApplication();
    AppDatabase.get(application);
  }

  private static int requestCode(String fieldName) throws Exception {
    java.lang.reflect.Field f = SmsActivity.class.getDeclaredField(fieldName);
    f.setAccessible(true);
    return f.getInt(null);
  }

  private SmsActivity startValidActivity() {
    Intent intent = new Intent(application, SmsActivity.class);
    intent.putExtra(SmsActivity.CATEGORY_ID, String.valueOf(SmsListViewModel.ALL_CATEGORIES));
    return Robolectric.buildActivity(SmsActivity.class, intent)
        .create()
        .start()
        .resume()
        .visible()
        .get();
  }

  @Test
  public void nonNumericCategoryIdExtraFinishesWithoutCrash() {
    Intent intent = new Intent(application, SmsActivity.class);
    intent.putExtra(SmsActivity.CATEGORY_ID, "not-a-number");
    SmsActivity activity = Robolectric.buildActivity(SmsActivity.class, intent).create().get();
    assertTrue(activity.isFinishing());
  }

  @Test
  public void missingCategoryIdExtraFinishesWithoutCrash() {
    Intent intent = new Intent(application, SmsActivity.class);
    SmsActivity activity = Robolectric.buildActivity(SmsActivity.class, intent).create().get();
    assertTrue(activity.isFinishing());
  }

  @Test
  public void batchResultWithNonNumericCategoryDoesNotCrash() throws Exception {
    SmsActivity activity = startValidActivity();
    Intent result = new Intent();
    result.putExtra(SmsActivity.CATEGORY_ID, "bogus");
    activity.onActivityResult(
        requestCode("BATCH_CATEGORY_REQUEST_CODE"), Activity.RESULT_OK, result);
    assertFalse(activity.isFinishing());
  }

  @Test
  public void batchResultWithNumericCategoryStillHandled() throws Exception {
    SmsActivity activity = startValidActivity();
    Intent result = new Intent();
    result.putExtra(SmsActivity.CATEGORY_ID, "2");
    activity.onActivityResult(
        requestCode("BATCH_CATEGORY_REQUEST_CODE"), Activity.RESULT_OK, result);
    assertFalse(activity.isFinishing());
  }

  @Test
  public void singleChangeResultWithMissingCategoryDoesNotCrash() throws Exception {
    SmsActivity activity = startValidActivity();
    Intent result = new Intent();
    result.putExtra(ChangeCategoryActivity.SMS_ID, "123");
    activity.onActivityResult(
        requestCode("CHANGE_CATEGORY_REQUEST_CODE"), Activity.RESULT_OK, result);
    assertFalse(activity.isFinishing());
  }

  @Test
  public void singleChangeResultWithNonNumericCategoryDoesNotCrash() throws Exception {
    SmsActivity activity = startValidActivity();
    Intent result = new Intent();
    result.putExtra(SmsActivity.CATEGORY_ID, "bogus");
    result.putExtra(ChangeCategoryActivity.SMS_ID, "123");
    activity.onActivityResult(
        requestCode("CHANGE_CATEGORY_REQUEST_CODE"), Activity.RESULT_OK, result);
    assertFalse(activity.isFinishing());
  }

  @Test
  public void singleChangeResultWithNonNumericListPositionDoesNotCrash() throws Exception {
    SmsActivity activity = startValidActivity();
    Intent result = new Intent();
    result.putExtra(SmsActivity.CATEGORY_ID, "2");
    result.putExtra("sms_list_position", "bogus");
    activity.onActivityResult(
        requestCode("CHANGE_CATEGORY_REQUEST_CODE"), Activity.RESULT_OK, result);
    assertFalse(activity.isFinishing());
  }

  @Test
  public void contactResolutionRunsOncePerDistinctAddressPerLoad() throws Exception {
    List<Sms> loaded =
        Arrays.asList(
            new Sms(1L, 1L, 1000L, 1, 0, "+15550000001", "body-a", 0L),
            new Sms(2L, 1L, 2000L, 1, 0, "+15550000001", "body-b", 0L),
            new Sms(3L, 1L, 3000L, 1, 0, "+15550000002", "body-c", 0L),
            new Sms(4L, 1L, 4000L, 1, 0, null, "body-d", 0L));
    AtomicInteger resolverCalls = new AtomicInteger();
    AtomicReference<Set<String>> resolvedAddresses = new AtomicReference<>();
    SmsProviderGateway gateway =
        new SmsProviderGateway() {
          @Override
          public void fetchLatestSmsInBatches(Context context, BatchConsumer consumer) {}

          @Override
          public Map<String, String> getContactNames(Context context, Set<String> addresses) {
            resolverCalls.incrementAndGet();
            resolvedAddresses.set(new LinkedHashSet<>(addresses));
            Map<String, String> fake = new LinkedHashMap<>();
            for (String address : addresses) {
              fake.put(address, "name:" + address);
            }
            return fake;
          }
        };
    CategoryRepository repository =
        new CategoryRepository() {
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
            return Collections.emptyMap();
          }
        };
    AtomicReference<Map<String, String>> appliedNames = new AtomicReference<>();
    SmsReviewCoordinator coordinator =
        new SmsReviewCoordinator(
            application,
            gateway,
            repository,
            new SmsReviewCoordinator.Host() {
              @Override
              public boolean isFinishingOrDestroyed() {
                return false;
              }

              @Override
              public void applyLoaded(
                  int generation,
                  List<Sms> sms,
                  Map<String, String> contactNames,
                  Map<Long, String> categoryNames,
                  Map<Long, Suggestion> suggestions) {
                appliedNames.set(contactNames);
              }
            });

    coordinator.load(loaded, false);
    CountDownLatch diskDone = new CountDownLatch(1);
    AppExecutors.disk(diskDone::countDown);
    assertTrue("disk resolution timed out", diskDone.await(10L, TimeUnit.SECONDS));
    shadowOf(Looper.getMainLooper()).idle();

    assertEquals(1, resolverCalls.get());
    assertEquals(
        new LinkedHashSet<>(Arrays.asList("+15550000001", "+15550000002")),
        resolvedAddresses.get());
    assertEquals(2, appliedNames.get().size());
  }
}
