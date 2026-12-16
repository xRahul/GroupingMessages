package in.rahulja.groupingmessages.data.provider;

import android.content.Context;
import java.util.List;
import java.util.Map;
import java.util.Set;

public interface SmsProviderGateway {

  /** Receives one bounded inbox batch per call. */
  public interface BatchConsumer {
    void onBatch(List<Map<String, String>> batch);
  }

  void fetchLatestSmsInBatches(Context context, BatchConsumer consumer);

  Map<String, String> getContactNames(Context context, Set<String> addressSet);
}
