package in.rahulja.groupingmessages;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Application;
import android.os.Bundle;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModelProvider;
import in.rahulja.groupingmessages.vm.SettingsViewModel;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Export encrypted/plaintext choice + passphrase persistence across the SAF
 * picker (rotation / process-death recreation via SavedStateHandle), and the
 * create-new-only export contract.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class ExportChoiceStateTest {

  private Application application;

  @Before
  public void setUp() {
    application = RuntimeEnvironment.getApplication();
  }

  @Test
  public void encryptedChoiceRetainedAcrossViewModelRecreation() {
    SavedStateHandle handle = new SavedStateHandle();
    SettingsViewModel first = new SettingsViewModel(application, handle);
    first.setPendingExportChoice(true, "secret123".toCharArray());

    // Simulate rotation/process-death recreation backed by the same saved state.
    SettingsViewModel recreated = new SettingsViewModel(application, handle);
    assertTrue(recreated.hasPendingExportChoice());
    assertTrue(recreated.isPendingExportEncrypted());
    assertArrayEquals("secret123".toCharArray(), recreated.getPendingExportPassphrase());
  }

  @Test
  public void encryptedChoiceConsumesPassphraseExactlyOnce() {
    SettingsViewModel viewModel =
        new SettingsViewModel(application, new SavedStateHandle());
    viewModel.setPendingExportChoice(true, "secret123".toCharArray());
    assertArrayEquals("secret123".toCharArray(), viewModel.consumePendingExportPassphrase());
    assertFalse(viewModel.hasPendingExportChoice());
    assertNull(viewModel.consumePendingExportPassphrase());
  }

  @Test
  public void plaintextChoiceConsumesToNullPassphrase() {
    SettingsViewModel viewModel =
        new SettingsViewModel(application, new SavedStateHandle());
    viewModel.setPendingExportChoice(false, null);
    assertTrue(viewModel.hasPendingExportChoice());
    assertFalse(viewModel.isPendingExportEncrypted());
    assertNull(viewModel.consumePendingExportPassphrase());
    assertFalse(viewModel.hasPendingExportChoice());
  }

  @Test
  public void lostPassphraseOnEncryptedChoiceAbortsNeverPlaintext() {
    SettingsViewModel viewModel =
        new SettingsViewModel(application, new SavedStateHandle());
    // Encrypted choice recorded, passphrase lost (e.g. partial state restore).
    viewModel.setPendingExportChoice(true, null);
    assertTrue(viewModel.isPendingExportEncrypted());
    assertNull(viewModel.getPendingExportPassphrase());
    try {
      viewModel.consumePendingExportPassphrase();
      fail("lost passphrase on an encrypted choice must abort, never fall back to plaintext");
    } catch (IllegalStateException expected) {
      assertTrue(String.valueOf(expected.getMessage()),
          String.valueOf(expected.getMessage()).toLowerCase().contains("lost"));
    }
    assertFalse(viewModel.hasPendingExportChoice());
  }

  @Test
  public void encryptedChoiceSurvivesFragmentSavedStateRecreation() {
    ActivityController<FragmentActivity> first =
        Robolectric.buildActivity(FragmentActivity.class).create();
    SettingsFragment fragment1 = new SettingsFragment();
    first.get().getSupportFragmentManager().beginTransaction().add(fragment1, "s").commitNow();
    SettingsViewModel vm1 = new ViewModelProvider(fragment1).get(SettingsViewModel.class);
    vm1.setPendingExportChoice(true, "secret123".toCharArray());

    Bundle savedState = new Bundle();
    first.saveInstanceState(savedState);

    ActivityController<FragmentActivity> second =
        Robolectric.buildActivity(FragmentActivity.class).create(savedState);
    second.get().getSupportFragmentManager().executePendingTransactions();
    SettingsFragment fragment2 = (SettingsFragment) second.get()
        .getSupportFragmentManager().findFragmentByTag("s");
    assertNotNull(fragment2);
    SettingsViewModel vm2 = new ViewModelProvider(fragment2).get(SettingsViewModel.class);
    assertTrue(vm2.isPendingExportEncrypted());
    assertArrayEquals("secret123".toCharArray(), vm2.getPendingExportPassphrase());
  }

  @Test
  public void exportContractIsCreateDocumentOnly() {
    // Create-new only by default; the system picker confirms any overwrite.
    assertTrue(SettingsFragment.createExportContract()
        instanceof ActivityResultContracts.CreateDocument);
  }
}
