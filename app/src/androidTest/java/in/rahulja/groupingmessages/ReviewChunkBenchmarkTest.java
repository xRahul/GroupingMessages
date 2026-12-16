package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.util.Log;
import androidx.test.platform.app.InstrumentationRegistry;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.domain.Suggestion;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.training.SmsTrainer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/**
 * S1 device-budget sweep for chunked review scoring (Task 9). Measures time-to-first-chunk for
 * every chunk size in {200,100,50,25,10,5,1} over REPS repetitions (listener stops after the first
 * chunk, so each rep prices exemplar load + batch build + first-chunk scoring only) and asserts p95
 * first-chunk latency &lt;= 2000 ms ceiling (tighten/hold, never raise).
 *
 * <p>Device class: pinned API 24 leg of `.github/workflows/instrumented.yml` (x86_64,
 * action-default AVD unpinned in-repo; see docs/TD.md Phase-0 stub). This test is compile-verified
 * locally only; execution is CI/manual-checklist (Gate L never claims a device pass). If chunk=1
 * p95 exceeds the ceiling on device, escalation follows the TD8 matrix paths (recorded in the Task
 * 9 report) instead of raising the ceiling.
 */
@RunWith(JUnit4.class)
public class ReviewChunkBenchmarkTest {

  private static final String TAG = "ReviewChunkBench";
  private static final int[] CHUNK_SWEEP = {200, 100, 50, 25, 10, 5, 1};
  private static final int REPS = 20;
  private static final long FIRST_CHUNK_CEILING_MS = 2000L;
  private static final int QUEUE_SIZE = 200;

  private static final List<String> EXEMPLARS =
      Arrays.asList(
          "use 123456 to login to your account do not share this otp with anyone",
          "your one time password is 456789 valid for 10 minutes only",
          "987654 is your verification code for secure account access",
          "rs 2500 debited from account xx1234 on 12 05 available balance rs 15000",
          "your account xx9876 credited with rs 5000 on 15 06 ref no 223344",
          "rs 12000 spent on debit card ending 4321 at amazon on 03 07",
          "get flat 50 percent off on all orders today limited time offer shop now",
          "mega sale up to 70 percent discount on shoes and fashion grab the deal now",
          "exclusive offer buy one get one free only for premium members this weekend",
          "hey are you coming to the party tonight let me know soon",
          "thanks for the help yesterday really appreciate it call me when free",
          "lunch tomorrow at the usual place see you there at 1 pm");

  private Context context;
  private final List<Long> seededExemplarIds = new ArrayList<>();

  @Before
  public void setUp() {
    context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    long categoryId = CategoryDao.insert(context, "BenchBank");
    long now = System.currentTimeMillis();
    List<Map<String, String>> exemplars = new ArrayList<>();
    for (int i = 0; i < EXEMPLARS.size(); i++) {
      exemplars.add(benchSms(now + i, EXEMPLARS.get(i), categoryId));
    }
    SmsDao.storeTrainedInboxSms(context, exemplars);
    for (Map<String, String> row : SmsDao.getAll(context)) {
      if (EXEMPLARS.contains(row.get(DatabaseContract.Sms.KEY_BODY))) {
        row.put(DatabaseContract.Sms.KEY_SIMILAR_TO, row.get(DatabaseContract.Sms._ID));
        row.put(DatabaseContract.Sms.KEY_SIM_SCORE, "1.0");
        SmsDao.updateSmsData(context, row);
        seededExemplarIds.add(Long.parseLong(row.get(DatabaseContract.Sms._ID)));
      }
    }
  }

  @After
  public void tearDown() {
    if (!seededExemplarIds.isEmpty()) {
      SmsDao.deleteByIds(context, seededExemplarIds);
      seededExemplarIds.clear();
    }
  }

  private static Map<String, String> benchSms(long date, String body, long categoryId) {
    Map<String, String> sms = new HashMap<>();
    sms.put(DatabaseContract.Sms.KEY_DATE, String.valueOf(date));
    sms.put(DatabaseContract.Sms.KEY_PERSON, "0");
    sms.put(DatabaseContract.Sms.KEY_READ, "0");
    sms.put(DatabaseContract.Sms.KEY_SEEN, "0");
    sms.put(DatabaseContract.Sms.KEY_SUBJECT, "bench");
    sms.put(DatabaseContract.Sms.KEY_ADDRESS, "+15550000000");
    sms.put(DatabaseContract.Sms.KEY_BODY, body);
    sms.put(DatabaseContract.Sms.KEY_CLEANED_SMS, "");
    sms.put(DatabaseContract.Sms.KEY_VISIBILITY, "1");
    sms.put(DatabaseContract.Sms.KEY_SENDER_TYPE, "-1");
    sms.put(DatabaseContract.Sms.KEY_SIMILAR_TO, "0");
    sms.put(DatabaseContract.Sms.KEY_SIM_SCORE, "0.0");
    sms.put(DatabaseContract.Sms.KEY_CATEGORY_ID, String.valueOf(categoryId));
    return sms;
  }

  private static List<Sms> reviewQueue() {
    List<Sms> queue = new ArrayList<>();
    for (int i = 0; i < QUEUE_SIZE; i++) {
      queue.add(
          new Sms(
              100000L + i,
              1L,
              200000L + i,
              1,
              0,
              "+15550000000",
              EXEMPLARS.get(i % EXEMPLARS.size()),
              0L,
              0.0f));
    }
    return queue;
  }

  private static long p95Ms(List<Long> sortedMs) {
    int index = (int) Math.ceil(0.95 * sortedMs.size()) - 1;
    return sortedMs.get(Math.max(0, Math.min(index, sortedMs.size() - 1)));
  }

  @Test
  public void firstChunkP95WithinCeilingAcrossChunkSweep() {
    List<Sms> queue = reviewQueue();

    // Full pass sanity: every queued row is scored by the final chunk.
    Map<Long, Suggestion> union = new HashMap<>();
    SmsTrainer.suggestCategoriesChunked(
        context,
        queue,
        25,
        (chunk, last) -> {
          union.putAll(chunk);
          return true;
        });
    assertEquals(QUEUE_SIZE, union.size());

    for (int chunkSize : CHUNK_SWEEP) {
      List<Long> firstChunkMs = new ArrayList<>();
      for (int rep = 0; rep < REPS; rep++) {
        final long[] firstChunkNanos = {-1L};
        long startNanos = System.nanoTime();
        SmsTrainer.suggestCategoriesChunked(
            context,
            queue,
            chunkSize,
            (chunk, last) -> {
              firstChunkNanos[0] = System.nanoTime();
              return false; // price only time-to-first-chunk
            });
        assertTrue("first chunk must be delivered", firstChunkNanos[0] >= 0L);
        firstChunkMs.add((firstChunkNanos[0] - startNanos) / 1_000_000L);
      }
      Collections.sort(firstChunkMs);
      long p95 = p95Ms(firstChunkMs);
      Log.i(
          TAG,
          "BENCH_CHUNK size="
              + chunkSize
              + " p95Ms="
              + p95
              + " maxMs="
              + firstChunkMs.get(firstChunkMs.size() - 1)
              + " repsMs="
              + firstChunkMs);
      assertTrue(
          "chunk="
              + chunkSize
              + " p95 first-chunk "
              + p95
              + "ms exceeds ceiling "
              + FIRST_CHUNK_CEILING_MS
              + "ms",
          p95 <= FIRST_CHUNK_CEILING_MS);
    }
  }
}
