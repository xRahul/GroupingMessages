package in.rahulja.groupingmessages.vm;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class AppExecutors {

  private static final String TAG = "GM/AppExecutors";

  private static final ExecutorService DISK_IO =
      Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r);
        t.setDaemon(true);
        return t;
      });
  private static final ExecutorService NETWORK_IO =
      Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r);
        t.setDaemon(true);
        return t;
      });

  public static void disk(Runnable r) {
    disk(r, t -> Log.e(TAG, "Background disk task failed", t));
  }

  /**
   * Runs {@code r} on the disk executor. Any {@link Throwable} from {@code r} (or a rejected
   * submission) is routed to {@code onError} on the main thread, so callers can guarantee
   * completion instead of failing silently on the disk thread.
   */
  public static void disk(Runnable r, Consumer<Throwable> onError) {
    try {
      DISK_IO.execute(() -> {
        try {
          r.run();
        } catch (Throwable t) {
          routeError(t, onError);
        }
      });
    } catch (Throwable t) {
      routeError(t, onError);
    }
  }

  private static void routeError(Throwable t, Consumer<Throwable> onError) {
    main(() -> {
      try {
        onError.accept(t);
      } catch (Throwable handlerFailure) {
        Log.e(TAG, "Disk error handler failed", handlerFailure);
      }
    });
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
