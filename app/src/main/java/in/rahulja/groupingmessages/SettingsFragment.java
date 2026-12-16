package in.rahulja.groupingmessages;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.ViewModelProvider;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;
import androidx.preference.SwitchPreferenceCompat;
import in.rahulja.groupingmessages.data.backup.BackupRepository;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.SmsDao;
import in.rahulja.groupingmessages.training.SmsTrainer;
import in.rahulja.groupingmessages.ui.SettingsBackupController;
import in.rahulja.groupingmessages.vm.AppExecutors;
import in.rahulja.groupingmessages.vm.SettingsViewModel;

public class SettingsFragment extends PreferenceFragmentCompat {

  public static final String PREF_VERSION = "key_version";
  public static final String PREF_DEVELOPER = "key_developer";
  public static final String PREF_RESET_MODEL = "key_reset_model";
  public static final String PREF_DELETE_CAT = "key_reset_model_delete_cat";
  public static final String PREF_EXPORT_DB = "key_export_db";
  public static final String PREF_IMPORT_DB = "key_import_db";
  private SettingsBackupController backupController;
  private String versionSummary;
  private Preference versionPref;
  private String latestVersionUrl;
  private SettingsViewModel settingsViewModel;
  private Preference developerPref;
  private Preference resetModelPref;
  private Preference deleteCatPref;
  private Preference exportDbPref;
  private Preference importDbPref;
  private SwitchPreferenceCompat checkUpdatesPref;
  private ActivityResultLauncher<String> exportLauncher;
  private ActivityResultLauncher<String[]> importLauncher;

  @Override
  public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
    registerBackupLaunchers();
    // Migrate before SeekBar defaults dispatch persists the legacy default.
    SmsTrainer.migrateLegacyThreshold(
        PreferenceManager.getDefaultSharedPreferences(requireContext()));
    setPreferencesFromResource(R.xml.preferences, rootKey);
    initPreferenceView();
    updatePreferenceView();
    initVersionCheck();
  }

  /** Export is create-new only; the system picker confirms any overwrite. */
  static ActivityResultContracts.CreateDocument createExportContract() {
    return new ActivityResultContracts.CreateDocument("application/octet-stream");
  }

  private SettingsViewModel ensureSettingsViewModel() {
    if (settingsViewModel == null) {
      settingsViewModel = new ViewModelProvider(this).get(SettingsViewModel.class);
    }
    return settingsViewModel;
  }

  private SettingsBackupController ensureBackupController() {
    if (backupController == null) {
      backupController =
          new SettingsBackupController(
              requireContext().getApplicationContext(),
              ensureSettingsViewModel(),
              new BackupRepository(),
              new SettingsBackupController.Host() {
                @Override
                public void launchImportPicker() {
                  importLauncher.launch(
                      new String[] {
                        "application/octet-stream",
                        "application/x-sqlite3",
                        "application/vnd.sqlite3"
                      });
                }

                @Override
                public void launchExportPicker() {
                  exportLauncher.launch("grouping-messages-backup.db");
                }

                @Override
                public boolean isAdded() {
                  return SettingsFragment.this.isAdded();
                }

                @Override
                public void showToast(int resId) {
                  Toast.makeText(
                          SettingsFragment.this.requireContext().getApplicationContext(),
                          resId,
                          Toast.LENGTH_SHORT)
                      .show();
                }

                @Override
                public View dialogAnchor() {
                  return SettingsFragment.this.getView();
                }
              });
    }
    return backupController;
  }

  private void registerBackupLaunchers() {
    exportLauncher =
        registerForActivityResult(
            createExportContract(),
            uri -> {
              if (uri != null) {
                ensureBackupController().onExportUriPicked(uri);
              } else {
                ensureBackupController().onExportPickerCancelled();
              }
            });
    importLauncher =
        registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),
            uri -> {
              if (uri != null) {
                ensureBackupController().onImportUriPicked(uri);
              }
            });
  }

  private void initPreferenceView() {
    versionPref = findPreference(PREF_VERSION);
    developerPref = findPreference(PREF_DEVELOPER);
    resetModelPref = findPreference(PREF_RESET_MODEL);
    deleteCatPref = findPreference(PREF_DELETE_CAT);
    exportDbPref = findPreference(PREF_EXPORT_DB);
    importDbPref = findPreference(PREF_IMPORT_DB);
    checkUpdatesPref = findPreference(SettingsViewModel.PREF_CHECK_UPDATES);
  }

  private void updatePreferenceView() {
    // Re-finding is safe
    versionPref = findPreference(PREF_VERSION);
    if (versionSummary != null) {
      versionPref.setSummary(versionSummary);
    }
    developerPref = findPreference(PREF_DEVELOPER);
    resetModelPref = findPreference(PREF_RESET_MODEL);
    deleteCatPref = findPreference(PREF_DELETE_CAT);
    exportDbPref = findPreference(PREF_EXPORT_DB);
    importDbPref = findPreference(PREF_IMPORT_DB);
    checkUpdatesPref = findPreference(SettingsViewModel.PREF_CHECK_UPDATES);

    initializePreferenceListener();
  }

  private void initVersionCheck() {
    versionSummary = BuildConfig.VERSION_NAME;
    if (versionPref != null) {
      versionPref.setSummary(versionSummary);
    }
    settingsViewModel = ensureSettingsViewModel();
    settingsViewModel.getVersionState().observe(this, state -> applyVersionState(state));
    settingsViewModel.checkLatestVersion();
  }

  private void applyVersionState(SettingsViewModel.VersionState state) {
    if (!isAdded()) {
      return;
    }
    switch (state) {
      case UP_TO_DATE:
        latestVersionUrl = null;
        versionSummary =
            BuildConfig.VERSION_NAME + " " + getString(R.string.version_summary_latest);
        break;
      case OUTDATED:
        latestVersionUrl = settingsViewModel.getLatestVersionUrl();
        versionSummary =
            BuildConfig.VERSION_NAME
                + " "
                + "("
                + getString(R.string.version_summary_changed_latest)
                + SettingsViewModel.lastPathSegment(latestVersionUrl)
                + ")";
        break;
      case DISABLED:
        versionSummary =
            BuildConfig.VERSION_NAME + " " + getString(R.string.version_summary_check_disabled);
        break;
      case NETWORK_ERROR:
      case HTTP_ERROR:
      case PARSE_ERROR:
      case UNTRUSTED_URL:
      default:
        // legacy behavior: failed check leaves the plain version summary
        return;
    }
    if (versionPref != null) {
      versionPref.setSummary(versionSummary);
    }
    Log.d("GM/versionChecked", versionSummary);
  }

  private void initializePreferenceListener() {
    Log.d("GM/initPref", "Listener");

    initializePreferenceClickListener();
  }

  private void initializePreferenceClickListener() {
    initializeResetModelPreferenceClickListener();

    initializeDeleteCategoriesPreferenceClickListener();

    initializeVersionPreferenceClickListener();

    initializeUpdateCheckPreferenceListener();

    initializeDeveloperPreferenceClickListener();

    initializeExportDbPreferenceClickListener();

    initializeImportDbPreferenceClickListener();
  }

  private void initializeImportDbPreferenceClickListener() {
    importDbPref.setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener() {
          public boolean onPreferenceClick(Preference importDbPref) {
            importDbPreferenceClick(importDbPref);
            return true;
          }
        });
  }

  private void importDbPreferenceClick(Preference importDbPref) {
    Log.d("GM/importDbClick", importDbPref.toString());
    ensureBackupController().onImportPreferenceClicked();
  }

  /** Plaintext imports need an explicit post-classification warning confirm. */
  static boolean requiresPlaintextImportConfirmation(boolean encrypted) {
    return SettingsBackupController.requiresPlaintextImportConfirmation(encrypted);
  }

  static AlertDialog.Builder plaintextImportWarningBuilder(Context context, Runnable onConfirm) {
    return SettingsBackupController.plaintextImportWarningBuilder(context, onConfirm);
  }

  private void initializeExportDbPreferenceClickListener() {
    exportDbPref.setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener() {
          public boolean onPreferenceClick(Preference exportDbPref) {
            exportDbPreferenceClick(exportDbPref);
            return true;
          }
        });
  }

  private void exportDbPreferenceClick(Preference exportDbPref) {
    Log.d("GM/exportDbClick", exportDbPref.toString());
    ensureBackupController().onExportPreferenceClicked();
  }

  private void initializeDeleteCategoriesPreferenceClickListener() {
    deleteCatPref.setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener() {
          public boolean onPreferenceClick(Preference deleteCatPref) {
            deleteCategoriesPreferenceClick(deleteCatPref);
            return true;
          }
        });
  }

  private void deleteCategoriesPreferenceClick(Preference deleteCatPref) {
    Log.d("GM/developerClick", deleteCatPref.toString());

    AlertDialog.Builder builder = new AlertDialog.Builder(getActivity());

    builder.setTitle(R.string.reset_categories_title);
    builder.setMessage(R.string.reset_categories_warning);
    builder.setPositiveButton(
        "Yes",
        new DialogInterface.OnClickListener() {
          public void onClick(DialogInterface dialog, int which) {

            Context appContext = requireContext().getApplicationContext();
            AppExecutors.disk(() -> asyncDeleteCategories(appContext));
          }
        });
    builder.setNegativeButton(
        "No",
        new DialogInterface.OnClickListener() {
          public void onClick(DialogInterface dialog, int which) {
            // do nothing
          }
        });
    builder.show();
  }

  private void asyncDeleteCategories(Context appContext) {
    CategoryDao.deleteCategories(appContext);
    AppExecutors.main(
        new Runnable() {
          @Override
          public void run() {
            if (!isAdded()) {
              return;
            }
            Toast.makeText(appContext, R.string.reset_categories_completed, Toast.LENGTH_SHORT)
                .show();
          }
        });
  }

  private void initializeResetModelPreferenceClickListener() {
    resetModelPref.setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener() {
          public boolean onPreferenceClick(Preference resetModelPref) {
            resetModelPreferenceClick(resetModelPref);
            return true;
          }
        });
  }

  private void resetModelPreferenceClick(Preference resetModelPref) {
    Log.d("GM/resetModelClick", resetModelPref.toString());

    AlertDialog.Builder builder = new AlertDialog.Builder(getActivity());

    builder.setTitle(R.string.reset_model_title);
    builder.setMessage(R.string.reset_model_warning);
    builder.setPositiveButton(
        "Yes",
        new DialogInterface.OnClickListener() {
          public void onClick(DialogInterface dialog, int which) {

            Context appContext = requireContext().getApplicationContext();
            AppExecutors.disk(() -> asyncResetModel(appContext));
          }
        });
    builder.setNegativeButton(
        "No",
        new DialogInterface.OnClickListener() {
          public void onClick(DialogInterface dialog, int which) {
            // do nothing
          }
        });
    builder.show();
  }

  private void asyncResetModel(Context appContext) {
    SmsDao.deleteModel(appContext);
    AppExecutors.main(
        new Runnable() {
          @Override
          public void run() {
            if (!isAdded()) {
              return;
            }
            Toast.makeText(appContext, R.string.reset_model_completed, Toast.LENGTH_SHORT).show();
          }
        });
  }

  private void initializeDeveloperPreferenceClickListener() {
    developerPref.setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener() {
          public boolean onPreferenceClick(Preference developerPref) {
            Log.d("GM/developerClick", developerPref.toString());
            Intent intent =
                new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.developer_url)));
            startActivity(intent);
            return true;
          }
        });
  }

  private void initializeVersionPreferenceClickListener() {
    versionPref.setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener() {
          public boolean onPreferenceClick(Preference versionPref) {
            if (latestVersionUrl != null
                && SettingsViewModel.isTrustedReleaseUrl(latestVersionUrl)) {
              Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(latestVersionUrl));
              startActivity(intent);
            }
            Log.d("GM/versionClick", versionPref.toString());
            return true;
          }
        });
  }

  private void initializeUpdateCheckPreferenceListener() {
    if (checkUpdatesPref == null) {
      return;
    }
    checkUpdatesPref.setOnPreferenceChangeListener((preference, newValue) -> {
      settingsViewModel.checkLatestVersion(Boolean.TRUE.equals(newValue));
      return true;
    });
  }
}
