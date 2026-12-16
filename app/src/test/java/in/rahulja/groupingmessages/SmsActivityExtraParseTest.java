package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.vm.SmsListViewModel;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
  public void contactResolutionRunsOncePerDistinctAddressPerLoad() {
    List<Sms> loaded =
        Arrays.asList(
            new Sms(1L, 1L, 1000L, 1, 0, "+15550000001", "body-a", 0L),
            new Sms(2L, 1L, 2000L, 1, 0, "+15550000001", "body-b", 0L),
            new Sms(3L, 1L, 3000L, 1, 0, "+15550000002", "body-c", 0L),
            new Sms(4L, 1L, 4000L, 1, 0, null, "body-d", 0L));
    AtomicInteger resolverCalls = new AtomicInteger();
    AtomicReference<Set<String>> resolvedAddresses = new AtomicReference<>();

    Map<String, String> names =
        SmsActivity.resolveContactNames(
            loaded,
            addresses -> {
              resolverCalls.incrementAndGet();
              resolvedAddresses.set(new LinkedHashSet<>(addresses));
              Map<String, String> fake = new LinkedHashMap<>();
              for (String address : addresses) {
                fake.put(address, "name:" + address);
              }
              return fake;
            });

    assertEquals(1, resolverCalls.get());
    assertEquals(
        new LinkedHashSet<>(Arrays.asList("+15550000001", "+15550000002")),
        resolvedAddresses.get());
    assertEquals(2, names.size());
  }
}
