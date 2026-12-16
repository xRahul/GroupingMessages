package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import androidx.fragment.app.FragmentActivity;
import androidx.preference.PreferenceManager;
import in.rahulja.groupingmessages.classify.SmsCategorizer;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.training.SmsTrainer;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class TrainSmsThresholdTest {

  private static final long CATEGORY_ID = 2L;
  private static final String EXEMPLAR = "alpha bravo charlie delta echo foxtrot golf hotel";
  private static final String UNRELATED = "zebra xylophone quiver jigsaw puzzle vortex";

  private Context ctx;
  private SharedPreferences prefs;

  private static String keyForMode(String mode) {
    return SmsTrainer.thresholdKeyForMode(mode);
  }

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

    prefs = PreferenceManager.getDefaultSharedPreferences(ctx);
    SharedPreferences.Editor editor = prefs.edit();
    editor.remove("key_similarity_algorithm");
    editor.remove(SmsTrainer.LEGACY_THRESHOLD_KEY);
    for (String mode :
        new String[] {
          SmsCategorizer.MODE_BALANCED, SmsCategorizer.MODE_WORDS_ONLY,
          SmsCategorizer.MODE_CHARACTERS_ONLY, SmsCategorizer.MODE_LEGACY_LEVENSHTEIN
        }) {
      editor.remove(keyForMode(mode));
    }
    editor.commit();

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

  private String trainedCategoryOf(String body) {
    return SmsTrainer.getTrainedListOfSms(
            ctx, Collections.singletonList(smsMap(9000L, body, 1L)), SmsDao.getSelfTrained(ctx))
        .get(0)
        .get(DatabaseContract.Sms.KEY_CATEGORY_ID);
  }

  private void setAlgorithm(String mode) {
    prefs.edit().putString("key_similarity_algorithm", mode).commit();
  }

  @Test
  public void switchToLegacyUsesLegacyStoredThresholdNotBalancedStored() {
    setAlgorithm(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN);
    prefs
        .edit()
        .putInt(keyForMode(SmsCategorizer.MODE_BALANCED), 0)
        .putInt(keyForMode(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN), 101)
        .commit();
    // Identical text scores 1.0: only a >100 threshold keeps it Unknown.
    assertEquals("1", trainedCategoryOf(EXEMPLAR));
  }

  @Test
  public void switchToBalancedUsesBalancedStoredThresholdNotLegacyStored() {
    setAlgorithm(SmsCategorizer.MODE_BALANCED);
    prefs
        .edit()
        .putInt(keyForMode(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN), 0)
        .putInt(keyForMode(SmsCategorizer.MODE_BALANCED), 101)
        .commit();
    assertEquals("1", trainedCategoryOf(EXEMPLAR));
  }

  @Test
  public void unsetTargetModeUsesItsOwnDefaultNotOtherModeStoredValue() {
    setAlgorithm(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN);
    prefs.edit().putInt(keyForMode(SmsCategorizer.MODE_BALANCED), 0).commit();
    assertEquals(
        SmsCategorizer.defaultThresholdPercent(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN),
        SmsTrainer.thresholdPercentForMode(prefs, SmsCategorizer.MODE_LEGACY_LEVENSHTEIN));
    // Unrelated text scores above 0 but below the legacy default, so it is
    // assigned only if the balanced stored value leaks into legacy mode.
    assertEquals("1", trainedCategoryOf(UNRELATED));
  }

  @Test
  public void legacySingleValueMigratesToLegacyModeKeyOnly() {
    prefs.edit().putInt(SmsTrainer.LEGACY_THRESHOLD_KEY, 101).commit();

    setAlgorithm(SmsCategorizer.MODE_BALANCED);
    assertEquals("2", trainedCategoryOf(EXEMPLAR));
    assertFalse(prefs.contains(keyForMode(SmsCategorizer.MODE_BALANCED)));
    assertFalse(prefs.contains(keyForMode(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN)));

    setAlgorithm(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN);
    assertEquals("1", trainedCategoryOf(EXEMPLAR));
    assertEquals(101, prefs.getInt(keyForMode(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN), -1));
    assertFalse(prefs.contains(SmsTrainer.LEGACY_THRESHOLD_KEY));
  }

  // Settings-first upgrade order: SettingsActivity dispatches XML defaults
  // (setDefaultValues) and inflating SettingsFragment dispatches SeekBar
  // defaults, both before any training read. The seeded legacy value must
  // survive that dispatch instead of being orphaned under a persisted 80.
  @Test
  public void settingsFirstDefaultsDispatchDoesNotOrphanLegacyValue() {
    prefs.edit().putInt(SmsTrainer.LEGACY_THRESHOLD_KEY, 37).commit();

    // Entry invoked as Settings does (SettingsActivity before
    // setDefaultValues, SettingsFragment before inflating preferences).
    SmsTrainer.migrateLegacyThreshold(prefs);
    PreferenceManager.setDefaultValues(ctx, R.xml.preferences, false);
    ActivityController<FragmentActivity> controller =
        Robolectric.buildActivity(FragmentActivity.class).create();
    controller
        .get()
        .getSupportFragmentManager()
        .beginTransaction()
        .add(new SettingsFragment(), "s")
        .commitNow();

    assertEquals(
        37, SmsTrainer.thresholdPercentForMode(prefs, SmsCategorizer.MODE_LEGACY_LEVENSHTEIN));
    assertEquals(37, prefs.getInt(keyForMode(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN), -1));
    assertEquals(
        SmsCategorizer.defaultThresholdPercent(SmsCategorizer.MODE_BALANCED),
        SmsTrainer.thresholdPercentForMode(prefs, SmsCategorizer.MODE_BALANCED));
  }

  @Test
  public void settingsActivityMigratesLegacyValueBeforeDefaultsDispatch() {
    prefs.edit().putInt(SmsTrainer.LEGACY_THRESHOLD_KEY, 37).commit();

    Robolectric.buildActivity(SettingsActivity.class).create().start().resume();
    shadowOf(Looper.getMainLooper()).idle();

    assertEquals(37, prefs.getInt(keyForMode(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN), -1));
    assertFalse(prefs.contains(SmsTrainer.LEGACY_THRESHOLD_KEY));
    assertEquals(
        SmsCategorizer.defaultThresholdPercent(SmsCategorizer.MODE_BALANCED),
        SmsTrainer.thresholdPercentForMode(prefs, SmsCategorizer.MODE_BALANCED));
  }
}
