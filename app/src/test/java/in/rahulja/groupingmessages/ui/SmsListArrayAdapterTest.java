package in.rahulja.groupingmessages.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;
import androidx.recyclerview.widget.RecyclerView;
import in.rahulja.groupingmessages.model.Sms;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SmsListArrayAdapterTest {

  private Context ctx;
  private AtomicReference<Sms> removed;
  private SmsListArrayAdapter adapter;

  @Before
  public void setUp() {
    ctx = RuntimeEnvironment.getApplication();
    removed = new AtomicReference<>();
    adapter = new SmsListArrayAdapter(ctx, removed::set);
  }

  private static Sms sms(long id) {
    return new Sms(id, 1L, 1000L * id, 1, 0, "+15551234567", "body " + id, 0L);
  }

  private void submitAndWaitForList() throws InterruptedException {
    adapter.submitSms(
        Arrays.asList(sms(11L), sms(12L)),
        Collections.emptyMap(),
        Collections.emptyMap(),
        Collections.emptyMap(),
        false);
    long deadline = System.currentTimeMillis() + 10000L;
    while (adapter.getItemCount() < 2 && System.currentTimeMillis() < deadline) {
      Thread.sleep(10L);
      shadowOf(Looper.getMainLooper()).idle();
    }
    shadowOf(Looper.getMainLooper()).idle();
    assertEquals(2, adapter.getItemCount());
  }

  @Test
  public void pendingRemovalAtNoPositionIsNoOpNoCrash() {
    adapter.pendingRemoval(RecyclerView.NO_POSITION);
    adapter.pendingRemoval(-1);
    assertNull(removed.get());
  }

  @Test
  public void pendingRemovalBeyondCountIsNoOpNoCrash() {
    adapter.pendingRemoval(0);
    adapter.pendingRemoval(99);
    assertNull(removed.get());
    assertFalse(adapter.isPendingRemoval(RecyclerView.NO_POSITION));
    assertFalse(adapter.isPendingRemoval(99));
  }

  @Test
  public void pendingRemovalValidPositionForwardsSmsImmediately() throws InterruptedException {
    submitAndWaitForList();

    adapter.pendingRemoval(RecyclerView.NO_POSITION);
    adapter.pendingRemoval(adapter.getItemCount());
    assertNull("invalid positions must not forward", removed.get());

    adapter.pendingRemoval(1);
    assertTrue(removed.get() != null);
    assertEquals(12L, removed.get().getId());
  }

  @Test
  public void isPendingRemovalBeyondCountIsFalse() throws InterruptedException {
    submitAndWaitForList();
    assertFalse(adapter.isPendingRemoval(RecyclerView.NO_POSITION));
    assertFalse(adapter.isPendingRemoval(adapter.getItemCount()));
    assertFalse(adapter.isPendingRemoval(0));
  }
}
