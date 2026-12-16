package in.rahulja.groupingmessages.vm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.Looper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class AppExecutorsTest {

  @Test
  public void diskExecutesSeriallyInFifoOrder() throws InterruptedException {
    CountDownLatch firstEntered = new CountDownLatch(1);
    CountDownLatch releaseFirst = new CountDownLatch(1);
    CountDownLatch allDone = new CountDownLatch(1);
    List<Integer> order = Collections.synchronizedList(new ArrayList<>());
    AppExecutors.disk(() -> {
      order.add(1);
      firstEntered.countDown();
      try {
        releaseFirst.await(5, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      order.add(2);
    });
    assertTrue(firstEntered.await(5, TimeUnit.SECONDS));
    AppExecutors.disk(() -> order.add(3));
    assertFalse(order.contains(3));
    releaseFirst.countDown();
    AppExecutors.disk(allDone::countDown);
    assertTrue(allDone.await(5, TimeUnit.SECONDS));
    assertEquals(Arrays.asList(1, 2, 3), order);
  }

  @Test
  public void diskRunsOffMainThread() throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AtomicBoolean onMainThread = new AtomicBoolean(true);
    AppExecutors.disk(() -> {
      onMainThread.set(Looper.getMainLooper().isCurrentThread());
      latch.countDown();
    });
    assertTrue(latch.await(5, TimeUnit.SECONDS));
    assertFalse(onMainThread.get());
  }

  private void drainDiskToCompletion() throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AppExecutors.disk(latch::countDown);
    assertTrue(latch.await(5, TimeUnit.SECONDS));
    Shadows.shadowOf(Looper.getMainLooper()).idle();
  }

  @Test
  public void diskWithErrorHandlerRoutesFailureToMainThread() throws InterruptedException {
    AtomicReference<Throwable> captured = new AtomicReference<>();
    AtomicBoolean handlerOnMainThread = new AtomicBoolean(false);
    RuntimeException boom = new RuntimeException("boom");
    AppExecutors.disk(
        () -> {
          throw boom;
        },
        t -> {
          captured.set(t);
          handlerOnMainThread.set(Looper.getMainLooper().isCurrentThread());
        });
    drainDiskToCompletion();
    org.junit.Assert.assertSame(boom, captured.get());
    assertTrue(handlerOnMainThread.get());
  }

  @Test
  public void diskWithErrorHandlerSkipsErrorOnSuccess() throws InterruptedException {
    AtomicReference<Throwable> captured = new AtomicReference<>();
    AtomicBoolean ran = new AtomicBoolean(false);
    AppExecutors.disk(() -> ran.set(true), captured::set);
    drainDiskToCompletion();
    assertTrue(ran.get());
    assertNull(captured.get());
  }

  @Test
  public void mainPostsToMainLooper() {
    AtomicBoolean ran = new AtomicBoolean(false);
    AppExecutors.main(() -> {
      ran.set(true);
      assertTrue(Looper.getMainLooper().isCurrentThread());
    });
    assertFalse(ran.get());
    Shadows.shadowOf(Looper.getMainLooper()).idle();
    assertTrue(ran.get());
  }
}
