package in.rahulja.groupingmessages;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.view.ActionMode;
import androidx.appcompat.widget.PopupMenu;
import androidx.appcompat.widget.SearchView;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.snackbar.Snackbar;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.data.provider.ExternalContentBridge;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.training.SmsTrainer;
import in.rahulja.groupingmessages.ui.SmsListArrayAdapter;
import in.rahulja.groupingmessages.ui.SwipeUtil;
import in.rahulja.groupingmessages.util.SmsFilter;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.SmsListViewModel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

public class SmsActivity extends AppCompatActivity {

  public static final String CATEGORY_ID = "category_id";
  public static final String EXTRA_REVIEW = "review";
  public static final long ALL_CATEGORIES = SmsListViewModel.ALL_CATEGORIES;
  private static final String TAG = "GM/SmsActivity";
  private static final int CHANGE_CATEGORY_REQUEST_CODE = 111;
  private static final int BATCH_CATEGORY_REQUEST_CODE = 112;
  private static final long SEARCH_DEBOUNCE_MS = 250L;
  // Review-queue scoring chunk: first chunk renders a bounded subset while
  // the remainder keeps scoring on disk (sweep alternatives instrumented).
  private static final int REVIEW_CHUNK_SIZE = 50;
  public static final long UNKNOWN_CATEGORY_ID = 1L;

  private LinearLayoutManager llm;
  private ProgressBar pbCircle;
  private RecyclerView listView;
  private TextView emptySearchView;
  private long categoryId;
  private List<Sms> allLoadedSms = Collections.emptyList();
  private List<Sms> currentSms = Collections.emptyList();
  private Map<String, String> contactNames = Collections.emptyMap();
  private Map<Long, String> categoryNames = Collections.emptyMap();
  private Map<Long, SmsTrainer.Suggestion> suggestions = Collections.emptyMap();
  private boolean reviewMode;
  private String currentQuery = "";
  private final Handler searchHandler = new Handler(Looper.getMainLooper());
  private final Set<Long> selectedIds = new LinkedHashSet<>();
  private int searchGeneration;
  private volatile int loadGeneration;
  private ActionMode selectionActionMode;
  // Last touched/focused row: the overflow Delete target. NO_POSITION until
  // the user interacts with a row (holder click/long-press/focus tracking).
  private int focusedRowPosition = RecyclerView.NO_POSITION;
  private SmsListArrayAdapter smsItemsAdapter;
  private SmsListViewModel smsListViewModel;
  Snackbar pendingUndoSnackbar;
  private boolean applyingRestoredQuery;
  private int pendingScrollPosition = RecyclerView.NO_POSITION;
  private int pendingScrollOffset;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    getWindow()
        .setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE);
    setContentView(R.layout.activity_sms);
    setupActionBar();

    WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
    ViewCompat.setOnApplyWindowInsetsListener(
        findViewById(R.id.root),
        (v, insets) -> {
          Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
          v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
          return WindowInsetsCompat.CONSUMED;
        });

    pbCircle = findViewById(R.id.progressBarCircle);
    listView = findViewById(R.id.sms_list_view);
    emptySearchView = findViewById(R.id.empty_sms_search_view);

    String categoryIdExtra = getIntent().getStringExtra(CATEGORY_ID);
    Long parsedCategoryId = parseLongOrNull(categoryIdExtra);
    if (parsedCategoryId == null) {
      finish();
      return;
    }
    categoryId = parsedCategoryId;
    reviewMode = getIntent().getBooleanExtra(EXTRA_REVIEW, false);
    if (reviewMode) {
      setTitle(R.string.review_unclassified);
    } else if (categoryId == ALL_CATEGORIES) {
      setTitle(R.string.all_messages);
    }

    llm = new LinearLayoutManager(this);
    listView.setLayoutManager(llm);
    listView.setHasFixedSize(true);
    smsItemsAdapter = new SmsListArrayAdapter(this, this::onSmsRemovedByUser);
    listView.setAdapter(smsItemsAdapter);
    setSwipeForRecyclerView();

    smsListViewModel = new ViewModelProvider(this).get(SmsListViewModel.class);
    restoreSavedUiState();
    smsListViewModel.getSms(categoryId).observe(this, this::onSmsLoaded);
    smsListViewModel.getPendingUndo().observe(this, this::showPendingUndoDelete);
    smsListViewModel
        .getError()
        .observe(
            this,
            message -> {
              if (message != null) {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                smsListViewModel.consumeError();
              }
            });
  }

  // Selection/query/scroll/mode survive rotation and process death via the
  // ViewModel's SavedStateHandle; the pending undo snapshot is re-offered by
  // the sticky pendingUndo LiveData on rebind.
  private void restoreSavedUiState() {
    Boolean savedReviewMode = smsListViewModel.getSavedReviewMode();
    if (savedReviewMode != null) {
      reviewMode = savedReviewMode;
    } else {
      smsListViewModel.setSavedReviewMode(reviewMode);
    }
    String savedQuery = smsListViewModel.getSavedQuery();
    if (savedQuery != null) {
      currentQuery = savedQuery;
    }
    pendingScrollPosition = smsListViewModel.getSavedScrollPosition();
    pendingScrollOffset = smsListViewModel.getSavedScrollOffset();
    List<Long> savedSelection = smsListViewModel.getSavedSelectedIds();
    if (savedSelection != null && !savedSelection.isEmpty()) {
      selectedIds.addAll(savedSelection);
      selectionActionMode = startSupportActionMode(selectionCallback);
      updateSelectionUi();
    }
  }

  @Override
  protected void onPause() {
    super.onPause();
    if (llm != null && listView != null) {
      int position = llm.findFirstVisibleItemPosition();
      int offset = 0;
      View first = llm.getChildAt(0);
      if (first != null) {
        offset = first.getTop() - listView.getPaddingTop();
      }
      smsListViewModel.setSavedScrollPosition(position);
      smsListViewModel.setSavedScrollOffset(offset);
    }
  }

  @Override
  protected void onPostResume() {
    super.onPostResume();
    showTitleProgressSpinner();
    smsListViewModel.refresh(categoryId);
  }

  // Per-load distinct-address cache: each distinct address is resolved once
  // per load, however many loaded rows share it.
  static Set<String> distinctAddresses(List<Sms> smsList) {
    Set<String> addresses = new LinkedHashSet<>();
    if (smsList != null) {
      for (Sms sms : smsList) {
        if (sms != null && sms.getAddress() != null) {
          addresses.add(sms.getAddress());
        }
      }
    }
    return addresses;
  }

  static Map<String, String> resolveContactNames(
      List<Sms> smsList, Function<Set<String>, Map<String, String>> resolver) {
    return resolver.apply(distinctAddresses(smsList));
  }

  private void applyLoadedSms(
      int generation,
      List<Sms> loadedSms,
      Map<String, String> names,
      Map<Long, String> categories,
      Map<Long, SmsTrainer.Suggestion> loadedSuggestions) {
    if (generation != loadGeneration || isFinishing() || isDestroyed()) {
      return;
    }
    allLoadedSms = loadedSms;
    contactNames = names;
    categoryNames = categories;
    suggestions = loadedSuggestions;
    requestFilter(true);
  }

  private void onSmsLoaded(List<Sms> loadedSms) {
    if (isFinishing() || isDestroyed()) {
      return;
    }
    final int generation = ++loadGeneration;
    // Task 5 boundary: failures route to this handler on the main thread.
    AppExecutors.disk(
        () -> {
          Map<String, String> resolvedContactNames =
              resolveContactNames(
                  loadedSms, addresses -> ExternalContentBridge.getContactNames(this, addresses));
          Map<Long, String> resolvedCategories = CategoryDao.getVisibleCategoryNameMap(this);

          if (!reviewMode) {
            AppExecutors.main(() ->
                applyLoadedSms(
                    generation,
                    loadedSms,
                    resolvedContactNames,
                    resolvedCategories,
                    Collections.emptyMap()));
            return;
          }

          // Review queue: each bounded chunk is merged into the retained
          // suggestions map and rendered on main before the next chunk scores;
          // a stale generation stops scoring (listener returns false).
          final boolean[] loadStarted = {false};
          SmsTrainer.suggestCategoriesChunked(
              this,
              loadedSms,
              REVIEW_CHUNK_SIZE,
              (chunk, lastChunk) -> {
                if (generation != loadGeneration) {
                  return false;
                }
                AppExecutors.main(() -> {
                  if (generation != loadGeneration || isFinishing() || isDestroyed()) {
                    return;
                  }
                  Map<Long, SmsTrainer.Suggestion> merged =
                      loadStarted[0]
                          ? new HashMap<>(suggestions)
                          : new HashMap<Long, SmsTrainer.Suggestion>();
                  merged.putAll(chunk);
                  loadStarted[0] = true;
                  applyLoadedSms(
                      generation, loadedSms, resolvedContactNames, resolvedCategories, merged);
                });
                return true;
              });
        },
        t -> Log.e(TAG, "Review chunk scoring failed", t));
  }

  private void onSearchQueryChanged(String query) {
    if (applyingRestoredQuery) {
      return;
    }
    if (isSelectionMode()) {
      finishSelection();
    }
    currentQuery = query != null ? query : "";
    smsListViewModel.setSavedQuery(currentQuery);
    searchHandler.removeCallbacksAndMessages(null);
    requestFilter(false);
  }

  /** Runs the filter off the UI thread; stale results are discarded by generation. */
  private void requestFilter(boolean immediately) {
    if (isFinishing() || isDestroyed() || smsItemsAdapter == null) {
      return;
    }
    final String query = currentQuery;
    final List<Sms> source = allLoadedSms;
    final Map<String, String> names = contactNames;
    final Map<Long, String> categories = categoryNames;
    final Map<Long, SmsTrainer.Suggestion> currentSuggestions = suggestions;
    final boolean currentReviewMode = reviewMode;
    final int generation = ++searchGeneration;
    Runnable work =
        () ->
            AppExecutors.disk(() -> {
              List<Sms> filteredSms = SmsFilter.filter(source, query, names);
              AppExecutors.main(() -> {
                if (generation != searchGeneration
                    || isFinishing()
                    || isDestroyed()
                    || smsItemsAdapter == null) {
                  return;
                }
                currentSms = filteredSms;
                smsItemsAdapter.submitSms(
                    filteredSms, names, categories, currentSuggestions, currentReviewMode);
                if (pendingScrollPosition != RecyclerView.NO_POSITION) {
                  if (pendingScrollPosition < smsItemsAdapter.getItemCount()) {
                    llm.scrollToPositionWithOffset(pendingScrollPosition, pendingScrollOffset);
                  }
                  pendingScrollPosition = RecyclerView.NO_POSITION;
                }
                updateEmptyState(filteredSms, query);
              });
            });
    if (immediately) {
      work.run();
    } else {
      searchHandler.postDelayed(work, SEARCH_DEBOUNCE_MS);
    }
  }

  private void updateEmptyState(List<Sms> filteredSms, String query) {
    if (emptySearchView == null || listView == null) {
      return;
    }
    if (filteredSms.isEmpty() && !query.trim().isEmpty()) {
      emptySearchView.setText(getString(R.string.no_matching_sms, query.trim()));
      emptySearchView.setVisibility(View.VISIBLE);
      listView.setVisibility(View.GONE);
    } else {
      emptySearchView.setVisibility(View.GONE);
      listView.setVisibility(View.VISIBLE);
    }
  }

  private void setSwipeForRecyclerView() {

    SwipeUtil swipeHelper =
        new SwipeUtil(0, ItemTouchHelper.LEFT, this) {
          @Override
          public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            int swipedPosition = viewHolder.getAdapterPosition();
            SmsListArrayAdapter adapter = (SmsListArrayAdapter) listView.getAdapter();
            if (adapter == null
                || !SmsListArrayAdapter.isValidPosition(swipedPosition, adapter.getItemCount())) {
              return;
            }
            adapter.pendingRemoval(swipedPosition);
          }

          @Override
          public int getSwipeDirs(
              @NonNull RecyclerView recyclerView, RecyclerView.ViewHolder viewHolder) {
            int position = viewHolder.getAdapterPosition();
            SmsListArrayAdapter adapter = (SmsListArrayAdapter) listView.getAdapter();
            if (adapter != null && adapter.isPendingRemoval(position)) {
              return 0;
            }
            return super.getSwipeDirs(recyclerView, viewHolder);
          }
        };

    ItemTouchHelper mItemTouchHelper = new ItemTouchHelper(swipeHelper);
    mItemTouchHelper.attachToRecyclerView(listView);

    // set swipe label
    swipeHelper.setLeftSwipeLabel(getString(R.string.delete));
    // set swipe background-Color
    swipeHelper.setLeftColorCode(ContextCompat.getColor(this, android.R.color.holo_red_dark));
  }

  private void onSmsRemovedByUser(Sms sms) {
    smsListViewModel.swipeDelete(sms, categoryId);
  }

  /** Records the last touched/focused row for the overflow Delete target. */
  public void noteRowTouched(int position) {
    if (position != RecyclerView.NO_POSITION) {
      focusedRowPosition = position;
    }
  }

  boolean hasFocusedRow() {
    return smsItemsAdapter != null
        && SmsListArrayAdapter.isValidPosition(focusedRowPosition, smsItemsAdapter.getItemCount());
  }

  /**
   * Overflow Delete: deletes the last touched/focused row via the same pendingRemoval dispatch a
   * swipe uses. With no row focused it is a no-op (the menu item is disabled in
   * onPrepareOptionsMenu); overflow Undo is unaffected. Long-press row Delete is unchanged.
   */
  boolean deleteFocusedVisibleSms() {
    if (!hasFocusedRow()) {
      return false;
    }
    smsItemsAdapter.pendingRemoval(focusedRowPosition);
    return true;
  }

  /** Visible row-delete equivalent: delegates to the exact swipe callback. */
  void deleteSmsViaVisibleEquivalent(Sms sms) {
    onSmsRemovedByUser(sms);
  }

  /** Visible undo equivalent while the durable M5 snapshot lives. */
  boolean undoVisibleDelete() {
    if (smsListViewModel == null || !smsListViewModel.hasLiveUndo()) {
      return false;
    }
    smsListViewModel.restorePendingUndo();
    return true;
  }

  /** Long-press row menu: Delete/Undo via the M5 path, Select keeps batch mode. */
  public PopupMenu showSmsRowMenu(Sms sms, View anchor) {
    PopupMenu popup = new PopupMenu(this, anchor);
    popup.inflate(R.menu.menu_sms_row);
    MenuItem undoItem = popup.getMenu().findItem(R.id.action_row_sms_undo_delete);
    if (undoItem != null) {
      undoItem.setVisible(smsListViewModel != null && smsListViewModel.hasLiveUndo());
    }
    popup.setOnMenuItemClickListener(item -> {
      int id = item.getItemId();
      if (id == R.id.action_row_sms_delete) {
        deleteSmsViaVisibleEquivalent(sms);
        return true;
      }
      if (id == R.id.action_row_sms_undo_delete) {
        undoVisibleDelete();
        return true;
      }
      if (id == R.id.action_row_sms_select) {
        startSelection(sms);
        return true;
      }
      return false;
    });
    popup.show();
    return popup;
  }

  private void setupActionBar() {
    // set custom toolbar
    Toolbar toolbar = findViewById(R.id.toolbar);
    setSupportActionBar(toolbar);
  }

  @Override
  public boolean onPrepareOptionsMenu(Menu menu) {
    super.onPrepareOptionsMenu(menu);
    MenuItem undoItem = menu.findItem(R.id.action_sms_undo_delete);
    if (undoItem != null) {
      undoItem.setVisible(smsListViewModel != null && smsListViewModel.hasLiveUndo());
    }
    MenuItem deleteItem = menu.findItem(R.id.action_sms_delete);
    if (deleteItem != null) {
      deleteItem.setEnabled(hasFocusedRow());
    }
    // Return true to show menu
    return true;
  }

  @Override
  public boolean onCreateOptionsMenu(Menu menu) {
    getMenuInflater().inflate(R.menu.menu_sms, menu);
    MenuItem searchItem = menu.findItem(R.id.action_search);
    if (searchItem != null) {
      SearchView searchView = (SearchView) searchItem.getActionView();
      if (searchView != null) {
        searchView.setQueryHint(getString(R.string.search_messages_hint));
        searchView.setOnQueryTextListener(
            new SearchView.OnQueryTextListener() {
              @Override
              public boolean onQueryTextSubmit(String query) {
                onSearchQueryChanged(query);
                return true;
              }

              @Override
              public boolean onQueryTextChange(String newText) {
                onSearchQueryChanged(newText);
                return true;
              }
            });
      }
      searchItem.setOnActionExpandListener(
          new MenuItem.OnActionExpandListener() {
            @Override
            public boolean onMenuItemActionExpand(MenuItem item) {
              return true;
            }

            @Override
            public boolean onMenuItemActionCollapse(MenuItem item) {
              onSearchQueryChanged("");
              return true;
            }
          });
      if (!currentQuery.isEmpty()) {
        applyingRestoredQuery = true;
        searchView.setQuery(currentQuery, false);
        applyingRestoredQuery = false;
      }
      if (categoryId == ALL_CATEGORIES) {
        searchItem.expandActionView();
      }
    }
    return true;
  }

  public boolean isAllCategories() {
    return categoryId == ALL_CATEGORIES;
  }

  public boolean isReviewMode() {
    return reviewMode;
  }

  public boolean isSelectionMode() {
    return selectionActionMode != null;
  }

  public void startSelection(Sms sms) {
    if (sms == null) {
      return;
    }
    if (selectionActionMode == null) {
      selectionActionMode = startSupportActionMode(selectionCallback);
      if (selectionActionMode == null) {
        return;
      }
    }
    selectedIds.add(sms.getId());
    updateSelectionUi();
  }

  public void toggleSelection(Sms sms) {
    if (sms == null) {
      return;
    }
    if (!selectedIds.remove(sms.getId())) {
      selectedIds.add(sms.getId());
    }
    if (selectedIds.isEmpty()) {
      finishSelection();
    } else {
      updateSelectionUi();
    }
  }

  private void updateSelectionUi() {
    if (selectionActionMode != null) {
      selectionActionMode.setTitle(
          getResources()
              .getQuantityString(
                  R.plurals.selection_count, selectedIds.size(), selectedIds.size()));
    }
    if (smsItemsAdapter != null) {
      smsItemsAdapter.setSelection(selectedIds);
    }
    smsListViewModel.setSavedSelectedIds(selectedIds);
  }

  private void finishSelection() {
    if (selectionActionMode != null) {
      selectionActionMode.finish();
    }
  }

  private final ActionMode.Callback selectionCallback =
      new ActionMode.Callback() {
        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
          mode.getMenuInflater().inflate(R.menu.menu_sms_selection, menu);
          return true;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
          return false;
        }

        @Override
        public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
          int id = item.getItemId();
          if (id == R.id.action_move) {
            startBatchCategoryPicker();
            return true;
          }
          if (id == R.id.action_mark_read) {
            markSelectedRead();
            return true;
          }
          if (id == R.id.action_delete_selected) {
            confirmDeleteSelected();
            return true;
          }
          return false;
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
          selectionActionMode = null;
          selectedIds.clear();
          smsListViewModel.setSavedSelectedIds(Collections.emptySet());
          if (smsItemsAdapter != null) {
            smsItemsAdapter.clearSelection();
          }
        }
      };

  private void startBatchCategoryPicker() {
    Intent intent = new Intent(this, ChangeCategoryActivity.class);
    startActivityForResult(intent, BATCH_CATEGORY_REQUEST_CODE);
  }

  private void markSelectedRead() {
    smsListViewModel.markRead(new ArrayList<>(selectedIds));
    smsListViewModel.refresh(categoryId);
    finishSelection();
  }

  private void confirmDeleteSelected() {
    int count = selectedIds.size();
    new AlertDialog.Builder(this)
        .setTitle(getResources().getQuantityString(R.plurals.delete_selected_title, count, count))
        .setMessage(R.string.delete_selected_warning)
        .setPositiveButton(
            R.string.yes,
            (dialog, which) -> {
              smsListViewModel.deleteSms(
                  new ArrayList<>(selectedIds), categoryId, this::showUndoDelete);
              finishSelection();
            })
        .setNegativeButton(R.string.no, null)
        .show();
  }

  private void showPendingUndoDelete(List<Map<String, String>> snapshot) {
    if (snapshot == null || snapshot.isEmpty()) {
      dismissPendingUndoSnackbar();
      return;
    }
    if (isFinishing() || isDestroyed()) {
      return;
    }
    long remainingMs = smsListViewModel.pendingUndoRemainingMs();
    if (remainingMs <= 0) {
      dismissPendingUndoSnackbar();
      return;
    }
    int durationMs = (int) Math.min(remainingMs, SmsListViewModel.UNDO_WINDOW_MS);
    View root = findViewById(R.id.root);
    pendingUndoSnackbar =
        Snackbar.make(
                root,
                getResources()
                    .getQuantityString(R.plurals.deleted_count, snapshot.size(), snapshot.size()),
                Snackbar.LENGTH_LONG)
            .setDuration(durationMs)
            .setAction(R.string.undo, v -> smsListViewModel.restorePendingUndo());
    pendingUndoSnackbar.show();
  }

  private void dismissPendingUndoSnackbar() {
    if (pendingUndoSnackbar != null) {
      pendingUndoSnackbar.dismiss();
    }
  }

  private void showUndoDelete(List<Map<String, String>> snapshot) {
    if (snapshot == null || snapshot.isEmpty() || isFinishing() || isDestroyed()) {
      return;
    }
    View root = findViewById(R.id.root);
    Snackbar.make(
            root,
            getResources()
                .getQuantityString(R.plurals.deleted_count, snapshot.size(), snapshot.size()),
            Snackbar.LENGTH_LONG)
        .setAction(R.string.undo, v -> smsListViewModel.restoreSms(snapshot, categoryId))
        .show();
  }

  public void openCategory(long targetCategoryId) {
    Intent intent = new Intent(this, SmsActivity.class);
    intent.putExtra(CATEGORY_ID, String.valueOf(targetCategoryId));
    startActivity(intent);
  }

  public void reviewSms(Sms sms) {
    SmsTrainer.Suggestion suggestion = suggestions.get(sms.getId());
    if (suggestion != null && suggestion.categoryId != UNKNOWN_CATEGORY_ID) {
      showTitleProgressSpinner();
      asyncRetrainAllSms(sms.getId(), suggestion.categoryId);
      return;
    }
    Intent intent = new Intent(this, ChangeCategoryActivity.class);
    intent.putExtra(ChangeCategoryActivity.SMS_ID, sms.getId());
    startActivityForResult(intent, CHANGE_CATEGORY_REQUEST_CODE);
  }

  @Override
  public boolean onOptionsItemSelected(MenuItem item) {
    // Handle action bar item clicks here. The action bar will
    // automatically handle clicks on the Home/Up button, so long
    // as you specify a parent activity in AndroidManifest.xml.
    int id = item.getItemId();

    if (id == R.id.action_sms_delete) {
      deleteFocusedVisibleSms();
      return true;
    }
    if (id == R.id.action_sms_undo_delete) {
      undoVisibleDelete();
      return true;
    }
    //noinspection SimplifiableIfStatement
    if (id == R.id.action_settings) {
      Intent settingsIntent = new Intent(this, SettingsActivity.class);

      startActivity(settingsIntent);
      return true;
    }

    return super.onOptionsItemSelected(item);
  }

  public void showTitleProgressSpinner() {
    // Show progress item
    if (pbCircle != null) {
      pbCircle.setVisibility(View.VISIBLE);
    }
  }

  public void hideTitleProgressSpinner() {
    // Hide progress item
    if (pbCircle != null) {
      pbCircle.setVisibility(View.INVISIBLE);
    }
  }

  // Same defensive pattern as the former SMS_ID try/catch: missing or
  // non-numeric extras yield null instead of crashing the activity.
  private static Long parseLongOrNull(String raw) {
    if (raw == null) {
      return null;
    }
    try {
      return Long.parseLong(raw);
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  private static Integer parseIntOrNull(String raw) {
    if (raw == null) {
      return null;
    }
    try {
      return Integer.parseInt(raw);
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  @Override
  public void onActivityResult(int requestCode, int resultCode, Intent receivedIntent) {
    super.onActivityResult(requestCode, resultCode, receivedIntent);
    if (requestCode == BATCH_CATEGORY_REQUEST_CODE
        && resultCode == RESULT_OK
        && receivedIntent != null) {
      String newCategory = receivedIntent.getStringExtra(CATEGORY_ID);
      Long newCategoryId = parseLongOrNull(newCategory);
      if (newCategoryId != null) {
        smsListViewModel.moveToCategory(new ArrayList<>(selectedIds), newCategoryId);
        smsListViewModel.refresh(categoryId);
        finishSelection();
      }
      return;
    }
    if (requestCode == CHANGE_CATEGORY_REQUEST_CODE
        && resultCode == RESULT_OK
        && receivedIntent != null) {
      Long parsedNewCategoryId = parseLongOrNull(receivedIntent.getStringExtra(CATEGORY_ID));
      if (parsedNewCategoryId == null) {
        return;
      }
      final long newCategoryId = parsedNewCategoryId;
      if (receivedIntent.getExtras() != null) {
        Log.d("GM/choseCat", receivedIntent.getExtras().toString());
      }

      long smsId = 0L;
      if (receivedIntent.hasExtra(ChangeCategoryActivity.SMS_ID)) {
        Long parsedSmsId =
            parseLongOrNull(receivedIntent.getStringExtra(ChangeCategoryActivity.SMS_ID));
        if (parsedSmsId != null) {
          smsId = parsedSmsId;
        }
      }
      if (smsId == 0L && receivedIntent.hasExtra("sms_list_position")) {
        Integer parsedPosition = parseIntOrNull(receivedIntent.getStringExtra("sms_list_position"));
        final int smsListPosition = parsedPosition == null ? -1 : parsedPosition;
        if (currentSms != null && smsListPosition >= 0 && smsListPosition < currentSms.size()) {
          smsId = currentSms.get(smsListPosition).getId();
        }
      }

      if (smsId == 0L) {
        return;
      }

      final long finalSmsId = smsId;
      showTitleProgressSpinner();
      AppExecutors.disk(() -> asyncRetrainAllSms(finalSmsId, newCategoryId));
    }
  }

  private void asyncRetrainAllSms(long smsId, long newCategoryId) {

    // re-read the full row instead of reusing the possibly stale displayed map
    Map<String, String> trainedSms = SmsDao.getById(getBaseContext(), smsId);
    if (trainedSms == null) {
      // row deleted while the change-category picker was open; nothing to retrain
      AppExecutors.main(() -> {
        if (isFinishing() || isDestroyed()) {
          return;
        }
        Toast.makeText(getBaseContext(), getString(R.string.sms_not_found), Toast.LENGTH_SHORT)
            .show();
        hideTitleProgressSpinner();
      });
      return;
    }
    trainedSms.put(DatabaseContract.Sms.KEY_CATEGORY_ID, String.valueOf(newCategoryId));
    trainedSms.put(DatabaseContract.Sms.KEY_SIMILAR_TO, trainedSms.get(DatabaseContract.Sms._ID));
    trainedSms.put(DatabaseContract.Sms.KEY_SIM_SCORE, String.valueOf(1.0));

    SmsDao.updateSmsData(getBaseContext(), trainedSms);

    List<Map<String, String>> retrainedSmsList =
        SmsTrainer.retrainExistingSms(getBaseContext(), trainedSms);

    final SmsDao.RetrainResult retrainResult =
        SmsDao.storeReTrainedSms(getBaseContext(), retrainedSmsList);

    AppExecutors.main(() -> {
      if (isFinishing() || isDestroyed()) {
        return;
      }
      Toast.makeText(
              getBaseContext(),
              retrainResult.skippedCount > 0
                  ? getString(
                      R.string.trained_sms_count_with_skipped,
                      retrainResult.updatedCount,
                      retrainResult.skippedCount)
                  : getString(R.string.trained_sms_count, retrainResult.updatedCount),
              Toast.LENGTH_SHORT)
          .show();
      hideTitleProgressSpinner();
      smsListViewModel.refresh(categoryId);
    });
  }

  @Override
  public void onDestroy() {
    dismissPendingUndoSnackbar();
    searchHandler.removeCallbacksAndMessages(null);
    searchGeneration++;
    llm = null;
    pbCircle = null;
    listView = null;
    emptySearchView = null;
    smsItemsAdapter = null;
    allLoadedSms = Collections.emptyList();
    currentSms = Collections.emptyList();
    contactNames = Collections.emptyMap();
    categoryNames = Collections.emptyMap();
    suggestions = Collections.emptyMap();
    super.onDestroy();
  }
}
