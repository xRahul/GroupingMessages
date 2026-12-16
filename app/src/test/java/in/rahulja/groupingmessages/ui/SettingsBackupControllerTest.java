package in.rahulja.groupingmessages.ui;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.app.Dialog;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.SavedStateHandle;
import in.rahulja.groupingmessages.R;
import in.rahulja.groupingmessages.data.backup.BackupRepository;
import in.rahulja.groupingmessages.data.backup.DatabaseBackup;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.SettingsViewModel;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ContentProviderController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SettingsBackupControllerTest {

  private static final long AWAIT_SECONDS = 10L;

  private Application app;
  private TestBackupProvider provider;
  private FakeHost host;
  private CapturingRepository repository;
  private SettingsViewModel viewModel;
  private SettingsBackupController controller;

  @Before
  public void setUp() {
    app = RuntimeEnvironment.getApplication();
    AppCompatActivity activity = Robolectric.buildActivity(AppCompatActivity.class).create().get();
    provider = new TestBackupProvider();
    ContentProviderController.of(provider).create(TestBackupProvider.AUTHORITY);
    host = new FakeHost(new View(activity));
    repository = new CapturingRepository();
    viewModel = new SettingsViewModel(app, new SavedStateHandle());
    controller = new SettingsBackupController(app, viewModel, repository, host);
  }

  @After
  public void tearDown() {
    if (provider != null) {
      provider.cleanup();
    }
  }

  @Test
  public void plaintextConfirmationBlocksImportUntilConfirmed() throws Exception {
    Uri uri = inputUri("plain.db");
    provider.setInput(uri, "SQLite format 3\u0000plain backup".getBytes(StandardCharsets.UTF_8));

    controller.onImportUriPicked(uri);
    drainDisk();

    AlertDialog confirm = latestAlertDialog();
    assertDialogMessage(confirm, R.string.import_plaintext_warning);
    assertEquals("importFrom must not run before plaintext confirm", 0, repository.importCalls);

    clickButton(confirm, DialogInterface.BUTTON_POSITIVE);
    drainDisk();

    assertEquals(1, repository.importCalls);
    assertNull(repository.importPassphraseAtCall);
    assertEquals(R.string.import_db_completed, host.lastToast());
  }

  @Test
  public void installedButCouldNotOpenMapsToSpecificToast() throws Exception {
    Uri uri = inputUri("installed.db");
    provider.setInput(uri, "SQLite format 3\u0000plain backup".getBytes(StandardCharsets.UTF_8));
    repository.importFailure =
        new DatabaseBackup.InstalledButCouldNotOpenException("installed", new RuntimeException());

    controller.onImportUriPicked(uri);
    drainDisk();
    clickButton(latestAlertDialog(), DialogInterface.BUTTON_POSITIVE);
    drainDisk();

    assertEquals(1, repository.importCalls);
    assertEquals(R.string.import_db_installed_but_could_not_open, host.lastToast());
    assertEquals(1, host.toasts.size());
  }

  @Test
  public void importPassphraseZeroedOnSuccess() throws Exception {
    Uri uri = inputUri("encrypted-success.db");
    provider.setInput(uri, "GMBK2payload".getBytes(StandardCharsets.UTF_8));
    startEncryptedImport(uri, "import-secret");
    drainDisk();

    assertEquals(1, repository.importCalls);
    assertEquals("import-secret", repository.importPassphraseAtCall);
    assertNotNull(repository.importPassphraseReference);
    assertArrayEquals(new char["import-secret".length()], repository.importPassphraseReference);
    assertEquals(R.string.import_db_completed, host.lastToast());
  }

  @Test
  public void importPassphraseZeroedOnFailure() throws Exception {
    Uri uri = inputUri("encrypted-failure.db");
    provider.setInput(uri, "GMBK2payload".getBytes(StandardCharsets.UTF_8));
    repository.importFailure = new IOException("wrong passphrase");
    startEncryptedImport(uri, "bad-secret");
    drainDisk();

    assertEquals(1, repository.importCalls);
    assertEquals("bad-secret", repository.importPassphraseAtCall);
    assertNotNull(repository.importPassphraseReference);
    assertArrayEquals(new char["bad-secret".length()], repository.importPassphraseReference);
    assertEquals(R.string.import_db_failed, host.lastToast());
  }

  @Test
  public void exportPlaintextDispatchesPlainExport() throws Exception {
    Uri output = inputUri("out-plain.db");
    viewModel.setPendingExportChoice(false, null);

    controller.onExportUriPicked(output);
    drainDisk();

    assertEquals(1, repository.plainExportCalls);
    assertEquals(0, repository.encryptedExportCalls);
    assertNull(repository.exportPassphraseReference);
    assertEquals(R.string.export_db_completed, host.lastToast());
  }

  @Test
  public void exportEncryptedDispatchesEncryptedExportAndZeroesPassphrase() throws Exception {
    Uri output = inputUri("out-encrypted.db");
    viewModel.setPendingExportChoice(true, "export-secret".toCharArray());

    controller.onExportUriPicked(output);
    drainDisk();

    assertEquals(0, repository.plainExportCalls);
    assertEquals(1, repository.encryptedExportCalls);
    assertEquals("export-secret", repository.exportPassphraseAtCall);
    assertNotNull(repository.exportPassphraseReference);
    assertArrayEquals(new char["export-secret".length()], repository.exportPassphraseReference);
    assertEquals(R.string.export_db_completed, host.lastToast());
  }

  @Test
  public void exportPassphraseZeroedOnFailure() throws Exception {
    Uri output = inputUri("out-failure.db");
    repository.exportFailure = new IOException("disk full");
    viewModel.setPendingExportChoice(true, "export-fail".toCharArray());

    controller.onExportUriPicked(output);
    drainDisk();

    assertEquals(1, repository.encryptedExportCalls);
    assertEquals("export-fail", repository.exportPassphraseAtCall);
    assertNotNull(repository.exportPassphraseReference);
    assertArrayEquals(new char["export-fail".length()], repository.exportPassphraseReference);
    assertEquals(R.string.export_db_failed, host.lastToast());
  }

  @Test
  public void lostPendingEncryptedChoiceAbortsWithoutPlaintextExport() throws Exception {
    viewModel.setPendingExportChoice(true, null);

    controller.onExportUriPicked(inputUri("lost-choice.db"));
    drainDisk();

    assertEquals(0, repository.plainExportCalls);
    assertEquals(0, repository.encryptedExportCalls);
    assertFalse(viewModel.hasPendingExportChoice());
    assertEquals(R.string.export_db_failed, host.lastToast());
  }

  @Test
  public void exportPickerCancelledClearsPendingChoice() {
    viewModel.setPendingExportChoice(true, "cancel-secret".toCharArray());

    controller.onExportPickerCancelled();

    assertFalse(viewModel.hasPendingExportChoice());
    assertEquals(0, repository.plainExportCalls);
    assertEquals(0, repository.encryptedExportCalls);
  }

  @Test
  public void preferenceClicksPromptBeforeLaunchingPickers() {
    controller.onImportPreferenceClicked();
    AlertDialog importDialog = latestAlertDialog();
    assertDialogMessage(importDialog, R.string.import_db_warning);
    assertEquals(0, host.importPickerLaunches);
    clickButton(importDialog, DialogInterface.BUTTON_POSITIVE);
    assertEquals(1, host.importPickerLaunches);

    controller.onExportPreferenceClicked();
    AlertDialog exportDialog = latestAlertDialog();
    assertDialogMessage(exportDialog, R.string.export_db_warning);
    assertEquals(0, host.exportPickerLaunches);
    clickButton(exportDialog, DialogInterface.BUTTON_POSITIVE);

    AlertDialog passphraseDialog = latestAlertDialog();
    assertDialogMessage(passphraseDialog, R.string.export_encrypt_message);
    EditText input = findEditText(passphraseDialog);
    assertNotNull(input);
    input.setText("");
    clickButton(passphraseDialog, DialogInterface.BUTTON_POSITIVE);

    assertEquals(1, host.exportPickerLaunches);
    assertTrue(viewModel.hasPendingExportChoice());
    assertFalse(viewModel.isPendingExportEncrypted());
  }

  private void startEncryptedImport(Uri uri, String passphrase) throws InterruptedException {
    controller.onImportUriPicked(uri);
    drainDisk();
    AlertDialog dialog = latestAlertDialog();
    assertDialogMessage(dialog, R.string.import_passphrase_message);
    EditText input = findEditText(dialog);
    assertNotNull(input);
    input.setText(passphrase);
    clickButton(dialog, DialogInterface.BUTTON_POSITIVE);
  }

  private void drainDisk() throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AppExecutors.disk(latch::countDown);
    assertTrue(
        "disk work did not finish within timeout", latch.await(AWAIT_SECONDS, TimeUnit.SECONDS));
    shadowOf(Looper.getMainLooper()).idle();
  }

  private Uri inputUri(String name) {
    return Uri.parse("content://" + TestBackupProvider.AUTHORITY + "/" + name);
  }

  private AlertDialog latestAlertDialog() {
    Dialog dialog = ShadowDialog.getLatestDialog();
    assertNotNull("Expected a dialog to be shown", dialog);
    assertTrue(
        "Expected AppCompat AlertDialog but got " + dialog.getClass(),
        dialog instanceof AlertDialog);
    AlertDialog alert = (AlertDialog) dialog;
    assertTrue("Expected latest dialog to be showing", alert.isShowing());
    return alert;
  }

  private void assertDialogMessage(AlertDialog dialog, int stringRes) {
    TextView message = dialog.findViewById(android.R.id.message);
    assertNotNull("Dialog has no message view", message);
    assertEquals(app.getString(stringRes), message.getText().toString());
  }

  private void clickButton(AlertDialog dialog, int which) {
    Button button = dialog.getButton(which);
    assertNotNull("Missing dialog button " + which, button);
    button.performClick();
    shadowOf(Looper.getMainLooper()).idle();
  }

  private static EditText findEditText(AlertDialog dialog) {
    View root = dialog.getWindow() == null ? null : dialog.getWindow().getDecorView();
    if (root == null) {
      root = dialog.findViewById(android.R.id.content);
    }
    return findEditText(root);
  }

  private static EditText findEditText(View view) {
    if (view instanceof EditText) {
      return (EditText) view;
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        EditText found = findEditText(group.getChildAt(i));
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }

  private static final class FakeHost implements SettingsBackupController.Host {
    private final View anchor;
    final List<Integer> toasts = new ArrayList<>();
    int importPickerLaunches;
    int exportPickerLaunches;

    FakeHost(View anchor) {
      this.anchor = anchor;
    }

    @Override
    public void launchImportPicker() {
      importPickerLaunches++;
    }

    @Override
    public void launchExportPicker() {
      exportPickerLaunches++;
    }

    @Override
    public boolean isAdded() {
      return true;
    }

    @Override
    public void showToast(int resId) {
      toasts.add(resId);
    }

    @Override
    public View dialogAnchor() {
      return anchor;
    }

    int lastToast() {
      return toasts.get(toasts.size() - 1);
    }
  }

  private static final class CapturingRepository extends BackupRepository {
    volatile int importCalls;
    volatile int plainExportCalls;
    volatile int encryptedExportCalls;
    volatile String importPassphraseAtCall;
    volatile char[] importPassphraseReference;
    volatile String exportPassphraseAtCall;
    volatile char[] exportPassphraseReference;
    volatile IOException importFailure;
    volatile IOException exportFailure;

    @Override
    public void importFrom(Context context, InputStream in, char[] passphrase) throws IOException {
      importCalls++;
      importPassphraseAtCall = passphrase == null ? null : new String(passphrase);
      importPassphraseReference = passphrase;
      if (importFailure != null) {
        throw importFailure;
      }
    }

    @Override
    public void exportTo(Context context, OutputStream out) throws IOException {
      plainExportCalls++;
      if (exportFailure != null) {
        throw exportFailure;
      }
    }

    @Override
    public void exportEncryptedTo(Context context, OutputStream out, char[] passphrase)
        throws IOException {
      encryptedExportCalls++;
      exportPassphraseAtCall = passphrase == null ? null : new String(passphrase);
      exportPassphraseReference = passphrase;
      if (exportFailure != null) {
        throw exportFailure;
      }
    }
  }

  public static class TestBackupProvider extends ContentProvider {
    public static final String AUTHORITY = "in.rahulja.groupingmessages.testbackupcontroller";

    private final Map<String, byte[]> inputs = new HashMap<>();
    private final List<File> tempFiles = new ArrayList<>();

    public synchronized void setInput(Uri uri, byte[] data) {
      inputs.put(uri.toString(), data.clone());
    }

    public synchronized void cleanup() {
      for (File file : tempFiles) {
        if (file != null && file.exists()) {
          file.delete();
        }
      }
      tempFiles.clear();
    }

    private synchronized File createTempFile(String kind) throws FileNotFoundException {
      try {
        File file = File.createTempFile("gm-settings-controller-" + kind + "-", ".tmp");
        tempFiles.add(file);
        return file;
      } catch (IOException e) {
        throw new FileNotFoundException("Could not create temp file: " + e.getMessage());
      }
    }

    private synchronized File newReadFile(Uri uri) throws FileNotFoundException {
      byte[] data = inputs.get(uri.toString());
      if (data == null) {
        throw new FileNotFoundException("No test input for " + uri);
      }
      File file = createTempFile("read");
      try {
        Files.write(file.toPath(), data);
      } catch (IOException e) {
        throw new FileNotFoundException("Could not stage test input: " + e.getMessage());
      }
      return file;
    }

    private synchronized File newWriteFile() throws FileNotFoundException {
      return createTempFile("write");
    }

    private static boolean isWriteMode(String mode) {
      return mode != null
          && (mode.contains("w") || mode.contains("a") || mode.contains("+") || mode.contains("t"));
    }

    @Override
    public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws FileNotFoundException {
      boolean write = isWriteMode(mode);
      File file = write ? newWriteFile() : newReadFile(uri);
      int flags =
          write
              ? ParcelFileDescriptor.MODE_READ_WRITE
                  | ParcelFileDescriptor.MODE_CREATE
                  | ParcelFileDescriptor.MODE_TRUNCATE
              : ParcelFileDescriptor.MODE_READ_ONLY;
      ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, flags);
      long length = write ? AssetFileDescriptor.UNKNOWN_LENGTH : file.length();
      return new AssetFileDescriptor(descriptor, 0, length);
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
      boolean write = isWriteMode(mode);
      File file = write ? newWriteFile() : newReadFile(uri);
      int flags =
          write
              ? ParcelFileDescriptor.MODE_READ_WRITE
                  | ParcelFileDescriptor.MODE_CREATE
                  | ParcelFileDescriptor.MODE_TRUNCATE
              : ParcelFileDescriptor.MODE_READ_ONLY;
      return ParcelFileDescriptor.open(file, flags);
    }

    @Override
    public boolean onCreate() {
      return true;
    }

    @Override
    public Cursor query(
        Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
      return null;
    }

    @Override
    public String getType(Uri uri) {
      return "application/octet-stream";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
      return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
      return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
      return 0;
    }
  }
}
