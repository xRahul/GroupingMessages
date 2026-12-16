package in.rahulja.groupingmessages.vm;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.SavedStateHandle;
import in.rahulja.groupingmessages.data.repository.SmsRepository;
import in.rahulja.groupingmessages.data.repository.SmsRepositoryImpl;
import in.rahulja.groupingmessages.model.Sms;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SmsListViewModel extends AndroidViewModel {

  public static final long ALL_CATEGORIES = -1L;

  /** Durable-undo window for a single swipe delete; matches the old pending-removal timeout. */
  public static final long UNDO_WINDOW_MS = 3000L;

  public static final String KEY_SELECTED_IDS = "selected_ids";
  public static final String KEY_QUERY = "query";
  public static final String KEY_SCROLL_POSITION = "scroll_position";
  public static final String KEY_SCROLL_OFFSET = "scroll_offset";
  public static final String KEY_REVIEW_MODE = "review_mode";
  public static final String KEY_UNDO_SNAPSHOT = "undo_snapshot";
  public static final String KEY_UNDO_CATEGORY_ID = "undo_category_id";
  public static final String KEY_UNDO_CREATED_ELAPSED_MS = "undo_created_elapsed_ms";
  public static final String KEY_UNDO_DEADLINE_ELAPSED_MS = "undo_deadline_elapsed_ms";
  public static final String KEY_UNDO_DEADLINE_WALL_MS = "undo_deadline_wall_ms";

  private static final String TAG = "GM/SmsListVM";
  private static final int NO_SCROLL_POSITION = -1;

  private final MutableLiveData<List<Sms>> smsList = new MutableLiveData<>();
  private final MutableLiveData<String> error = new MutableLiveData<>();
  private final MutableLiveData<List<Map<String, String>>> pendingUndo = new MutableLiveData<>();
  private final MutableLiveData<Integer> lastRestoreCount = new MutableLiveData<>();
  private final SavedStateHandle savedStateHandle;
  private final SmsRepository repository;
  private final Handler purgeHandler = new Handler(Looper.getMainLooper());
  private final Object undoLock = new Object();
  private final Runnable purgeWakeup = this::commitPendingUndoIfExpired;

  public SmsListViewModel(@NonNull Application application) {
    this(application, new SavedStateHandle(), new SmsRepositoryImpl());
  }

  public SmsListViewModel(@NonNull Application application, @NonNull SmsRepository repository) {
    this(application, new SavedStateHandle(), repository);
  }

  public SmsListViewModel(
      @NonNull Application application, @NonNull SavedStateHandle savedStateHandle) {
    this(application, savedStateHandle, new SmsRepositoryImpl());
  }

  public SmsListViewModel(
      @NonNull Application application,
      @NonNull SavedStateHandle savedStateHandle,
      @NonNull SmsRepository repository) {
    super(application);
    this.savedStateHandle = savedStateHandle;
    this.repository = repository;
    // Single purge actor on init: an expired (or reboot-invalidated) snapshot
    // is discarded here; a still-live one is re-posted so the recreated UI
    // re-offers undo (rebind reapplying the persisted deadline, not a Handler).
    runOnDisk(() -> sweepExpiredUndoOnDisk(true));
  }

  public LiveData<List<Sms>> getSms(long categoryId) {
    return smsList;
  }

  public LiveData<String> getError() {
    return error;
  }

  public void consumeError() {
    error.setValue(null);
  }

  /** Live snapshot while undo is offered; null once restored, purged or committed. */
  public LiveData<List<Map<String, String>>> getPendingUndo() {
    return pendingUndo;
  }

  /** Actual inserted/visibility-restored count of the latest undo restore. */
  public LiveData<Integer> getLastRestoreCount() {
    return lastRestoreCount;
  }

  // Single boundary: every delete/undo disk failure lands here on main.
  private void postError(Throwable t) {
    Log.e(TAG, "Background sms-list work failed", t);
    String message = t.getMessage();
    error.setValue(message != null && !message.isEmpty() ? message : t.getClass().getSimpleName());
  }

  private void runOnDisk(Runnable work) {
    AppExecutors.disk(work, this::postError);
  }

  // ---- saved UI state (selection/query/scroll/mode) ----

  public void setSavedSelectedIds(Collection<Long> ids) {
    savedStateHandle.set(
        KEY_SELECTED_IDS, ids == null ? new ArrayList<Long>() : new ArrayList<>(ids));
  }

  @SuppressWarnings("unchecked")
  public List<Long> getSavedSelectedIds() {
    Object value = savedStateHandle.get(KEY_SELECTED_IDS);
    return value instanceof List ? new ArrayList<>((List<Long>) value) : null;
  }

  public void setSavedQuery(String query) {
    savedStateHandle.set(KEY_QUERY, query);
  }

  public String getSavedQuery() {
    return savedStateHandle.get(KEY_QUERY);
  }

  public void setSavedScrollPosition(int position) {
    savedStateHandle.set(KEY_SCROLL_POSITION, position);
  }

  public int getSavedScrollPosition() {
    Integer value = savedStateHandle.get(KEY_SCROLL_POSITION);
    return value != null ? value : NO_SCROLL_POSITION;
  }

  public void setSavedScrollOffset(int offset) {
    savedStateHandle.set(KEY_SCROLL_OFFSET, offset);
  }

  public int getSavedScrollOffset() {
    Integer value = savedStateHandle.get(KEY_SCROLL_OFFSET);
    return value != null ? value : 0;
  }

  public void setSavedReviewMode(boolean reviewMode) {
    savedStateHandle.set(KEY_REVIEW_MODE, reviewMode);
  }

  public Boolean getSavedReviewMode() {
    return savedStateHandle.get(KEY_REVIEW_MODE);
  }

  // ---- durable single-swipe undo ----

  /**
   * Elapsed-realtime expiry decision (normative clock). The wall clock is display-only and never
   * consulted, so disagreement resolves in favour of elapsed time. {@code now < created} means the
   * monotonic clock was reset (reboot): the stored absolute deadline belongs to a previous boot
   * epoch and the deletion stands.
   */
  public static boolean isUndoExpired(
      long createdElapsedMs, long deadlineElapsedMs, long nowElapsedMs) {
    if (nowElapsedMs < createdElapsedMs) {
      return true;
    }
    return nowElapsedMs >= deadlineElapsedMs;
  }

  /** Milliseconds of undo window left at {@code nowElapsedMs}; 0 once expired. */
  public static long remainingUndoMs(
      long createdElapsedMs, long deadlineElapsedMs, long nowElapsedMs) {
    if (isUndoExpired(createdElapsedMs, deadlineElapsedMs, nowElapsedMs)) {
      return 0L;
    }
    return deadlineElapsedMs - nowElapsedMs;
  }

  /** Remaining undo window for the stored snapshot; 0 when absent or expired. */
  public long pendingUndoRemainingMs() {
    synchronized (undoLock) {
      if (snapshotValue() == null) {
        return 0L;
      }
      return remainingUndoMs(
          longValue(KEY_UNDO_CREATED_ELAPSED_MS, 0L),
          longValue(KEY_UNDO_DEADLINE_ELAPSED_MS, 0L),
          SystemClock.elapsedRealtime());
    }
  }

  public boolean hasLiveUndo() {
    synchronized (undoLock) {
      return readLiveUndoLocked(SystemClock.elapsedRealtime()) != null;
    }
  }

  public long getPendingUndoDeadlineElapsedMs() {
    Long value = savedStateHandle.get(KEY_UNDO_DEADLINE_ELAPSED_MS);
    return value != null ? value : -1L;
  }

  /** Wall-clock deadline kept for display only; elapsedRealtime governs expiry. */
  public long getPendingUndoDeadlineWallMs() {
    Long value = savedStateHandle.get(KEY_UNDO_DEADLINE_WALL_MS);
    return value != null ? value : -1L;
  }

  public void refresh(long categoryId) {
    Application application = getApplication();
    runOnDisk(() -> refreshList(application, categoryId));
  }

  public interface DeleteCallback {
    void onDeleted(List<Map<String, String>> snapshot);
  }

  public void deleteSms(List<Long> ids, long categoryId) {
    deleteSms(ids, categoryId, null);
  }

  public void deleteSms(List<Long> ids, long categoryId, DeleteCallback callback) {
    Application application = getApplication();
    runOnDisk(() -> {
      commitPriorUndoOnDisk();
      try {
        List<Map<String, String>> snapshot = repository.getByIds(application, ids);
        repository.deleteSmsByIds(application, ids);
        refreshList(application, categoryId);
        if (callback != null) {
          AppExecutors.main(() -> callback.onDeleted(snapshot));
        }
      } catch (Throwable t) {
        refreshList(application, categoryId);
        throw t;
      }
    });
  }

  public void restoreSms(List<Map<String, String>> snapshot, long categoryId) {
    Application application = getApplication();
    runOnDisk(() -> {
      int restored = repository.restoreSms(application, snapshot);
      refreshList(application, categoryId);
      AppExecutors.main(() -> lastRestoreCount.setValue(restored));
    });
  }

  /**
   * Routes a single swipe through the batch snapshot/restore path: snapshot via {@code getByIds},
   * delete via {@code deleteSmsByIds} (self-trained rows hidden, untrained rows removed), snapshot
   * + both deadlines stored in saved state for durable undo. At most one live snapshot: a new swipe
   * commits (discards) any prior unrestored snapshot. The persisted elapsed deadline is the purge
   * authority; the Handler wakeup below only prompts the purge check and is re-derived from the
   * handle on rebind.
   */
  public void swipeDelete(Sms sms, long categoryId) {
    if (sms == null) {
      return;
    }
    Application application = getApplication();
    List<Long> ids = Collections.singletonList(sms.getId());
    runOnDisk(() -> {
      try {
        List<Map<String, String>> snapshot = repository.getByIds(application, ids);
        if (snapshot.isEmpty()) {
          // Row already gone (e.g. double swipe): keep any live undo intact.
          return;
        }
        repository.deleteSmsByIds(application, ids);
        commitPriorUndoOnDisk();
        // Deadline captured here, inside the disk task: queue delay behind
        // other disk work must not consume the user's undo window.
        long createdElapsedMs = SystemClock.elapsedRealtime();
        long deadlineElapsedMs = createdElapsedMs + UNDO_WINDOW_MS;
        long deadlineWallMs = System.currentTimeMillis() + UNDO_WINDOW_MS;
        storeUndoLocked(snapshot, categoryId, createdElapsedMs, deadlineElapsedMs, deadlineWallMs);
        refreshList(application, categoryId);
        AppExecutors.main(this::postPendingUndoOffer);
      } catch (Throwable t) {
        refreshList(application, categoryId);
        throw t;
      }
    });
  }

  /** Undoes the live swipe snapshot through the batch restore path, if still live. */
  public void restorePendingUndo() {
    Application application = getApplication();
    runOnDisk(() -> {
      PendingUndo live;
      synchronized (undoLock) {
        live = readLiveUndoLocked(SystemClock.elapsedRealtime());
      }
      if (live == null) {
        return;
      }
      int restored = repository.restoreSms(application, live.snapshot);
      clearUndoLocked();
      refreshList(application, live.categoryId);
      AppExecutors.main(() -> {
        lastRestoreCount.setValue(restored);
        pendingUndo.setValue(null);
        cancelPurgeWakeup();
      });
    });
  }

  /** The single purge actor: discards the live snapshot once its deadline passes. */
  public void commitPendingUndoIfExpired() {
    runOnDisk(() -> sweepExpiredUndoOnDisk(false));
  }

  private void sweepExpiredUndoOnDisk(boolean reofferLiveUndo) {
    boolean purged = false;
    List<Map<String, String>> liveSnapshot = null;
    synchronized (undoLock) {
      Object snapshot = savedStateHandle.get(KEY_UNDO_SNAPSHOT);
      if (snapshot == null) {
        return;
      }
      long created = longValue(KEY_UNDO_CREATED_ELAPSED_MS, 0L);
      long deadline = longValue(KEY_UNDO_DEADLINE_ELAPSED_MS, 0L);
      if (isUndoExpired(created, deadline, SystemClock.elapsedRealtime())) {
        clearUndoLocked();
        purged = true;
      } else {
        liveSnapshot = snapshotValue();
      }
    }
    if (purged) {
      AppExecutors.main(() -> {
        pendingUndo.setValue(null);
        cancelPurgeWakeup();
      });
    } else if (reofferLiveUndo && liveSnapshot != null && !liveSnapshot.isEmpty()) {
      AppExecutors.main(this::postPendingUndoOffer);
    }
  }

  /**
   * Posts the undo offer on main only if the stored snapshot is still live at post time; a snapshot
   * that expired while queued behind disk work is never offered (born-expired offers are dropped,
   * purge wakeup scheduled at zero remaining so the sweep clears it promptly).
   */
  private void postPendingUndoOffer() {
    PendingUndo live;
    synchronized (undoLock) {
      live = readLiveUndoLocked(SystemClock.elapsedRealtime());
    }
    if (live == null) {
      pendingUndo.setValue(null);
      schedulePurgeWakeup();
      return;
    }
    pendingUndo.setValue(live.snapshot);
    schedulePurgeWakeup();
  }

  /**
   * The one shared commit-prior step: discards any stored swipe snapshot (its deletion stands) and
   * clears its offer. Runs on the disk thread at the head of every new delete (batch or single
   * swipe), so at most one live snapshot ever exists and recreation never re-offers a committed
   * row. No second snapshot store is involved.
   */
  private void commitPriorUndoOnDisk() {
    boolean hadSnapshot;
    synchronized (undoLock) {
      hadSnapshot = savedStateHandle.get(KEY_UNDO_SNAPSHOT) != null;
      if (hadSnapshot) {
        clearUndoLocked();
      }
    }
    if (hadSnapshot) {
      AppExecutors.main(() -> {
        pendingUndo.setValue(null);
        cancelPurgeWakeup();
      });
    }
  }

  private void schedulePurgeWakeup() {
    long remaining =
        Math.max(0L, getPendingUndoDeadlineElapsedMs() - SystemClock.elapsedRealtime());
    purgeHandler.removeCallbacks(purgeWakeup);
    purgeHandler.postDelayed(purgeWakeup, remaining);
  }

  private void cancelPurgeWakeup() {
    purgeHandler.removeCallbacks(purgeWakeup);
  }

  private static class PendingUndo {
    final List<Map<String, String>> snapshot;
    final long categoryId;

    PendingUndo(List<Map<String, String>> snapshot, long categoryId) {
      this.snapshot = snapshot;
      this.categoryId = categoryId;
    }
  }

  private PendingUndo readLiveUndoLocked(long nowElapsedMs) {
    List<Map<String, String>> snapshot = snapshotValue();
    if (snapshot == null || snapshot.isEmpty()) {
      return null;
    }
    long created = longValue(KEY_UNDO_CREATED_ELAPSED_MS, 0L);
    long deadline = longValue(KEY_UNDO_DEADLINE_ELAPSED_MS, 0L);
    if (isUndoExpired(created, deadline, nowElapsedMs)) {
      return null;
    }
    return new PendingUndo(snapshot, longValue(KEY_UNDO_CATEGORY_ID, ALL_CATEGORIES));
  }

  private void storeUndoLocked(
      List<Map<String, String>> snapshot,
      long categoryId,
      long createdElapsedMs,
      long deadlineElapsedMs,
      long deadlineWallMs) {
    synchronized (undoLock) {
      savedStateHandle.set(KEY_UNDO_SNAPSHOT, new ArrayList<>(copyOf(snapshot)));
      savedStateHandle.set(KEY_UNDO_CATEGORY_ID, categoryId);
      savedStateHandle.set(KEY_UNDO_CREATED_ELAPSED_MS, createdElapsedMs);
      savedStateHandle.set(KEY_UNDO_DEADLINE_ELAPSED_MS, deadlineElapsedMs);
      savedStateHandle.set(KEY_UNDO_DEADLINE_WALL_MS, deadlineWallMs);
    }
  }

  private void clearUndoLocked() {
    synchronized (undoLock) {
      savedStateHandle.remove(KEY_UNDO_SNAPSHOT);
      savedStateHandle.remove(KEY_UNDO_CATEGORY_ID);
      savedStateHandle.remove(KEY_UNDO_CREATED_ELAPSED_MS);
      savedStateHandle.remove(KEY_UNDO_DEADLINE_ELAPSED_MS);
      savedStateHandle.remove(KEY_UNDO_DEADLINE_WALL_MS);
    }
  }

  private long longValue(String key, long fallback) {
    Long value = savedStateHandle.get(key);
    return value != null ? value : fallback;
  }

  @SuppressWarnings("unchecked")
  private List<Map<String, String>> snapshotValue() {
    Object value = savedStateHandle.get(KEY_UNDO_SNAPSHOT);
    if (!(value instanceof List)) {
      return null;
    }
    return copyOf((List<Map<String, String>>) value);
  }

  private static List<Map<String, String>> copyOf(List<Map<String, String>> rows) {
    List<Map<String, String>> copy = new ArrayList<>();
    if (rows != null) {
      for (Map<String, String> row : rows) {
        copy.add(new HashMap<>(row));
      }
    }
    return copy;
  }

  private void refreshList(Application application, long categoryId) {
    // Bounded consumption of the SmsDao keyset pages: each query is capped
    // at PAGE_SIZE rows; the full list is still accumulated here because
    // the LiveData/adapter/search filter consume the whole list (retained
    // accumulation, see Task 9 report).
    List<Sms> loadedSms = new ArrayList<>();
    long afterDate = 0L;
    long afterId = -1L;
    while (true) {
      List<Sms> page =
          categoryId == ALL_CATEGORIES
              ? repository.getAllVisiblePage(
                  application, afterDate, afterId, SmsRepository.PAGE_SIZE)
              : repository.getVisibleByCategoryPage(
                  application, categoryId, afterDate, afterId, SmsRepository.PAGE_SIZE);
      loadedSms.addAll(page);
      if (page.size() < SmsRepository.PAGE_SIZE) {
        break;
      }
      Sms last = page.get(page.size() - 1);
      afterDate = last.getDate();
      afterId = last.getId();
    }
    AppExecutors.main(() -> smsList.setValue(loadedSms));
  }

  public void markRead(List<Long> ids) {
    Application application = getApplication();
    runOnDisk(() -> repository.markRead(application, ids));
  }

  public void moveToCategory(List<Long> ids, long targetId) {
    Application application = getApplication();
    runOnDisk(() -> repository.changeCategory(application, ids, targetId));
  }
}
