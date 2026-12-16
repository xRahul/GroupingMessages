package in.rahulja.groupingmessages.vm;

import android.app.Application;
import android.net.Uri;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.SavedStateHandle;
import androidx.preference.PreferenceManager;
import in.rahulja.groupingmessages.BuildConfig;
import in.rahulja.groupingmessages.R;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;

public class SettingsViewModel extends AndroidViewModel {

  public enum VersionState {
    UP_TO_DATE,
    OUTDATED,
    DISABLED,
    NETWORK_ERROR,
    HTTP_ERROR,
    PARSE_ERROR,
    UNTRUSTED_URL
  }

  public static final String PREF_CHECK_UPDATES = "key_check_updates";
  public static final int CONNECT_TIMEOUT_MS = 5000;
  public static final int READ_TIMEOUT_MS = 5000;
  public static final String ALLOWED_REDIRECT_SCHEME = "https";
  public static final String ALLOWED_REDIRECT_HOST = "github.com";
  public static final String ALLOWED_REDIRECT_PATH_PREFIX =
      "/xRahul/GroupingMessages/releases/tag/";
  public static final String ALLOWED_UPDATE_ENDPOINT_PATH =
      "/xRahul/GroupingMessages/releases/latest";

  static class UntrustedRedirectException extends IOException {
    UntrustedRedirectException(String message) {
      super(message);
    }
  }

  static class HttpStatusException extends IOException {
    final int statusCode;

    HttpStatusException(int statusCode) {
      super("HTTP " + statusCode);
      this.statusCode = statusCode;
    }
  }

  private static final String KEY_PENDING_EXPORT_CHOICE = "pending_export_choice";
  private static final String KEY_PENDING_EXPORT_ENCRYPTED = "pending_export_encrypted";
  private static final String KEY_PENDING_EXPORT_PASSPHRASE = "pending_export_passphrase";

  private final MutableLiveData<VersionState> versionState = new MutableLiveData<>();
  private final SavedStateHandle savedStateHandle;
  private String latestVersionUrl;

  public SettingsViewModel(@NonNull Application application) {
    this(application, new SavedStateHandle());
  }

  public SettingsViewModel(
      @NonNull Application application, @NonNull SavedStateHandle savedStateHandle) {
    super(application);
    this.savedStateHandle = savedStateHandle;
  }

  /**
   * Records the user's export encryption choice (and passphrase when encrypted) in saved state, so
   * it survives rotation/process death during the SAF picker.
   */
  public void setPendingExportChoice(boolean encrypted, char[] passphrase) {
    savedStateHandle.set(KEY_PENDING_EXPORT_CHOICE, Boolean.TRUE);
    savedStateHandle.set(KEY_PENDING_EXPORT_ENCRYPTED, encrypted);
    if (passphrase != null && passphrase.length > 0) {
      savedStateHandle.set(KEY_PENDING_EXPORT_PASSPHRASE, new String(passphrase));
    } else {
      savedStateHandle.remove(KEY_PENDING_EXPORT_PASSPHRASE);
    }
  }

  public boolean hasPendingExportChoice() {
    return Boolean.TRUE.equals(savedStateHandle.get(KEY_PENDING_EXPORT_CHOICE));
  }

  public boolean isPendingExportEncrypted() {
    return hasPendingExportChoice()
        && Boolean.TRUE.equals(savedStateHandle.get(KEY_PENDING_EXPORT_ENCRYPTED));
  }

  /** Pending export passphrase, or null when none was recorded (lost/plaintext). */
  public char[] getPendingExportPassphrase() {
    String passphrase = savedStateHandle.get(KEY_PENDING_EXPORT_PASSPHRASE);
    return passphrase == null ? null : passphrase.toCharArray();
  }

  /**
   * One-shot consumption of the pending choice when the picker returns. Returns the passphrase for
   * an encrypted choice, null for a plaintext choice or no pending choice. An encrypted choice
   * whose passphrase was lost throws {@link IllegalStateException} so callers abort instead of
   * exporting plaintext.
   */
  public char[] consumePendingExportPassphrase() {
    if (!hasPendingExportChoice()) {
      return null;
    }
    boolean encrypted = isPendingExportEncrypted();
    char[] passphrase = getPendingExportPassphrase();
    clearPendingExportChoice();
    if (encrypted && (passphrase == null || passphrase.length == 0)) {
      throw new IllegalStateException(
          "Encrypted export passphrase was lost; refusing plaintext export");
    }
    return passphrase;
  }

  public void clearPendingExportChoice() {
    savedStateHandle.remove(KEY_PENDING_EXPORT_CHOICE);
    savedStateHandle.remove(KEY_PENDING_EXPORT_ENCRYPTED);
    savedStateHandle.remove(KEY_PENDING_EXPORT_PASSPHRASE);
  }

  public LiveData<VersionState> getVersionState() {
    return versionState;
  }

  /** Latest release page URL when the check ended OUTDATED, else null. */
  public String getLatestVersionUrl() {
    return latestVersionUrl;
  }

  public LiveData<VersionState> checkLatestVersion() {
    boolean enabled =
        PreferenceManager.getDefaultSharedPreferences(getApplication())
            .getBoolean(PREF_CHECK_UPDATES, false);
    return checkLatestVersion(enabled);
  }

  public LiveData<VersionState> checkLatestVersion(boolean enabled) {
    if (!enabled) {
      latestVersionUrl = null;
      versionState.setValue(VersionState.DISABLED);
      return versionState;
    }
    AppExecutors.network(() -> {
      VersionState result = fetchLatestVersion();
      AppExecutors.main(() -> versionState.setValue(result));
    });
    return versionState;
  }

  public VersionState fetchLatestVersion() {
    HttpURLConnection connection = null;
    try {
      URL url = new URL(getApplication().getString(R.string.latest_release_url));
      if (!isAllowedUpdateEndpoint(url.toString())) {
        latestVersionUrl = null;
        return VersionState.UNTRUSTED_URL;
      }
      connection = openConnection(url);
      String secondUrl = resolveRedirect(connection);
      Log.d("GM/updateUrl", secondUrl);
      if (!isTrustedReleaseUrl(secondUrl)) {
        latestVersionUrl = null;
        return VersionState.UNTRUSTED_URL;
      }
      String tag = lastPathSegment(secondUrl);
      if (tag != null && tag.startsWith("v")) {
        tag = tag.substring(1);
      }
      if (BuildConfig.VERSION_NAME.equals(tag)) {
        latestVersionUrl = null;
        return VersionState.UP_TO_DATE;
      }
      latestVersionUrl = secondUrl;
      return VersionState.OUTDATED;
    } catch (UntrustedRedirectException e) {
      Log.e("GM/SettingsViewModel", "version check failed: " + e);
      latestVersionUrl = null;
      return VersionState.UNTRUSTED_URL;
    } catch (HttpStatusException e) {
      Log.e("GM/SettingsViewModel", "version check failed: " + e);
      latestVersionUrl = null;
      return VersionState.HTTP_ERROR;
    } catch (IOException e) {
      Log.e("GM/SettingsViewModel", "version check failed: " + e);
      latestVersionUrl = null;
      return VersionState.NETWORK_ERROR;
    } catch (Exception e) {
      Log.e("GM/SettingsViewModel", "version check failed: " + e);
      latestVersionUrl = null;
      return VersionState.PARSE_ERROR;
    } finally {
      if (connection != null) {
        connection.disconnect();
      }
    }
  }

  public HttpURLConnection openConnection(URL url) throws IOException {
    return (HttpURLConnection) url.openConnection();
  }

  static String resolveRedirect(HttpURLConnection connection) throws IOException {
    connection.setInstanceFollowRedirects(false);
    connection.setRequestMethod("HEAD");
    connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
    connection.setReadTimeout(READ_TIMEOUT_MS);
    int statusCode = connection.getResponseCode();
    if (statusCode >= 400) {
      throw new HttpStatusException(statusCode);
    }
    String location = connection.getHeaderField("Location");
    if (location == null || location.isEmpty()) {
      throw new IOException("No redirect location");
    }
    String resolved = String.valueOf(new URL(location));
    if (!isTrustedReleaseUrl(resolved)) {
      throw new UntrustedRedirectException("Untrusted redirect: " + resolved);
    }
    return resolved;
  }

  /**
   * Only GitHub release pages for this repository are accepted, so a compromised or misconfigured
   * redirect cannot send the user to an arbitrary app.
   */
  public static boolean isTrustedReleaseUrl(String url) {
    try {
      URI uri = new URI(url);
      String path = uri.getPath();
      return ALLOWED_REDIRECT_SCHEME.equalsIgnoreCase(uri.getScheme())
          && ALLOWED_REDIRECT_HOST.equalsIgnoreCase(uri.getHost())
          && uri.getPort() == -1
          && uri.getUserInfo() == null
          && path != null
          && path.startsWith(ALLOWED_REDIRECT_PATH_PREFIX)
          && path.length() > ALLOWED_REDIRECT_PATH_PREFIX.length()
          && !hasDotSegment(path);
    } catch (Exception e) {
      return false;
    }
  }

  /** Initial update-check endpoint (Task 1 record): the recorded /latest URL only. */
  public static boolean isAllowedUpdateEndpoint(String url) {
    try {
      URI uri = new URI(url);
      String path = uri.getPath();
      return ALLOWED_REDIRECT_SCHEME.equalsIgnoreCase(uri.getScheme())
          && ALLOWED_REDIRECT_HOST.equalsIgnoreCase(uri.getHost())
          && uri.getPort() == -1
          && uri.getUserInfo() == null
          && ALLOWED_UPDATE_ENDPOINT_PATH.equals(path)
          && !hasDotSegment(path);
    } catch (Exception e) {
      return false;
    }
  }

  private static boolean hasDotSegment(String path) {
    if (path == null) {
      return false;
    }
    for (String segment : path.split("/")) {
      if (".".equals(segment) || "..".equals(segment)) {
        return true;
      }
    }
    return false;
  }

  /** Version label from a release URL, matching legacy summary text. */
  public static String lastPathSegment(String url) {
    if (url == null) {
      return null;
    }
    return Uri.parse(url).getLastPathSegment();
  }
}
