package in.rahulja.groupingmessages.ui;

import android.content.Context;
import android.content.DialogInterface;
import android.net.Uri;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import androidx.appcompat.app.AlertDialog;
import in.rahulja.groupingmessages.R;
import in.rahulja.groupingmessages.data.backup.BackupCrypto;
import in.rahulja.groupingmessages.data.backup.BackupRepository;
import in.rahulja.groupingmessages.data.backup.DatabaseBackup;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.SettingsViewModel;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

/** Single owner of Settings backup import/export dialogs, picker results, disk work and toasts. */
public final class SettingsBackupController {

  public interface Host {
    void launchImportPicker();

    void launchExportPicker();

    boolean isAdded();

    void showToast(int resId);

    View dialogAnchor();
  }

  private final Context appContext;
  private final SettingsViewModel settingsViewModel;
  private final BackupRepository backupRepository;
  private final Host host;

  public SettingsBackupController(
      Context appContext,
      SettingsViewModel settingsViewModel,
      BackupRepository backupRepository,
      Host host) {
    this.appContext = appContext;
    this.settingsViewModel = settingsViewModel;
    this.backupRepository = backupRepository;
    this.host = host;
  }

  public void onImportPreferenceClicked() {
    AlertDialog.Builder builder = new AlertDialog.Builder(dialogContext());

    builder.setTitle(R.string.import_db_title);
    builder.setMessage(R.string.import_db_warning);
    builder.setPositiveButton(
        R.string.yes,
        new DialogInterface.OnClickListener() {
          public void onClick(DialogInterface dialog, int which) {
            host.launchImportPicker();
          }
        });
    builder.setNegativeButton(
        R.string.no,
        new DialogInterface.OnClickListener() {
          public void onClick(DialogInterface dialog, int which) {
            // do nothing
          }
        });
    builder.show();
  }

  /** Plaintext imports need an explicit post-classification warning confirm. */
  public static boolean requiresPlaintextImportConfirmation(boolean encrypted) {
    return !encrypted;
  }

  public static AlertDialog.Builder plaintextImportWarningBuilder(
      Context context, Runnable onConfirm) {
    return new AlertDialog.Builder(context)
        .setTitle(R.string.import_plaintext_title)
        .setMessage(R.string.import_plaintext_warning)
        .setPositiveButton(
            R.string.import_plaintext_confirm,
            (dialog, which) -> {
              if (onConfirm != null) {
                onConfirm.run();
              }
            })
        .setNegativeButton(android.R.string.cancel, null)
        .setCancelable(false);
  }

  public void onImportUriPicked(Uri uri) {
    asyncImportDb(uri);
  }

  private void promptPlaintextImportConfirmation(Uri uri) {
    plaintextImportWarningBuilder(dialogContext(), () -> asyncImportDb(uri, null)).show();
  }

  private void asyncImportDb(Uri uri) {
    AppExecutors.disk(() -> {
      boolean encrypted;
      try (InputStream in = appContext.getContentResolver().openInputStream(uri)) {
        if (in == null) {
          throw new java.io.IOException("Could not open the selected file");
        }
        encrypted = BackupCrypto.isEncrypted(in);
      } catch (Exception e) {
        Log.e("GM/importDb", Log.getStackTraceString(e));
        AppExecutors.main(() -> {
          if (host.isAdded()) {
            host.showToast(R.string.import_db_failed);
          }
        });
        return;
      }
      AppExecutors.main(() -> {
        if (!host.isAdded()) {
          return;
        }
        if (encrypted) {
          promptImportPassphrase(uri);
        } else if (requiresPlaintextImportConfirmation(encrypted)) {
          promptPlaintextImportConfirmation(uri);
        } else {
          asyncImportDb(uri, null);
        }
      });
    });
  }

  private void promptImportPassphrase(Uri uri) {
    Context context = dialogContext();
    EditText input = new EditText(context);
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    input.setHint(R.string.import_passphrase_hint);
    new AlertDialog.Builder(context)
        .setTitle(R.string.import_passphrase_title)
        .setMessage(R.string.import_passphrase_message)
        .setView(input)
        .setPositiveButton(
            R.string.ok,
            (dialog, which) -> asyncImportDb(uri, input.getText().toString().toCharArray()))
        .setNegativeButton(R.string.cancel, null)
        .show();
  }

  private void asyncImportDb(Uri uri, char[] passphrase) {
    AppExecutors.disk(() -> {
      try (InputStream in = appContext.getContentResolver().openInputStream(uri)) {
        if (in == null) {
          throw new java.io.IOException("Could not open the selected file");
        }
        backupRepository.importFrom(appContext, in, passphrase);
      } catch (Exception e) {
        Log.e("GM/importDb", Log.getStackTraceString(e));
        boolean installedButCouldNotOpen =
            e instanceof DatabaseBackup.InstalledButCouldNotOpenException;
        AppExecutors.main(() -> {
          if (host.isAdded()) {
            host.showToast(
                installedButCouldNotOpen
                    ? R.string.import_db_installed_but_could_not_open
                    : R.string.import_db_failed);
          }
        });
        return;
      } finally {
        if (passphrase != null) {
          Arrays.fill(passphrase, '\0');
        }
      }
      AppExecutors.main(() -> {
        if (!host.isAdded()) {
          return;
        }
        host.showToast(R.string.import_db_completed);
      });
    });
  }

  public void onExportPreferenceClicked() {
    AlertDialog.Builder builder = new AlertDialog.Builder(dialogContext());

    builder.setTitle(R.string.export_db_title);
    builder.setMessage(R.string.export_db_warning);
    builder.setPositiveButton(
        R.string.yes,
        new DialogInterface.OnClickListener() {
          public void onClick(DialogInterface dialog, int which) {
            promptExportPassphrase();
          }
        });
    builder.setNegativeButton(
        R.string.no,
        new DialogInterface.OnClickListener() {
          public void onClick(DialogInterface dialog, int which) {
            // do nothing
          }
        });
    builder.show();
  }

  private void promptExportPassphrase() {
    Context context = dialogContext();
    EditText input = new EditText(context);
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    input.setHint(R.string.export_passphrase_hint);
    new AlertDialog.Builder(context)
        .setTitle(R.string.export_encrypt_title)
        .setMessage(R.string.export_encrypt_message)
        .setView(input)
        .setPositiveButton(
            R.string.ok,
            (dialog, which) -> {
              String value = input.getText().toString();
              settingsViewModel.setPendingExportChoice(
                  !value.isEmpty(), value.isEmpty() ? null : value.toCharArray());
              host.launchExportPicker();
            })
        .setNegativeButton(R.string.cancel, null)
        .show();
  }

  public void onExportPickerCancelled() {
    settingsViewModel.clearPendingExportChoice();
  }

  public void onExportUriPicked(Uri uri) {
    asyncExportDb(uri);
  }

  private void asyncExportDb(Uri uri) {
    char[] passphrase;
    try {
      passphrase = settingsViewModel.consumePendingExportPassphrase();
    } catch (IllegalStateException lostPassphrase) {
      // Chosen-encrypted export whose passphrase was lost: abort, never plaintext.
      Log.e("GM/exportDb", Log.getStackTraceString(lostPassphrase));
      AppExecutors.main(() -> {
        if (host.isAdded()) {
          host.showToast(R.string.export_db_failed);
        }
      });
      return;
    }
    AppExecutors.disk(() -> {
      try (OutputStream out = appContext.getContentResolver().openOutputStream(uri)) {
        if (out == null) {
          throw new java.io.IOException("Could not open the selected file");
        }
        if (passphrase != null && passphrase.length > 0) {
          backupRepository.exportEncryptedTo(appContext, out, passphrase);
        } else {
          backupRepository.exportTo(appContext, out);
        }
      } catch (Exception e) {
        Log.e("GM/exportDb", Log.getStackTraceString(e));
        AppExecutors.main(() -> {
          if (host.isAdded()) {
            host.showToast(R.string.export_db_failed);
          }
        });
        return;
      } finally {
        if (passphrase != null) {
          Arrays.fill(passphrase, '\0');
        }
      }
      AppExecutors.main(() -> {
        if (!host.isAdded()) {
          return;
        }
        host.showToast(R.string.export_db_completed);
      });
    });
  }

  private Context dialogContext() {
    View anchor = host.dialogAnchor();
    return anchor != null ? anchor.getContext() : appContext;
  }
}
