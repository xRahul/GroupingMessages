package in.rahulja.groupingmessages;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.Intent;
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
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;
import in.rahulja.groupingmessages.data.backup.BackupCrypto;
import in.rahulja.groupingmessages.data.backup.DatabaseBackup;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.ConfigDao;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.SettingsViewModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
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
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ContentProviderController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;

/**
 * A2 black-box characterization of the SettingsFragment backup flows: legacy confirm before SAF
 * launch, plaintext two-step confirmation, encrypted passphrase handling, export payload validity,
 * fresh encryption randomness and observed toast texts.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SettingsBackupFlowTest {

  private static final String PROBE_KEY = "settings_backup_probe_key";
  private static final String LIVE_VALUE = "live-before";
  private static final char[] PASSPHRASE = "correct horse battery staple".toCharArray();
  private static final String EXPORT_BACKUP_NAME = "grouping-messages-backup.db";
  // GMBK2 header: magic(5) + iterations(4) + total length(8) = 17.
  private static final int SALT_OFFSET = 17;
  private static final int SALT_LENGTH = 16;
  private static final int IV_OFFSET = SALT_OFFSET + SALT_LENGTH;
  private static final int IV_LENGTH = 12;
  private static final int V2_HEADER_LENGTH = IV_OFFSET + IV_LENGTH;

  private Application app;
  private ActivityController<SettingsActivity> controller;
  private SettingsActivity activity;
  private SettingsFragment fragment;
  private BackupProvider provider;

  @Before
  public void setUp() throws Exception {
    app = RuntimeEnvironment.getApplication();
    resetDatabaseSingleton();
    AppDatabase.get(app);
    ConfigDao.put(app, PROBE_KEY, LIVE_VALUE);
    PreferenceManager.getDefaultSharedPreferences(app)
        .edit()
        .putBoolean(SettingsViewModel.PREF_CHECK_UPDATES, false)
        .commit();

    provider = new BackupProvider();
    ContentProviderController.of(provider).create(BackupProvider.AUTHORITY);

    controller =
        Robolectric.buildActivity(SettingsActivity.class).create().start().resume().visible();
    activity = controller.get();
    activity.getSupportFragmentManager().executePendingTransactions();
    shadowOf(Looper.getMainLooper()).idle();
    fragment =
        (SettingsFragment)
            activity.getSupportFragmentManager().findFragmentById(R.id.settings_container);
    assertNotNull(fragment);
    assertTrue(activity instanceof androidx.appcompat.app.AppCompatActivity);
  }

  @After
  public void tearDown() {
    if (provider != null) {
      provider.deleteTemporaryFiles();
    }
  }

  private static void resetDatabaseSingleton() throws Exception {
    java.lang.reflect.Field f = DatabaseHelper.class.getDeclaredField("sInstance");
    f.setAccessible(true);
    DatabaseHelper instance = (DatabaseHelper) f.get(null);
    if (instance != null) {
      instance.close();
      f.set(null, null);
    }
  }

  private String probeValue() {
    return ConfigDao.getValue(app, PROBE_KEY);
  }

  private byte[] buildPlainBackupContaining(String value) throws Exception {
    ConfigDao.put(app, PROBE_KEY, value);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    DatabaseBackup.exportTo(app, out);
    ConfigDao.put(app, PROBE_KEY, LIVE_VALUE);
    return out.toByteArray();
  }

  private byte[] encryptBackup(byte[] plain) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BackupCrypto.encrypt(new ByteArrayInputStream(plain), out, PASSPHRASE);
    return out.toByteArray();
  }

  private Uri inputUri(String name) {
    return Uri.parse("content://" + BackupProvider.AUTHORITY + "/" + name);
  }

  private void clickPreference(String key) {
    Preference preference = fragment.findPreference(key);
    assertNotNull("Preference missing: " + key, preference);
    preference.performClick();
    shadowOf(Looper.getMainLooper()).idle();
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

  private void assertButtonText(AlertDialog dialog, int which, int stringRes) {
    Button button = dialog.getButton(which);
    assertNotNull("Missing dialog button " + which, button);
    assertEquals(app.getString(stringRes), button.getText().toString());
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

  private void drainDiskToCompletion() throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AppExecutors.disk(latch::countDown);
    assertTrue("Disk work did not finish within timeout", latch.await(30, TimeUnit.SECONDS));
    shadowOf(Looper.getMainLooper()).idle();
  }

  private ShadowActivity.IntentForResult popPickerRequest(String expectedAction) {
    ShadowActivity.IntentForResult started = shadowOf(activity).getNextStartedActivityForResult();
    assertNotNull("Expected SAF picker launch", started);
    assertEquals(expectedAction, started.intent.getAction());
    return started;
  }

  private void dispatchUriResult(int requestCode, Uri uri) {
    Intent data = new Intent();
    data.setData(uri);
    boolean dispatched =
        activity.getActivityResultRegistry().dispatchResult(requestCode, Activity.RESULT_OK, data);
    assertTrue("ActivityResultRegistry unknown request code " + requestCode, dispatched);
    shadowOf(Looper.getMainLooper()).idle();
  }

  private void launchImportAndClassify(Uri uri) throws InterruptedException {
    clickPreference(SettingsFragment.PREF_IMPORT_DB);
    AlertDialog legacyConfirm = latestAlertDialog();
    assertDialogMessage(legacyConfirm, R.string.import_db_warning);
    assertButtonText(legacyConfirm, DialogInterface.BUTTON_POSITIVE, R.string.yes);
    assertButtonText(legacyConfirm, DialogInterface.BUTTON_NEGATIVE, R.string.no);
    clickButton(legacyConfirm, DialogInterface.BUTTON_POSITIVE);
    ShadowActivity.IntentForResult started = popPickerRequest(Intent.ACTION_OPEN_DOCUMENT);
    dispatchUriResult(started.requestCode, uri);
    drainDiskToCompletion();
  }

  private byte[] exportThroughPicker(String passphrase, Uri outputUri)
      throws IOException, InterruptedException {
    ShadowToast.reset();
    clickPreference(SettingsFragment.PREF_EXPORT_DB);
    AlertDialog exportWarning = latestAlertDialog();
    assertDialogMessage(exportWarning, R.string.export_db_warning);
    assertButtonText(exportWarning, DialogInterface.BUTTON_POSITIVE, R.string.yes);
    assertButtonText(exportWarning, DialogInterface.BUTTON_NEGATIVE, R.string.no);
    clickButton(exportWarning, DialogInterface.BUTTON_POSITIVE);

    AlertDialog encryptDialog = latestAlertDialog();
    assertDialogMessage(encryptDialog, R.string.export_encrypt_message);
    EditText input = findEditText(encryptDialog);
    assertNotNull("Passphrase input missing", input);
    assertEquals(app.getString(R.string.export_passphrase_hint), input.getHint().toString());
    input.setText(passphrase);
    clickButton(encryptDialog, DialogInterface.BUTTON_POSITIVE);

    ShadowActivity.IntentForResult started = popPickerRequest(Intent.ACTION_CREATE_DOCUMENT);
    assertEquals("application/octet-stream", started.intent.getType());
    assertEquals(EXPORT_BACKUP_NAME, started.intent.getStringExtra(Intent.EXTRA_TITLE));

    int outputIndex = provider.getOutputCount();
    dispatchUriResult(started.requestCode, outputUri);
    drainDiskToCompletion();
    assertEquals(outputIndex + 1, provider.getOutputCount());
    assertEquals(app.getString(R.string.export_db_completed), ShadowToast.getTextOfLatestToast());
    return provider.outputBytes(outputIndex);
  }

  @Test
  public void legacyImportConfirmGuardsSafLaunch() {
    clickPreference(SettingsFragment.PREF_IMPORT_DB);
    AlertDialog confirm = latestAlertDialog();
    assertDialogMessage(confirm, R.string.import_db_warning);
    assertButtonText(confirm, DialogInterface.BUTTON_POSITIVE, R.string.yes);
    assertButtonText(confirm, DialogInterface.BUTTON_NEGATIVE, R.string.no);
    assertNull(
        "Picker must not launch before legacy confirmation",
        shadowOf(activity).peekNextStartedActivityForResult());
    assertEquals(0, provider.getReadOpenCount());

    clickButton(confirm, DialogInterface.BUTTON_NEGATIVE);
    assertNull(
        "Cancel must not launch the picker", shadowOf(activity).peekNextStartedActivityForResult());

    clickPreference(SettingsFragment.PREF_IMPORT_DB);
    AlertDialog reopened = latestAlertDialog();
    clickButton(reopened, DialogInterface.BUTTON_POSITIVE);
    ShadowActivity.IntentForResult started = popPickerRequest(Intent.ACTION_OPEN_DOCUMENT);
    assertEquals("*/*", started.intent.getType());
    assertArrayEquals(
        new String[] {
          "application/octet-stream", "application/x-sqlite3", "application/vnd.sqlite3"
        },
        started.intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));
  }

  @Test
  public void plaintextImportConfirmationBlocksDbChangeUntilConfirmThenImports() throws Exception {
    Uri uri = inputUri("plain.db");
    provider.setInput(uri, buildPlainBackupContaining("imported-plaintext"));

    launchImportAndClassify(uri);
    AlertDialog plaintextDialog = latestAlertDialog();
    assertDialogMessage(plaintextDialog, R.string.import_plaintext_warning);
    assertButtonText(
        plaintextDialog, DialogInterface.BUTTON_POSITIVE, R.string.import_plaintext_confirm);
    assertTrue(plaintextDialog.getButton(DialogInterface.BUTTON_NEGATIVE) != null);
    assertEquals(
        "Plaintext import must not change DB before confirmation", LIVE_VALUE, probeValue());
    assertEquals(1, provider.getReadOpenCount());

    ShadowToast.reset();
    clickButton(plaintextDialog, DialogInterface.BUTTON_POSITIVE);
    drainDiskToCompletion();
    AppDatabase.get(app);
    assertEquals("imported-plaintext", probeValue());
    assertEquals(
        "Classification and import must each open fresh descriptors",
        2,
        provider.getReadOpenCount());
    assertEquals(app.getString(R.string.import_db_completed), ShadowToast.getTextOfLatestToast());
  }

  @Test
  public void encryptedImportPromptsAndWrongPassphraseLeavesDbUnchanged() throws Exception {
    Uri uri = inputUri("encrypted-wrong.db");
    provider.setInput(uri, encryptBackup(buildPlainBackupContaining("imported-encrypted")));

    launchImportAndClassify(uri);
    AlertDialog passphraseDialog = latestAlertDialog();
    assertDialogMessage(passphraseDialog, R.string.import_passphrase_message);
    assertButtonText(passphraseDialog, DialogInterface.BUTTON_POSITIVE, R.string.ok);
    EditText input = findEditText(passphraseDialog);
    assertNotNull("Passphrase input missing", input);
    assertEquals(app.getString(R.string.import_passphrase_hint), input.getHint().toString());

    input.setText("wrong passphrase");
    ShadowToast.reset();
    clickButton(passphraseDialog, DialogInterface.BUTTON_POSITIVE);
    drainDiskToCompletion();
    AppDatabase.get(app);
    assertEquals("Wrong passphrase must leave live DB unchanged", LIVE_VALUE, probeValue());
    assertEquals(app.getString(R.string.import_db_failed), ShadowToast.getTextOfLatestToast());
    assertEquals(2, provider.getReadOpenCount());
  }

  @Test
  public void encryptedImportEmptyPassphraseLeavesDbUnchanged() throws Exception {
    Uri uri = inputUri("encrypted-empty.db");
    provider.setInput(uri, encryptBackup(buildPlainBackupContaining("imported-encrypted")));

    launchImportAndClassify(uri);
    AlertDialog passphraseDialog = latestAlertDialog();
    assertDialogMessage(passphraseDialog, R.string.import_passphrase_message);
    EditText input = findEditText(passphraseDialog);
    assertNotNull("Passphrase input missing", input);
    assertEquals("", input.getText().toString());

    ShadowToast.reset();
    clickButton(passphraseDialog, DialogInterface.BUTTON_POSITIVE);
    drainDiskToCompletion();
    AppDatabase.get(app);
    assertEquals("Empty passphrase must leave live DB unchanged", LIVE_VALUE, probeValue());
    assertEquals(app.getString(R.string.import_db_failed), ShadowToast.getTextOfLatestToast());
    assertEquals(2, provider.getReadOpenCount());
  }

  @Test
  public void encryptedImportCorrectPassphraseImports() throws Exception {
    Uri uri = inputUri("encrypted-correct.db");
    provider.setInput(uri, encryptBackup(buildPlainBackupContaining("imported-encrypted")));

    launchImportAndClassify(uri);
    AlertDialog passphraseDialog = latestAlertDialog();
    assertDialogMessage(passphraseDialog, R.string.import_passphrase_message);
    EditText input = findEditText(passphraseDialog);
    assertNotNull("Passphrase input missing", input);
    input.setText(new String(PASSPHRASE));

    ShadowToast.reset();
    clickButton(passphraseDialog, DialogInterface.BUTTON_POSITIVE);
    drainDiskToCompletion();
    AppDatabase.get(app);
    assertEquals("imported-encrypted", probeValue());
    assertEquals(2, provider.getReadOpenCount());
    assertEquals(app.getString(R.string.import_db_completed), ShadowToast.getTextOfLatestToast());
  }

  @Test
  public void plaintextExportWritesValidImportableBackup() throws Exception {
    ConfigDao.put(app, PROBE_KEY, "export-plaintext-value");
    byte[] exported = exportThroughPicker("", inputUri("export-plain.db"));

    assertTrue(exported.length > 100);
    assertEquals("SQLite format 3\u0000", new String(exported, 0, 16, StandardCharsets.US_ASCII));
    assertFalse(BackupCrypto.isEncrypted(new ByteArrayInputStream(exported)));

    ConfigDao.put(app, PROBE_KEY, "mutated-after-plaintext-export");
    DatabaseBackup.importFrom(app, new ByteArrayInputStream(exported), null);
    AppDatabase.get(app);
    assertEquals("export-plaintext-value", probeValue());
  }

  @Test
  public void encryptedExportWritesDecryptablePayloadWithFreshSaltAndIv() throws Exception {
    ConfigDao.put(app, PROBE_KEY, "export-encrypted-value");
    Uri outputUri = inputUri("export-encrypted.db");
    String passphrase = new String(PASSPHRASE);

    byte[] first = exportThroughPicker(passphrase, outputUri);
    byte[] second = exportThroughPicker(passphrase, outputUri);

    assertEquals("GMBK2", new String(first, 0, 5, StandardCharsets.US_ASCII));
    assertEquals("GMBK2", new String(second, 0, 5, StandardCharsets.US_ASCII));
    assertTrue(BackupCrypto.isEncrypted(new ByteArrayInputStream(first)));
    assertTrue(BackupCrypto.isEncrypted(new ByteArrayInputStream(second)));
    assertTrue(first.length > V2_HEADER_LENGTH);
    assertTrue(second.length > V2_HEADER_LENGTH);

    byte[] salt1 = Arrays.copyOfRange(first, SALT_OFFSET, SALT_OFFSET + SALT_LENGTH);
    byte[] salt2 = Arrays.copyOfRange(second, SALT_OFFSET, SALT_OFFSET + SALT_LENGTH);
    byte[] iv1 = Arrays.copyOfRange(first, IV_OFFSET, IV_OFFSET + IV_LENGTH);
    byte[] iv2 = Arrays.copyOfRange(second, IV_OFFSET, IV_OFFSET + IV_LENGTH);
    assertFalse("Each encrypted export must use a fresh salt", Arrays.equals(salt1, salt2));
    assertFalse("Each encrypted export must use a fresh IV", Arrays.equals(iv1, iv2));

    ConfigDao.put(app, PROBE_KEY, "mutated-after-encrypted-export");
    DatabaseBackup.importFrom(app, new ByteArrayInputStream(first), PASSPHRASE);
    AppDatabase.get(app);
    assertEquals("export-encrypted-value", probeValue());
  }

  /**
   * Test ContentProvider serving fresh read descriptors per open and capturing every written
   * descriptor into its own file. Robolectric attaches and registers it via
   * ContentProviderController.
   */
  public static class BackupProvider extends ContentProvider {

    public static final String AUTHORITY = "in.rahulja.groupingmessages.testbackup";

    private final Map<String, byte[]> inputs = new HashMap<>();
    private final List<File> outputs = new ArrayList<>();
    private final List<File> tempFiles = new ArrayList<>();
    private int readOpenCount;
    private int writeOpenCount;

    public synchronized void setInput(Uri uri, byte[] data) {
      inputs.put(uri.toString(), data.clone());
    }

    public synchronized int getReadOpenCount() {
      return readOpenCount;
    }

    public synchronized int getOutputCount() {
      return outputs.size();
    }

    public synchronized byte[] outputBytes(int index) throws IOException {
      return Files.readAllBytes(outputs.get(index).toPath());
    }

    public synchronized void deleteTemporaryFiles() {
      for (File file : tempFiles) {
        if (file != null && file.exists()) {
          file.delete();
        }
      }
      tempFiles.clear();
    }

    private File createTempFile(String kind) throws FileNotFoundException {
      try {
        File file = File.createTempFile("gm-settings-backup-" + kind + "-", ".tmp");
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
      readOpenCount++;
      File file = createTempFile("read");
      try {
        Files.write(file.toPath(), data);
      } catch (IOException e) {
        throw new FileNotFoundException("Could not stage test input: " + e.getMessage());
      }
      return file;
    }

    private synchronized File newWriteFile() throws FileNotFoundException {
      writeOpenCount++;
      File file = createTempFile("write");
      outputs.add(file);
      return file;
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
