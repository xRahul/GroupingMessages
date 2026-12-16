package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.domain.Suggestion;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.training.SmsTrainer;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class TrainSmsChunkedTest {

  private static final long CATEGORY_ID = 2L;
  private static final String EXEMPLAR = "alpha bravo charlie delta echo foxtrot golf hotel";

  private Context ctx;

  @Before
  public void setUp() throws Exception {
    ctx = RuntimeEnvironment.getApplication();
    Field f = DatabaseHelper.class.getDeclaredField("sInstance");
    f.setAccessible(true);
    DatabaseHelper inst = (DatabaseHelper) f.get(null);
    if (inst != null) {
      inst.close();
      f.set(null, null);
    }
    AppDatabase.get(ctx);
    AppDatabase.get(ctx)
        .execSQL(
            "INSERT OR IGNORE INTO category (_id, name, color, visibility)"
                + " VALUES (2, 'Bank', '-16711936', 1)");

    Map<String, String> exemplar = smsMap(1000L, EXEMPLAR, CATEGORY_ID);
    SmsDao.storeTrainedInboxSms(ctx, Collections.singletonList(exemplar));
    for (Map<String, String> row : SmsDao.getAll(ctx)) {
      row.put(DatabaseContract.Sms.KEY_SIMILAR_TO, row.get(DatabaseContract.Sms._ID));
      row.put(DatabaseContract.Sms.KEY_SIM_SCORE, "1.0");
      SmsDao.updateSmsData(ctx, row);
    }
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

  private static List<Sms> reviewQueue(int count) {
    List<Sms> queue = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      queue.add(
          new Sms(
              9000L + i, 1L, 9000L + i, 1, 0, "+15550000000", EXEMPLAR + " variant" + i, 0L, 0.0f));
    }
    return queue;
  }

  @Test
  public void chunkedSuggestDeliversBoundedFirstChunkBeforeRemainder() {
    List<Integer> chunkSizes = new ArrayList<>();
    List<Boolean> lastFlags = new ArrayList<>();
    List<Integer> cumulativeAtCallback = new ArrayList<>();
    Map<Long, Suggestion> union = new LinkedHashMap<>();

    SmsTrainer.suggestCategoriesChunked(
        ctx,
        reviewQueue(5),
        2,
        (chunk, last) -> {
          chunkSizes.add(chunk.size());
          lastFlags.add(last);
          union.putAll(chunk);
          cumulativeAtCallback.add(union.size());
          return true;
        });

    assertEquals(Arrays.asList(2, 2, 1), chunkSizes);
    assertEquals(Arrays.asList(false, false, true), lastFlags);
    // First callback fires with only the bounded first subset scored; the
    // remainder is delivered by later callbacks, never pre-accumulated.
    assertEquals(Integer.valueOf(2), cumulativeAtCallback.get(0));
    assertEquals(5, union.size());
    for (Suggestion suggestion : union.values()) {
      assertEquals(CATEGORY_ID, suggestion.categoryId);
      assertTrue(suggestion.score > 0.0);
    }
  }

  @Test
  public void chunkedSuggestUnionMatchesUnchunkedSuggest() {
    Map<Long, Suggestion> unchunked = SmsTrainer.suggestCategories(ctx, reviewQueue(5));
    Map<Long, Suggestion> union = new LinkedHashMap<>();
    SmsTrainer.suggestCategoriesChunked(
        ctx,
        reviewQueue(5),
        2,
        (chunk, last) -> {
          union.putAll(chunk);
          return true;
        });

    assertEquals(unchunked.keySet(), union.keySet());
    for (Long id : unchunked.keySet()) {
      assertEquals(unchunked.get(id).categoryId, union.get(id).categoryId);
      assertEquals(unchunked.get(id).score, union.get(id).score, 0.0);
    }
  }

  @Test
  public void chunkedSuggestStopsWhenListenerReturnsFalse() {
    List<Integer> callbacks = new ArrayList<>();
    SmsTrainer.suggestCategoriesChunked(
        ctx,
        reviewQueue(5),
        2,
        (chunk, last) -> {
          callbacks.add(chunk.size());
          return false;
        });
    assertEquals(Collections.singletonList(2), callbacks);
  }

  @Test
  public void chunkedSuggestEmptyQueueDeliversSingleEmptyLastChunk() {
    List<Integer> chunkSizes = new ArrayList<>();
    List<Boolean> lastFlags = new ArrayList<>();
    SmsTrainer.suggestCategoriesChunked(
        ctx,
        Collections.emptyList(),
        2,
        (chunk, last) -> {
          chunkSizes.add(chunk.size());
          lastFlags.add(last);
          return true;
        });
    assertEquals(Collections.singletonList(0), chunkSizes);
    assertEquals(Collections.singletonList(true), lastFlags);
  }
}
