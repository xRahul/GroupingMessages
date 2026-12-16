package in.rahulja.groupingmessages.training;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.util.Log;
import androidx.preference.PreferenceManager;
import in.rahulja.groupingmessages.R;
import in.rahulja.groupingmessages.classify.SmsCategorizer;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.model.Sms;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@SuppressWarnings("WeakerAccess")
public class SmsTrainer {

  private static final String CLEAN_SMS = DatabaseContract.Sms.KEY_CLEANED_SMS;
  private static final String ALGORITHM_KEY = "key_similarity_algorithm";
  public static final String LEGACY_THRESHOLD_KEY = "key_similarity_score";
  private static final Set<String> DEFAULT_STOP_WORDS =
      new HashSet<>(
          Arrays.asList(
              "without",
              "see",
              "unless",
              "due",
              "also",
              "must",
              "might",
              "like",
              "will",
              "may",
              "can",
              "much",
              "every",
              "the",
              "in",
              "other",
              "this",
              "the",
              "many",
              "any",
              "an",
              "or",
              "for",
              "in",
              "an",
              "is",
              "a",
              "about",
              "above",
              "after",
              "again",
              "against",
              "all",
              "am",
              "an",
              "and",
              "any",
              "are",
              "arent",
              "as",
              "at",
              "be",
              "because",
              "been",
              "before",
              "being",
              "below",
              "between",
              "both",
              "but",
              "by",
              "cant",
              "cannot",
              "could",
              "couldnt",
              "did",
              "didnt",
              "do",
              "does",
              "doesnt",
              "doing",
              "dont",
              "down",
              "during",
              "each",
              "few",
              "for",
              "from",
              "further",
              "had",
              "hadnt",
              "has",
              "hasnt",
              "have",
              "havent",
              "having",
              "he",
              "hed",
              "hell",
              "hes",
              "her",
              "here",
              "heres",
              "hers",
              "herself",
              "him",
              "himself",
              "his",
              "how",
              "hows",
              "id",
              "ill",
              "im",
              "ive",
              "if",
              "in",
              "into",
              "is",
              "isnt",
              "it",
              "its",
              "its",
              "itself",
              "lets",
              "me",
              "more",
              "most",
              "mustnt",
              "my",
              "myself",
              "no",
              "nor",
              "not",
              "of",
              "off",
              "on",
              "once",
              "only",
              "ought",
              "our",
              "ours",
              "ourselves",
              "out",
              "over",
              "own",
              "same",
              "shant",
              "she",
              "shed",
              "shell",
              "shes",
              "should",
              "shouldnt",
              "so",
              "some",
              "such",
              "than",
              "that",
              "thats",
              "their",
              "theirs",
              "them",
              "themselves",
              "then",
              "there",
              "theres",
              "these",
              "they",
              "theyd",
              "theyll",
              "theyre",
              "theyve",
              "this",
              "those",
              "through",
              "to",
              "too",
              "under",
              "until",
              "up",
              "very",
              "was",
              "wasnt",
              "we",
              "wed",
              "well",
              "were",
              "weve",
              "were",
              "werent",
              "what",
              "whats",
              "when",
              "whens",
              "where",
              "wheres",
              "which",
              "while",
              "who",
              "whos",
              "whom",
              "why",
              "whys",
              "with",
              "wont",
              "would",
              "wouldnt",
              "you",
              "youd",
              "youll",
              "youre",
              "youve",
              "your",
              "yours",
              "yourself",
              "yourselves"));

  private static volatile Set<String> cachedStopWords = null;

  private SmsTrainer() {
    // empty constructor
  }

  private static Set<String> getStopWords(Context context) {
    if (cachedStopWords != null) {
      return cachedStopWords;
    }
    Set<String> words = DEFAULT_STOP_WORDS;
    try (InputStream is = context.getResources().openRawResource(R.raw.stopwords);
        BufferedReader reader = new BufferedReader(new InputStreamReader(is))) {
      Set<String> loaded = new HashSet<>();
      String line;
      while ((line = reader.readLine()) != null) {
        line = line.trim();
        if (!line.isEmpty()) {
          loaded.add(line);
        }
      }
      if (!loaded.isEmpty()) {
        words = loaded;
      }
    } catch (Resources.NotFoundException e) {
      // Resource not found, use defaults
    } catch (IOException e) {
      Log.w("GM/SmsTrainer", "Failed to load stopwords resource", e);
    }
    cachedStopWords = words;
    return words;
  }

  public static String thresholdKeyForMode(String mode) {
    return LEGACY_THRESHOLD_KEY + "_" + mode;
  }

  // Per-mode loads never borrow another mode's stored value; the pre-modes
  // single threshold was legacy-semantics, so it migrates to the legacy key
  // only and is then removed. Settings runs this before XML defaults are
  // dispatched (they would otherwise persist the legacy default and orphan
  // the single value); the lazy legacy read below keeps it as backup.
  public static void migrateLegacyThreshold(SharedPreferences prefs) {
    String legacyKey = thresholdKeyForMode(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN);
    if (!prefs.contains(legacyKey) && prefs.contains(LEGACY_THRESHOLD_KEY)) {
      int legacyValue =
          prefs.getInt(
              LEGACY_THRESHOLD_KEY,
              SmsCategorizer.defaultThresholdPercent(SmsCategorizer.MODE_LEGACY_LEVENSHTEIN));
      prefs.edit().putInt(legacyKey, legacyValue).remove(LEGACY_THRESHOLD_KEY).apply();
    }
  }

  public static int thresholdPercentForMode(SharedPreferences prefs, String mode) {
    if (SmsCategorizer.MODE_LEGACY_LEVENSHTEIN.equals(mode)) {
      migrateLegacyThreshold(prefs);
    }
    return prefs.getInt(thresholdKeyForMode(mode), SmsCategorizer.defaultThresholdPercent(mode));
  }

  /** Best category suggestion for an unclassified message. */
  public static final class Suggestion {
    public final long categoryId;
    public final double score;

    public Suggestion(long categoryId, double score) {
      this.categoryId = categoryId;
      this.score = score;
    }
  }

  /** Receives bounded scoring chunks; return false to stop scoring further chunks. */
  public interface ChunkListener {
    boolean onChunk(Map<Long, Suggestion> chunkSuggestions, boolean lastChunk);
  }

  /**
   * Scores messages against the trained exemplars without applying the threshold. Used by the
   * review queue to show the best candidate even when the classifier would fall back to Unknown.
   */
  public static Map<Long, Suggestion> suggestCategories(Context context, List<Sms> smsList) {
    Map<Long, Suggestion> suggestions = new HashMap<>();
    suggestCategoriesChunked(
        context,
        smsList,
        Integer.MAX_VALUE,
        (chunk, last) -> {
          suggestions.putAll(chunk);
          return true;
        });
    return suggestions;
  }

  /**
   * Chunked variant of {@link #suggestCategories} (scoring unchanged): the listener is invoked on
   * the calling thread once per chunk of at most chunkSize messages (chunkSize &lt;= 0 treated as
   * 1), so a bounded subset is scored/renderable before the remainder runs. Nothing-to-score cases
   * deliver one empty chunk with lastChunk=true. Returning false stops scoring further chunks
   * (stale-load abort).
   */
  public static void suggestCategoriesChunked(
      Context context, List<Sms> smsList, int chunkSize, ChunkListener listener) {
    if (listener == null) {
      return;
    }
    int size = Math.max(1, chunkSize);
    if (smsList == null || smsList.isEmpty()) {
      listener.onChunk(new HashMap<>(), true);
      return;
    }

    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
    String mode = SmsCategorizer.resolveMode(prefs.getString(ALGORITHM_KEY, null));
    Set<String> stopWords = getStopWords(context);

    List<Map<String, String>> exemplars = cleanListOfSms(SmsDao.getSelfTrained(context), stopWords);
    if (exemplars.isEmpty()) {
      listener.onChunk(new HashMap<>(), true);
      return;
    }

    SmsCategorizer.Batch batch =
        SmsCategorizer.Batch.build(cleanedTextsOf(exemplars), new ArrayList<>(stopWords), mode);

    for (int start = 0; start < smsList.size(); ) {
      int end = (int) Math.min((long) start + size, (long) smsList.size());
      Map<Long, Suggestion> chunk = new HashMap<>();
      for (int i = start; i < end; i++) {
        Sms sms = smsList.get(i);
        double[] scores =
            batch.scores(cleanString(sms.getAddress() + " " + sms.getBody(), stopWords));
        int bestIndex = -1;
        double bestScore = -1.0;
        for (int j = 0; j < scores.length; j++) {
          if (scores[j] > bestScore) {
            bestIndex = j;
            bestScore = scores[j];
          }
        }
        if (bestIndex >= 0 && bestScore > 0.0) {
          String categoryId = exemplars.get(bestIndex).get(DatabaseContract.Sms.KEY_CATEGORY_ID);
          chunk.put(sms.getId(), new Suggestion(Long.parseLong(categoryId), bestScore));
        }
      }
      if (!listener.onChunk(chunk, end >= smsList.size())) {
        return;
      }
      start = end;
    }
  }

  public static List<Map<String, String>> getTrainedListOfSms(
      Context context,
      List<Map<String, String>> smsListToTrain,
      List<Map<String, String>> smsListToTrainAgainst) {

    List<Map<String, String>> trainedLatestSmsList = new ArrayList<>();

    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
    String mode = SmsCategorizer.resolveMode(prefs.getString(ALGORITHM_KEY, null));
    double limitSimScore = thresholdPercentForMode(prefs, mode) / (double) 100;
    Set<String> stopWords = getStopWords(context);

    List<Map<String, String>> cleanedSmsListToTrain = cleanListOfSms(smsListToTrain, stopWords);
    List<Map<String, String>> cleanedSmsListToTrainAgainst =
        cleanListOfSms(smsListToTrainAgainst, stopWords);

    List<String> exemplarTexts = cleanedTextsOf(cleanedSmsListToTrainAgainst);
    SmsCategorizer.Batch batch =
        SmsCategorizer.Batch.build(exemplarTexts, new ArrayList<>(stopWords), mode);

    for (Map<String, String> toSmsTrainerMap : cleanedSmsListToTrain) {

      toSmsTrainerMap.put(DatabaseContract.Sms.KEY_SIM_SCORE, String.valueOf(0.0));
      toSmsTrainerMap.put(DatabaseContract.Sms.KEY_CATEGORY_ID, String.valueOf(1));
      toSmsTrainerMap.put(DatabaseContract.Sms.KEY_VISIBILITY, String.valueOf(1));
      toSmsTrainerMap.put(DatabaseContract.Sms.KEY_SIMILAR_TO, String.valueOf(0));
      toSmsTrainerMap.put(DatabaseContract.Sms.KEY_SENDER_TYPE, String.valueOf(-1));

      // tie-break: first exemplar in pipeline order wins equal scores
      int bestExemplarIndex = -1;
      double highestSimScore = -1.0;
      double[] scores = batch.scores(toSmsTrainerMap.get(CLEAN_SMS));
      for (int i = 0; i < scores.length; i++) {
        double tempSimScore = scores[i];
        if (tempSimScore >= limitSimScore && tempSimScore > highestSimScore) {
          Log.d(
              "GM/SimNewSms",
              String.format(
                  "%s %s %s smsDate=%s exemplarId=%s",
                  String.valueOf(tempSimScore),
                  String.valueOf(limitSimScore),
                  String.valueOf(highestSimScore),
                  toSmsTrainerMap.get(DatabaseContract.Sms.KEY_DATE),
                  cleanedSmsListToTrainAgainst.get(i).get(DatabaseContract.Sms._ID)));
          bestExemplarIndex = i;
          highestSimScore = tempSimScore;
        }
      }

      if (bestExemplarIndex != -1) {
        Map<String, String> exemplarMap = cleanedSmsListToTrainAgainst.get(bestExemplarIndex);
        toSmsTrainerMap.put(DatabaseContract.Sms.KEY_SIM_SCORE, String.valueOf(highestSimScore));
        toSmsTrainerMap.put(
            DatabaseContract.Sms.KEY_CATEGORY_ID,
            exemplarMap.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
        toSmsTrainerMap.put(
            DatabaseContract.Sms.KEY_SIMILAR_TO, exemplarMap.get(DatabaseContract.Sms._ID));
      }

      trainedLatestSmsList.add(toSmsTrainerMap);
    }

    Log.i("GM/getTrainedListOfSms", "Trained Latest SMS count: " + trainedLatestSmsList.size());
    return trainedLatestSmsList;
  }

  private static List<Map<String, String>> cleanListOfSms(
      List<Map<String, String>> smsList, Set<String> stopWords) {

    List<Map<String, String>> cleanedSmsList = new ArrayList<>();

    for (Map<String, String> smsMap : smsList) {
      cleanedSmsList.add(cleanSmsMap(smsMap, stopWords));
    }

    return cleanedSmsList;
  }

  private static Map<String, String> cleanSmsMap(Map<String, String> sms, Set<String> stopWords) {

    if (sms.get(CLEAN_SMS) == null
        || (sms.get(CLEAN_SMS) != null && sms.get(CLEAN_SMS).isEmpty())) {
      sms.put(
          CLEAN_SMS,
          cleanString(
              sms.get(DatabaseContract.Sms.KEY_ADDRESS)
                  + " "
                  + sms.get(DatabaseContract.Sms.KEY_BODY),
              stopWords));
    }

    return sms;
  }

  /**
   * Cleans the SMS string by removing punctuation, converting digits to '1', and filtering stop
   * words. Optimized to use single-pass character iteration to avoid Regex overhead and reduce
   * garbage collection.
   */
  private static String cleanString(String s, Set<String> stopWords) {
    if (s == null || s.isEmpty()) {
      return "";
    }

    StringBuilder sb = new StringBuilder(s.length());
    StringBuilder currentWord = new StringBuilder();

    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);

      if (Character.isDigit(c)) {
        currentWord.append('1');
      } else if (isPunctuation(c) || Character.isWhitespace(c)) {
        if (currentWord.length() > 0) {
          String word = currentWord.toString();
          if (!stopWords.contains(word)) {
            sb.append(" ").append(word);
          }
          currentWord.setLength(0);
        }
      } else {
        currentWord.append(Character.toLowerCase(c));
      }
    }

    if (currentWord.length() > 0) {
      String word = currentWord.toString();
      if (!stopWords.contains(word)) {
        sb.append(" ").append(word);
      }
    }

    return sb.toString();
  }

  private static boolean isPunctuation(char c) {
    int type = Character.getType(c);
    return type == Character.START_PUNCTUATION
        || type == Character.END_PUNCTUATION
        || type == Character.OTHER_PUNCTUATION
        || type == Character.CONNECTOR_PUNCTUATION
        || type == Character.DASH_PUNCTUATION
        || type == Character.INITIAL_QUOTE_PUNCTUATION
        || type == Character.FINAL_QUOTE_PUNCTUATION;
  }

  public static List<Map<String, String>> retrainExistingSms(
      Context context, Map<String, String> trainedSms) {

    List<Map<String, String>> allSms = SmsDao.getAll(context);
    List<Map<String, String>> reTrainedSmsList = new ArrayList<>();

    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
    String mode = SmsCategorizer.resolveMode(prefs.getString(ALGORITHM_KEY, null));
    double limitSimScore = thresholdPercentForMode(prefs, mode) / (double) 100;
    Set<String> stopWords = getStopWords(context);

    List<Map<String, String>> cleanedAllSms = cleanListOfSms(allSms, stopWords);
    List<Map<String, String>> cleanedExemplars =
        cleanListOfSms(SmsDao.getSelfTrained(context), stopWords);
    Map<String, String> cleanedTrainedSms = cleanSmsMap(trainedSms, stopWords);

    List<String> candidateTexts = cleanedTextsOf(cleanedAllSms);
    List<String> corpusTexts = cleanedTextsOf(cleanedExemplars);
    // Keep IDF on the exemplar corpus so first-pass and retrain scores agree.
    SmsCategorizer.Batch batch =
        SmsCategorizer.Batch.build(corpusTexts, candidateTexts, new ArrayList<>(stopWords), mode);
    double[] scores = batch.scores(cleanedTrainedSms.get(CLEAN_SMS));

    for (int i = 0; i < cleanedAllSms.size(); i++) {

      Map<String, String> toSmsTrainerMap = cleanedAllSms.get(i);
      if (String.valueOf(toSmsTrainerMap.get(DatabaseContract.Sms._ID))
          .equals(String.valueOf(cleanedTrainedSms.get(DatabaseContract.Sms._ID)))) {
        // a message must not become its own exemplar
        continue;
      }

      double highestSimScore =
          Double.parseDouble(toSmsTrainerMap.get(DatabaseContract.Sms.KEY_SIM_SCORE));

      double tempSimScore = scores[i];

      if (tempSimScore >= limitSimScore && tempSimScore >= highestSimScore) {
        toSmsTrainerMap.put(DatabaseContract.Sms.KEY_SIM_SCORE, String.valueOf(tempSimScore));
        toSmsTrainerMap.put(
            DatabaseContract.Sms.KEY_CATEGORY_ID,
            cleanedTrainedSms.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
        toSmsTrainerMap.put(
            DatabaseContract.Sms.KEY_SIMILAR_TO, cleanedTrainedSms.get(DatabaseContract.Sms._ID));
        reTrainedSmsList.add(toSmsTrainerMap);
      }
    }

    return reTrainedSmsList;
  }

  private static List<String> cleanedTextsOf(List<Map<String, String>> smsList) {
    List<String> texts = new ArrayList<>(smsList.size());
    for (Map<String, String> smsMap : smsList) {
      texts.add(smsMap.get(CLEAN_SMS));
    }
    return texts;
  }
}
