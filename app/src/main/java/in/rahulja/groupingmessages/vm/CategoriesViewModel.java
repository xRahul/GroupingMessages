package in.rahulja.groupingmessages.vm;

import android.app.Application;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import in.rahulja.groupingmessages.DatabaseContract;
import in.rahulja.groupingmessages.ExternalContentBridge;
import in.rahulja.groupingmessages.R;
import in.rahulja.groupingmessages.TrainSms;
import in.rahulja.groupingmessages.db.CategoryDao;
import in.rahulja.groupingmessages.db.SmsDao;
import in.rahulja.groupingmessages.model.Category;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class CategoriesViewModel extends AndroidViewModel {

  private static final long UNKNOWN_CATEGORY_ID = 1L;
  private static final String SMS_COUNT = "sms_count";
  private static final String TAG = "GM/CategoriesVM";

  private final MutableLiveData<List<Category>> categories = new MutableLiveData<>();
  private final MutableLiveData<Map<Long, String>> unreadCountsByCategoryId =
      new MutableLiveData<>();
  private final MutableLiveData<Map<Long, String>> readCountsByCategoryId = new MutableLiveData<>();
  private final MutableLiveData<Long> newlyAddedSmsCount = new MutableLiveData<>();
  private final MutableLiveData<String> addedCategoryName = new MutableLiveData<>();
  private final MutableLiveData<String> error = new MutableLiveData<>();

  public CategoriesViewModel(@NonNull Application application) {
    super(application);
  }

  public LiveData<List<Category>> getCategories() {
    return categories;
  }

  public LiveData<Map<Long, String>> getUnreadCounts() {
    return unreadCountsByCategoryId;
  }

  public LiveData<Map<Long, String>> getReadCounts() {
    return readCountsByCategoryId;
  }

  public LiveData<Long> getNewlyAddedSmsCount() {
    return newlyAddedSmsCount;
  }

  public LiveData<String> getAddedCategoryName() {
    return addedCategoryName;
  }

  public void consumeNewlyAddedSmsCount() {
    newlyAddedSmsCount.setValue(null);
  }

  public void consumeAddedCategoryName() {
    addedCategoryName.setValue(null);
  }

  public LiveData<String> getError() {
    return error;
  }

  public void consumeError() {
    error.setValue(null);
  }

  // Single boundary: every disk failure lands here on main before completion.
  private void postError(Throwable t) {
    Log.e(TAG, "Background categories work failed", t);
    error.setValue(errorMessage(t));
  }

  private void runOnDisk(Runnable work) {
    AppExecutors.disk(work, this::postError);
  }

  private static String errorMessage(Throwable t) {
    String message = t.getMessage();
    return message != null && !message.isEmpty() ? message : t.getClass().getSimpleName();
  }

  public void syncLatestSms() {

    Application application = getApplication();
    AppExecutors.disk(
        () -> {
          // Streamed sync (I5): each inbox batch is trained against the same
          // self-trained snapshot and stored before the next window is fetched,
          // so memory stays bounded by one batch. The watermark freeze state is
          // carried across batches and persisted once, preserving the
          // whole-list contiguous-prefix watermark semantics.
          final List<Map<String, String>> selfTrained = SmsDao.getSelfTrained(application);
          final long[] watermarkMs = {SmsDao.getInboxWatermark(application)};
          final boolean[] watermarkFrozen = {false};
          final long[] numRowsAdded = {0L};
          ExternalContentBridge.fetchLatestSmsInBatches(
              application,
              batch -> {
                List<Map<String, String>> trainedBatch =
                    TrainSms.getTrainedListOfSms(application, batch, selfTrained);
                addSenderTypeToListOfSms(trainedBatch);
                SmsDao.InboxStoreResult result =
                    SmsDao.storeTrainedInboxSmsBatch(
                        application, trainedBatch, watermarkMs[0], watermarkFrozen[0]);
                watermarkMs[0] = result.watermarkMs;
                watermarkFrozen[0] = result.watermarkFrozen;
                numRowsAdded[0] += result.storedCount;
              });
          SmsDao.persistInboxWatermark(application, watermarkMs[0]);
          long numRowsAddedToSms = numRowsAdded[0];

          AppExecutors.main(() -> {
            newlyAddedSmsCount.setValue(numRowsAddedToSms);
            if (numRowsAddedToSms > 0) {
              refresh();
            }
          });
        },
        t -> {
          // Finally-equivalent completion: post count 0 on main so the spinner
          // hide site in MainActivity always runs, with error surfaced first.
          postError(t);
          newlyAddedSmsCount.setValue(0L);
        });
  }

  public static void addSenderTypeToListOfSms(List<Map<String, String>> listOfSms) {

    for (int i = 0; i < listOfSms.size(); i++) {
      Map<String, String> tempSms = listOfSms.get(i);
      String fromString = tempSms.get(DatabaseContract.Sms.KEY_ADDRESS);
      int senderType = DatabaseContract.Sms.SENDER_CONTACT;
      if ("0".equals(String.valueOf(tempSms.get(DatabaseContract.Sms.KEY_PERSON)))) {
        senderType = DatabaseContract.Sms.SENDER_COMPANY;
        if (fromString != null
            && fromString.matches(".*[0-9]{10}.*")
            && !fromString.matches(".*[a-zA-Z]+.*")) {
          senderType = DatabaseContract.Sms.SENDER_NUMBER;
        }
      }

      tempSms.put(DatabaseContract.Sms.KEY_SENDER_TYPE, String.valueOf(senderType));

      listOfSms.set(i, tempSms);
    }
  }

  public void refresh() {

    Application application = getApplication();
    runOnDisk(() -> loadCategoriesAndPostOnMain(application));
  }

  // Disk-thread load, main-thread post; callable inside a larger disk task
  // so that task's callback snapshots its own effect before later queued
  // disk work (e.g. an import) replaces the database.
  private void loadCategoriesAndPostOnMain(Application application) {
    List<Category> loadedCategories = loadVisibleCategories(application);
    Map<Long, String> unreadCounts = zeroedCountsFor(loadedCategories);
    Map<Long, String> readCounts = zeroedCountsFor(loadedCategories);
    joinSmsCountsInto(application, unreadCounts, readCounts);

    AppExecutors.main(() -> {
      unreadCountsByCategoryId.setValue(unreadCounts);
      readCountsByCategoryId.setValue(readCounts);
      categories.setValue(loadedCategories);
    });
  }

  public void addCategory(String name, int color) {

    Application application = getApplication();
    runOnDisk(() -> {
      Map<String, String> newCategory = new HashMap<>();

      newCategory.put(DatabaseContract.Category.KEY_NAME, name);
      newCategory.put(DatabaseContract.Category.KEY_VISIBILITY, String.valueOf(1));
      newCategory.put(DatabaseContract.Category.KEY_COLOR, String.valueOf(color));

      Boolean categoryAdded = CategoryDao.addCategory(application, newCategory);

      AppExecutors.main(() -> {
        if (Boolean.TRUE.equals(categoryAdded)) {
          addedCategoryName.setValue(name);
        } else {
          // Insert returned -1 without throwing; surface it on the existing
          // error channel instead of silently dropping the category.
          error.setValue(application.getString(R.string.failed_to_add_category, name));
        }
        refresh();
      });
    });
  }

  public void deleteCategory(long categoryId) {

    if (categoryId == UNKNOWN_CATEGORY_ID) {
      return;
    }

    Application application = getApplication();
    runOnDisk(() -> {
      // CategoryDao fetches its DB handle inside this disk task and runs
      // reassign+hide as one transaction; the list snapshot below is taken
      // in the same task, never from a handle captured before queueing.
      CategoryDao.deleteCategory(application, categoryId);
      loadCategoriesAndPostOnMain(application);
    });
  }

  private static List<Category> loadVisibleCategories(Application application) {

    List<Category> loadedCategories = new ArrayList<>();

    for (Map<String, String> categoryMap : CategoryDao.getAllVisibleCategories(application)) {
      loadedCategories.add(
          new Category(
              Long.parseLong(categoryMap.get(DatabaseContract.Category._ID)),
              categoryMap.get(DatabaseContract.Category.KEY_NAME),
              Integer.parseInt(categoryMap.get(DatabaseContract.Category.KEY_COLOR))));
    }
    return loadedCategories;
  }

  private static Map<Long, String> zeroedCountsFor(List<Category> loadedCategories) {

    Map<Long, String> counts = new HashMap<>();
    for (Category category : loadedCategories) {
      counts.put(category.getId(), "0");
    }
    return counts;
  }

  private static void joinSmsCountsInto(
      Application application, Map<Long, String> unreadCounts, Map<Long, String> readCounts) {

    List<Map<String, String>> categoryIdsWithSmsCount =
        SmsDao.getCategoryIdsWithSmsCount(application);

    for (Map<String, String> countRow : categoryIdsWithSmsCount) {
      long categoryId = Long.parseLong(countRow.get(DatabaseContract.Sms.KEY_CATEGORY_ID));
      String count = countRow.get(SMS_COUNT);

      if (Integer.parseInt(countRow.get(DatabaseContract.Sms.KEY_READ)) == 1) {
        readCounts.put(categoryId, count);
      } else {
        unreadCounts.put(categoryId, count);
      }
    }
  }
}
