package in.rahulja.groupingmessages.ui;

import android.content.Context;
import android.util.Log;
import in.rahulja.groupingmessages.data.provider.SmsProviderGateway;
import in.rahulja.groupingmessages.data.repository.CategoryRepository;
import in.rahulja.groupingmessages.domain.Suggestion;
import in.rahulja.groupingmessages.model.Sms;
import in.rahulja.groupingmessages.training.SmsTrainer;
import in.rahulja.groupingmessages.vm.AppExecutors;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

public final class SmsReviewCoordinator {

  private static final String TAG = "GM/SmsReviewCoordinator";
  // Review-queue scoring chunk: first chunk renders a bounded subset while
  // the remainder keeps scoring on disk (sweep alternatives instrumented).
  private static final int REVIEW_CHUNK_SIZE = 50;

  public interface Host {
    boolean isFinishingOrDestroyed();

    void applyLoaded(
        int generation,
        List<Sms> sms,
        Map<String, String> contactNames,
        Map<Long, String> categoryNames,
        Map<Long, Suggestion> suggestions);
  }

  private final Context context;
  private final SmsProviderGateway gateway;
  private final CategoryRepository categoryRepository;
  private final Host host;
  private volatile int loadGeneration;
  private Map<Long, Suggestion> suggestions = Collections.emptyMap();

  public SmsReviewCoordinator(
      Context context,
      SmsProviderGateway gateway,
      CategoryRepository categoryRepository,
      Host host) {
    this.context = context;
    this.gateway = gateway;
    this.categoryRepository = categoryRepository;
    this.host = host;
  }

  public void load(List<Sms> sms, boolean reviewMode) {
    if (host.isFinishingOrDestroyed()) {
      return;
    }
    final int generation = ++loadGeneration;
    // Task 5 boundary: failures route to this handler on the main thread.
    AppExecutors.disk(
        () -> {
          Map<String, String> resolvedContactNames =
              resolveContactNames(sms, addresses -> gateway.getContactNames(context, addresses));
          Map<Long, String> resolvedCategories =
              categoryRepository.getVisibleCategoryNameMap(context);

          if (!reviewMode) {
            AppExecutors.main(() -> {
              if (generation != loadGeneration || host.isFinishingOrDestroyed()) {
                return;
              }
              suggestions = Collections.emptyMap();
              host.applyLoaded(
                  generation,
                  sms,
                  resolvedContactNames,
                  resolvedCategories,
                  Collections.emptyMap());
            });
            return;
          }

          // Review queue: each bounded chunk is merged into the retained
          // suggestions map and rendered on main before the next chunk scores;
          // a stale generation stops scoring (listener returns false).
          final boolean[] loadStarted = {false};
          SmsTrainer.suggestCategoriesChunked(
              context,
              sms,
              REVIEW_CHUNK_SIZE,
              (chunk, lastChunk) -> {
                if (generation != loadGeneration) {
                  return false;
                }
                AppExecutors.main(() -> {
                  if (generation != loadGeneration || host.isFinishingOrDestroyed()) {
                    return;
                  }
                  Map<Long, Suggestion> merged =
                      loadStarted[0] ? new HashMap<>(suggestions) : new HashMap<Long, Suggestion>();
                  merged.putAll(chunk);
                  loadStarted[0] = true;
                  suggestions = merged;
                  host.applyLoaded(
                      generation, sms, resolvedContactNames, resolvedCategories, merged);
                });
                return true;
              });
        },
        t -> Log.e(TAG, "Review chunk scoring failed", t));
  }

  // Per-load distinct-address cache: each distinct address is resolved once
  // per load, however many loaded rows share it.
  private static Set<String> distinctAddresses(List<Sms> smsList) {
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

  private static Map<String, String> resolveContactNames(
      List<Sms> smsList, Function<Set<String>, Map<String, String>> resolver) {
    return resolver.apply(distinctAddresses(smsList));
  }
}
