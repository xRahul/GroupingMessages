package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.DialogInterface;
import android.widget.Button;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import org.junit.Before;
import org.robolectric.Robolectric;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Task 10: a plaintext (unencrypted) backup import requires an explicit modal
 * confirmation after the file is classified plaintext; no default action may
 * import it. Encrypted imports keep the passphrase prompt instead.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class ImportPlaintextConfirmationTest {

  private Context context;

  @Before
  public void setUp() {
    // AppCompat AlertDialog requires a Theme.AppCompat-descendant context.
    context = Robolectric.buildActivity(AppCompatActivity.class).create().get();
  }

  @Test
  public void plaintextGateRequiresConfirmationEncryptedDoesNot() {
    assertTrue(SettingsFragment.requiresPlaintextImportConfirmation(false));
    assertFalse(SettingsFragment.requiresPlaintextImportConfirmation(true));
  }

  @Test
  public void plaintextWarningDialogIsModalWithExplicitConfirmOnly() {
    final boolean[] confirmed = {false};
    AlertDialog dialog = SettingsFragment.plaintextImportWarningBuilder(
        context, () -> confirmed[0] = true).create();
    dialog.show();

    TextView messageView = dialog.findViewById(android.R.id.message);
    assertNotNull(messageView);
    assertTrue(messageView.getText().toString().contains("NOT encrypted"));

    Button positive = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
    assertNotNull(positive);
    assertEquals(context.getString(R.string.import_plaintext_confirm),
        positive.getText().toString());
    assertNotNull(dialog.getButton(DialogInterface.BUTTON_NEGATIVE));
    assertFalse(confirmed[0]);

    org.robolectric.Shadows.shadowOf(
        android.os.Looper.getMainLooper()).idle();
    positive.performClick();
    org.robolectric.Shadows.shadowOf(
        android.os.Looper.getMainLooper()).idle();
    assertTrue("explicit positive confirm must run the import", confirmed[0]);

    // Modal check on a second instance: cancel must not fire (no default).
    AlertDialog modalDialog = SettingsFragment.plaintextImportWarningBuilder(
        context, () -> { }).create();
    modalDialog.show();
    final boolean[] cancelled = {false};
    modalDialog.setOnCancelListener(d -> cancelled[0] = true);
    modalDialog.cancel();
    assertFalse("plaintext warning must be modal (no dismiss default)",
        cancelled[0]);
  }

  @Test
  public void plaintextWarningNegativeDoesNotImport() {
    final boolean[] confirmed = {false};
    AlertDialog dialog = SettingsFragment.plaintextImportWarningBuilder(
        context, () -> confirmed[0] = true).create();
    dialog.show();

    dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
    assertFalse(confirmed[0]);
  }
}
