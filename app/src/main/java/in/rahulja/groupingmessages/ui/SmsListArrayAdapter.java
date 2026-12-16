package in.rahulja.groupingmessages.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;
import in.rahulja.groupingmessages.R;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.training.SmsTrainer;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@SuppressWarnings("WeakerAccess")
public class SmsListArrayAdapter extends ListAdapter<Sms, SmsListItemHolder> {

  public interface OnSmsRemovedListener {
    void onSmsRemoved(Sms sms);
  }

  private final Context context;
  private final OnSmsRemovedListener onSmsRemovedListener;

  private Map<String, String> contactNamesByAddress = Collections.emptyMap();
  private Map<Long, String> categoryNamesById = Collections.emptyMap();
  private Map<Long, SmsTrainer.Suggestion> suggestionsById = Collections.emptyMap();
  private Set<Long> selectedIds = Collections.emptySet();
  private boolean reviewMode;
  private boolean selectionMode;

  public SmsListArrayAdapter(Context context, OnSmsRemovedListener listener) {
    super(new SmsDiffCallback());
    this.context = context;
    this.onSmsRemovedListener = listener;
  }

  public void submitSms(
      List<Sms> smsList,
      Map<String, String> contactNamesByAddress,
      Map<Long, String> categoryNamesById,
      Map<Long, SmsTrainer.Suggestion> suggestionsById,
      boolean reviewMode) {

    // resolved display names live outside the diffed item; when they change,
    // rebind everything so rows never show a stale name/category label
    boolean displayDataChanged =
        !this.contactNamesByAddress.equals(contactNamesByAddress)
            || !this.categoryNamesById.equals(categoryNamesById)
            || this.reviewMode != reviewMode;
    this.contactNamesByAddress =
        contactNamesByAddress != null ? contactNamesByAddress : Collections.emptyMap();
    this.categoryNamesById = categoryNamesById != null ? categoryNamesById : Collections.emptyMap();
    this.suggestionsById = suggestionsById != null ? suggestionsById : Collections.emptyMap();
    this.reviewMode = reviewMode;

    if (displayDataChanged) {
      submitList(smsList, this::notifyDataSetChanged);
    } else {
      submitList(smsList);
    }
  }

  // 2. Override the onCreateViewHolder method
  @NonNull
  @Override
  public SmsListItemHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    // 3. Inflate the view and return the new ViewHolder
    View view =
        LayoutInflater.from(parent.getContext()).inflate(R.layout.sms_list_item, parent, false);
    return new SmsListItemHolder(this.context, view);
  }

  // 4. Override the onBindViewHolder method
  @Override
  public void onBindViewHolder(@NonNull SmsListItemHolder holder, int position) {

    final Sms data = getItem(position);

    holder.getRegularLayout().setVisibility(View.VISIBLE);
    holder.getSwipeLayout().setVisibility(View.GONE);
    holder.bindSms(
        data,
        displayNameFor(data),
        categoryNamesById.getOrDefault(data.getCategoryId(), ""),
        suggestionTextFor(data),
        selectionMode,
        selectedIds.contains(data.getId()));
  }

  public void setSelection(Set<Long> ids) {
    selectedIds = ids == null ? Collections.emptySet() : new HashSet<>(ids);
    selectionMode = !selectedIds.isEmpty();
    notifyItemRangeChanged(0, getItemCount());
  }

  public void clearSelection() {
    selectedIds = Collections.emptySet();
    selectionMode = false;
    notifyItemRangeChanged(0, getItemCount());
  }

  private String suggestionTextFor(Sms sms) {
    if (!reviewMode) {
      return null;
    }
    SmsTrainer.Suggestion suggestion = suggestionsById.get(sms.getId());
    if (suggestion == null) {
      return context.getString(R.string.review_no_suggestion);
    }
    String categoryName = categoryNamesById.getOrDefault(suggestion.categoryId, "");
    return context.getString(
        R.string.review_suggestion, categoryName, Math.round(suggestion.score * 100));
  }

  private String displayNameFor(Sms sms) {
    String contactName = contactNamesByAddress.get(sms.getAddress());
    if (contactName != null && !contactName.isEmpty()) {
      return contactName;
    }
    return sms.getAddress() != null ? sms.getAddress() : "";
  }

  /** The single swipe-position guard shared by onSwiped and pendingRemoval. */
  public static boolean isValidPosition(int position, int itemCount) {
    return position != RecyclerView.NO_POSITION && position >= 0 && position < itemCount;
  }

  /**
   * Forwards a swipe immediately to the durable batch delete/undo path in the ViewModel.
   * Pending-removal deadline state lives in the ViewModel's saved state (snapshot + elapsed
   * deadline), not in a Handler here; the row leaves the list when the refreshed list lands and
   * undo is offered via Snackbar. Invalid positions (NO_POSITION or beyond count) are a no-op.
   */
  public void pendingRemoval(int position) {
    if (!isValidPosition(position, getItemCount())) {
      return;
    }
    onSmsRemovedListener.onSmsRemoved(getItem(position));
  }

  public boolean isPendingRemoval(int position) {
    // Pending state now lives only in the ViewModel's durable snapshot;
    // rows leave this adapter via the refreshed list, never via a timer.
    return false;
  }
}
