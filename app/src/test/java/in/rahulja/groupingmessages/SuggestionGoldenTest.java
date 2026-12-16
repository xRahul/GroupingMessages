package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
import in.rahulja.groupingmessages.classify.SmsCategorizer;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.training.SmsTrainer;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Golden characterization of SmsTrainer.suggestCategoriesChunked across all four classification
 * modes and chunk boundaries against unmodified code.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SuggestionGoldenTest {

  private static final long CATEGORY_BANK_ID = 2L;
  private static final long CATEGORY_PROMO_ID = 3L;
  private static final String ALGORITHM_KEY = "key_similarity_algorithm";

  private static final String[] MODES = {
    SmsCategorizer.MODE_BALANCED,
    SmsCategorizer.MODE_WORDS_ONLY,
    SmsCategorizer.MODE_CHARACTERS_ONLY,
    SmsCategorizer.MODE_LEGACY_LEVENSHTEIN
  };

  private static final String[] BANK_EXEMPLARS = {
    "rs 2500 debited from account xx1234 on 12 05 available balance rs 15000",
    "your account xx9876 credited with rs 5000 on 15 06 ref no 223344",
    "rs 12000 spent on debit card ending 4321 at amazon on 03 07"
  };

  private static final String[] PROMO_EXEMPLARS = {
    "get flat 50 percent off on all orders today limited time offer shop now",
    "mega sale up to 70 percent discount on shoes and fashion grab the deal now",
    "exclusive offer buy one get one free only for premium members this weekend"
  };

  private static final String[] PROBES = {
    "rs 750 debited from your account xx7712 balance is rs 9000 now",
    "credited rs 3000 to account xx4411 ref no 556677 thank you",
    "flat 40 percent off for you today hurry limited period offer",
    "sale alert extra discount on all orders grab deal now",
    "quick brown fox jumps over lazy dog near riverside",
    "lorem ipsum dolor sit amet consectetur adipiscing elit sed"
  };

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
                + " VALUES (2, 'Bank', '-16711936', 1), (3, 'Promo', '-65536', 1)");
    seedCategory(CATEGORY_BANK_ID, BANK_EXEMPLARS);
    seedCategory(CATEGORY_PROMO_ID, PROMO_EXEMPLARS);
  }

  private void seedCategory(long categoryId, String[] bodies) {
    List<Map<String, String>> rows = new ArrayList<>();
    for (int i = 0; i < bodies.length; i++) {
      Map<String, String> m = new LinkedHashMap<>();
      m.put(DatabaseContract.Sms.KEY_DATE, String.valueOf(1000L + categoryId * 100 + i));
      m.put(DatabaseContract.Sms.KEY_PERSON, "0");
      m.put(DatabaseContract.Sms.KEY_READ, "1");
      m.put(DatabaseContract.Sms.KEY_SEEN, "1");
      m.put(DatabaseContract.Sms.KEY_SUBJECT, "");
      m.put(DatabaseContract.Sms.KEY_BODY, bodies[i]);
      m.put(DatabaseContract.Sms.KEY_CLEANED_SMS, "");
      m.put(DatabaseContract.Sms.KEY_VISIBILITY, "1");
      m.put(DatabaseContract.Sms.KEY_SENDER_TYPE, "-1");
      m.put(DatabaseContract.Sms.KEY_ADDRESS, "+1555000000" + categoryId);
      m.put(DatabaseContract.Sms.KEY_SIMILAR_TO, "0");
      m.put(DatabaseContract.Sms.KEY_SIM_SCORE, "0.0");
      m.put(DatabaseContract.Sms.KEY_CATEGORY_ID, String.valueOf(categoryId));
      rows.add(m);
    }
    assertEquals(rows.size(), SmsDao.storeTrainedInboxSms(ctx, rows));
    List<Map<String, String>> stored = SmsDao.getAll(ctx);
    for (Map<String, String> storedRow : stored) {
      if (String.valueOf(categoryId).equals(storedRow.get(DatabaseContract.Sms.KEY_CATEGORY_ID))
          && !"1.0".equals(storedRow.get(DatabaseContract.Sms.KEY_SIM_SCORE))) {
        storedRow.put(DatabaseContract.Sms.KEY_SIMILAR_TO, storedRow.get(DatabaseContract.Sms._ID));
        storedRow.put(DatabaseContract.Sms.KEY_SIM_SCORE, "1.0");
        SmsDao.updateSmsData(ctx, storedRow);
      }
    }
  }

  private void setAlgorithm(String mode) {
    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(ctx);
    prefs.edit().putString(ALGORITHM_KEY, mode).commit();
  }

  private static List<Sms> probes() {
    List<Sms> list = new ArrayList<>();
    for (int i = 0; i < PROBES.length; i++) {
      list.add(new Sms(9001L + i, 1L, 9000L + i, 1, 0, "+1555999999", PROBES[i], 0L, 0.0f));
    }
    return list;
  }

  private Map<Long, SmsTrainer.Suggestion> suggestAll(String mode) {
    setAlgorithm(mode);
    Map<Long, SmsTrainer.Suggestion> result = new LinkedHashMap<>();
    SmsTrainer.suggestCategoriesChunked(
        ctx,
        probes(),
        Integer.MAX_VALUE,
        (chunk, last) -> {
          result.putAll(chunk);
          return true;
        });
    return result;
  }

  private static Map<Long, SmsTrainer.Suggestion> golden(String mode) {
    Map<Long, SmsTrainer.Suggestion> expected = new LinkedHashMap<>();
    switch (mode) {
      case SmsCategorizer.MODE_BALANCED:
        expected.put(9001L, new SmsTrainer.Suggestion(CATEGORY_BANK_ID, 0.658130497447025));
        expected.put(9002L, new SmsTrainer.Suggestion(CATEGORY_BANK_ID, 0.7656604729084928));
        expected.put(9003L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.5084075442512366));
        expected.put(9004L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.48876857542582663));
        expected.put(9005L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.07500000000000001));
        expected.put(9006L, new SmsTrainer.Suggestion(CATEGORY_BANK_ID, 0.0916030534351145));
        break;
      case SmsCategorizer.MODE_WORDS_ONLY:
        expected.put(9001L, new SmsTrainer.Suggestion(CATEGORY_BANK_ID, 0.5536742858684985));
        expected.put(9002L, new SmsTrainer.Suggestion(CATEGORY_BANK_ID, 0.6822632531668157));
        expected.put(9003L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.41986499105486));
        expected.put(9004L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.44424392200600726));
        break;
      case SmsCategorizer.MODE_CHARACTERS_ONLY:
        expected.put(9001L, new SmsTrainer.Suggestion(CATEGORY_BANK_ID, 0.8148148148148148));
        expected.put(9002L, new SmsTrainer.Suggestion(CATEGORY_BANK_ID, 0.8907563025210085));
        expected.put(9003L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.6412213740458015));
        expected.put(9004L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.5555555555555556));
        expected.put(9005L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.1875));
        expected.put(9006L, new SmsTrainer.Suggestion(CATEGORY_BANK_ID, 0.22900763358778625));
        break;
      case SmsCategorizer.MODE_LEGACY_LEVENSHTEIN:
        expected.put(9001L, new SmsTrainer.Suggestion(CATEGORY_BANK_ID, 0.7142857313156128));
        expected.put(9002L, new SmsTrainer.Suggestion(CATEGORY_BANK_ID, 0.4677419066429138));
        expected.put(9003L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.6216216087341309));
        expected.put(9004L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.6338028311729431));
        expected.put(9005L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.35135138034820557));
        expected.put(9006L, new SmsTrainer.Suggestion(CATEGORY_PROMO_ID, 0.3243243098258972));
        break;
      default:
        throw new IllegalArgumentException("unknown mode: " + mode);
    }
    return expected;
  }

  private static void assertMatchesGolden(String mode, Map<Long, SmsTrainer.Suggestion> actual) {
    Map<Long, SmsTrainer.Suggestion> expected = golden(mode);
    assertEquals(mode + " suggestion ids", expected.keySet(), actual.keySet());
    for (Map.Entry<Long, SmsTrainer.Suggestion> entry : expected.entrySet()) {
      SmsTrainer.Suggestion actualSuggestion = actual.get(entry.getKey());
      assertEquals(
          mode + " category for " + entry.getKey(),
          entry.getValue().categoryId,
          actualSuggestion.categoryId);
      assertEquals(
          mode + " score for " + entry.getKey(),
          entry.getValue().score,
          actualSuggestion.score,
          0.0);
    }
  }

  @Test
  public void balancedModeMatchesGoldenSuggestions() {
    assertMatchesGolden(SmsCategorizer.MODE_BALANCED, suggestAll(SmsCategorizer.MODE_BALANCED));
  }

  @Test
  public void wordsOnlyModeMatchesGoldenSuggestions() {
    assertMatchesGolden(SmsCategorizer.MODE_WORDS_ONLY, suggestAll(SmsCategorizer.MODE_WORDS_ONLY));
  }

  @Test
  public void charactersOnlyModeMatchesGoldenSuggestions() {
    assertMatchesGolden(
        SmsCategorizer.MODE_CHARACTERS_ONLY, suggestAll(SmsCategorizer.MODE_CHARACTERS_ONLY));
  }

  @Test
  public void legacyLevenshteinModeMatchesGoldenSuggestions() {
    assertMatchesGolden(
        SmsCategorizer.MODE_LEGACY_LEVENSHTEIN, suggestAll(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN));
  }

  @Test
  public void chunkBoundariesDeliverGoldenSuggestionsForEveryMode() {
    Set<Long> firstChunkIds = new LinkedHashSet<>(Arrays.asList(9001L, 9002L));
    Set<Long> secondChunkIds = new LinkedHashSet<>(Arrays.asList(9003L, 9004L));
    for (String mode : MODES) {
      setAlgorithm(mode);
      List<Map<Long, SmsTrainer.Suggestion>> chunks = new ArrayList<>();
      List<Boolean> lastFlags = new ArrayList<>();
      SmsTrainer.suggestCategoriesChunked(
          ctx,
          probes(),
          2,
          (chunk, last) -> {
            chunks.add(new LinkedHashMap<>(chunk));
            lastFlags.add(last);
            return true;
          });

      assertEquals(mode + " chunk count", 3, chunks.size());
      assertEquals(mode + " last flags", Arrays.asList(false, false, true), lastFlags);
      assertEquals(mode + " first chunk ids", firstChunkIds, chunks.get(0).keySet());
      assertEquals(mode + " second chunk ids", secondChunkIds, chunks.get(1).keySet());
      Set<Long> expectedLastChunkIds = new LinkedHashSet<>(golden(mode).keySet());
      expectedLastChunkIds.removeAll(firstChunkIds);
      expectedLastChunkIds.removeAll(secondChunkIds);
      assertEquals(mode + " last chunk ids", expectedLastChunkIds, chunks.get(2).keySet());

      Map<Long, SmsTrainer.Suggestion> union = new LinkedHashMap<>();
      for (Map<Long, SmsTrainer.Suggestion> chunk : chunks) {
        union.putAll(chunk);
      }
      assertMatchesGolden(mode, union);
    }
  }

  @Test
  public void nonPositiveChunkSizeScoresOneMessagePerChunkInPipelineOrder() {
    setAlgorithm(SmsCategorizer.MODE_BALANCED);
    List<Set<Long>> chunkIds = new ArrayList<>();
    List<Boolean> lastFlags = new ArrayList<>();
    SmsTrainer.suggestCategoriesChunked(
        ctx,
        probes(),
        0,
        (chunk, last) -> {
          chunkIds.add(new LinkedHashSet<>(chunk.keySet()));
          lastFlags.add(last);
          return true;
        });

    assertEquals(6, chunkIds.size());
    assertEquals(Arrays.asList(false, false, false, false, false, true), lastFlags);
    for (int i = 0; i < PROBES.length; i++) {
      assertEquals(Collections.singleton(9001L + i), chunkIds.get(i));
    }
  }
}
