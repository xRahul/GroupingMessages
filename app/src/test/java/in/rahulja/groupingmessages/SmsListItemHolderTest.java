package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.TextView;
import in.rahulja.groupingmessages.model.Sms;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SmsListItemHolderTest {

  private Context ctx;
  private SmsListItemHolder holder;

  @Before
  public void setUp() {
    Context base = RuntimeEnvironment.getApplication();
    ctx = new ContextThemeWrapper(base, R.style.AppTheme);
    View itemView =
        LayoutInflater.from(ctx).inflate(R.layout.sms_list_item, new FrameLayout(ctx), false);
    holder = new SmsListItemHolder(ctx, itemView);
  }

  private static Sms sms(float simScore) {
    return new Sms(
        42L, 7L, 1234567890000L, 1, 0, "+15551234567", "Hello body", 0L, simScore);
  }

  private <T extends View> T find(int id) {
    return holder.itemView.findViewById(id);
  }

  @Test
  public void bindSmsBindsAddressBodyAndCategory() {
    holder.bindSms(sms(0.0f), "+15551234567", "Inbox", null, false, false);

    assertEquals("Hello body", ((TextView) find(R.id.sms_body_textview)).getText().toString());
    assertEquals(
        "+15551234567", ((TextView) find(R.id.sms_from_textview)).getText().toString());
    assertEquals(
        "Change Category - Inbox", ((Button) find(R.id.bucket_button)).getText().toString());

    CheckBox checkbox = find(R.id.sms_selection_checkbox);
    assertEquals(View.GONE, checkbox.getVisibility());
    assertFalse(checkbox.isChecked());
  }

  @Test
  public void bindSmsShowsSelectionStateWhenSelectionModeEnabled() {
    holder.bindSms(sms(0.0f), "Alice", "Inbox", null, true, true);

    CheckBox checkbox = find(R.id.sms_selection_checkbox);
    assertEquals(View.VISIBLE, checkbox.getVisibility());
    assertTrue(checkbox.isChecked());

    holder.bindSms(sms(0.0f), "Alice", "Inbox", null, true, false);
    assertEquals(View.VISIBLE, checkbox.getVisibility());
    assertFalse(checkbox.isChecked());
  }

  @Test
  public void bindSmsShowsSuggestionTextWhenProvided() {
    holder.bindSms(sms(0.75f), "Alice", "Inbox", "Suggested: Work · 42%", false, false);

    assertEquals(
        "Suggested: Work · 42%",
        ((TextView) find(R.id.sms_confidence_textview)).getText().toString());
  }

  @Test
  public void bindSmsFallsBackToConfidenceThenUnclassifiedWithoutSuggestionText() {
    holder.bindSms(sms(0.75f), "Alice", "Inbox", null, false, false);

    assertEquals(
        "75% match",
        ((TextView) find(R.id.sms_confidence_textview)).getText().toString());

    holder.bindSms(sms(0.0f), "Alice", "Inbox", null, false, false);

    assertEquals(
        "Unclassified",
        ((TextView) find(R.id.sms_confidence_textview)).getText().toString());
  }
}
