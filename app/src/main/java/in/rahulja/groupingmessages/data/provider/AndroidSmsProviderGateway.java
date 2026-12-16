package in.rahulja.groupingmessages.data.provider;

import android.content.Context;
import in.rahulja.groupingmessages.ExternalContentBridge;
import java.util.Map;
import java.util.Set;

public final class AndroidSmsProviderGateway implements SmsProviderGateway {

  public AndroidSmsProviderGateway() {}

  @Override
  public void fetchLatestSmsInBatches(Context context, BatchConsumer consumer) {
    ExternalContentBridge.fetchLatestSmsInBatches(context, batch -> consumer.onBatch(batch));
  }

  @Override
  public Map<String, String> getContactNames(Context context, Set<String> addressSet) {
    return ExternalContentBridge.getContactNames(context, addressSet);
  }
}
