package in.rahulja.groupingmessages.vm;

import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AppExecutors {

  private static final ExecutorService DISK_IO = Executors.newSingleThreadExecutor(r -> {
    Thread t = new Thread(r);
    t.setDaemon(true);
    return t;
  });
  private static final ExecutorService NETWORK_IO = Executors.newSingleThreadExecutor(r -> {
    Thread t = new Thread(r);
    t.setDaemon(true);
    return t;
  });

  public static void disk(Runnable r) {
    DISK_IO.execute(r);
  }

  public static void network(Runnable r) {
    NETWORK_IO.execute(r);
  }

  public static void main(Runnable r) {
    new Handler(Looper.getMainLooper()).post(r);
  }

  /** Shuts down background executors. For test cleanup only. */
  public static void shutdown() {
    DISK_IO.shutdownNow();
    NETWORK_IO.shutdownNow();
  }
}
