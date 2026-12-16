package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Dialog;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import androidx.appcompat.app.AlertDialog;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import in.rahulja.groupingmessages.vm.AppExecutors;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class MainActivityPermissionTest {

  private ActivityController<MainActivity> controller;
  private MainActivity activity;

  @Before
  public void setUp() throws Exception {
    java.lang.reflect.Field f = DatabaseHelper.class.getDeclaredField("sInstance");
    f.setAccessible(true);
    DatabaseHelper inst = (DatabaseHelper) f.get(null);
    if (inst != null) {
      inst.close();
      f.set(null, null);
    }
    AppDatabase.get(RuntimeEnvironment.getApplication());
  }

  private void startUpToResume() {
    Context context = RuntimeEnvironment.getApplication();
    context
        .getSharedPreferences("onboarding", Context.MODE_PRIVATE)
        .edit()
        .putBoolean("done", true)
        .commit();
    controller = Robolectric.buildActivity(MainActivity.class);
    activity = controller.get();
    controller.create().start();
    // Layout defaults the spinner VISIBLE; hide it so tests can detect init().
    activity.findViewById(R.id.progressBarCircle).setVisibility(View.INVISIBLE);
  }

  private void grant(String... permissions) {
    shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(permissions);
  }

  private void deny(String... permissions) {
    shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(permissions);
  }

  private void setRationale(String permission, boolean value) {
    shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
        .setShouldShowRequestPermissionRationale(permission, value);
  }

  private int spinnerVisibility() {
    return activity.findViewById(R.id.progressBarCircle).getVisibility();
  }

  private void drainDiskToCompletion() throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AppExecutors.disk(latch::countDown);
    assertTrue(latch.await(10, TimeUnit.SECONDS));
    shadowOf(Looper.getMainLooper()).idle();
  }

  private AlertDialog latestDialog() {
    Dialog dialog = ShadowDialog.getLatestDialog();
    assertNotNull(dialog);
    return (AlertDialog) dialog;
  }

  @Test
  public void deniedOnceSmsShowsRationaleNotInit() {
    deny(Manifest.permission.READ_SMS, Manifest.permission.READ_CONTACTS);
    setRationale(Manifest.permission.READ_SMS, true);
    startUpToResume();
    controller.resume();
    AlertDialog rationale = latestDialog();
    assertTrue(rationale.isShowing());
    assertEquals(View.INVISIBLE, spinnerVisibility());
    assertTrue(
        shadowOf(activity).getLastRequestedPermission() == null
            || !Arrays.asList(shadowOf(activity).getLastRequestedPermission().requestedPermissions)
                .contains(Manifest.permission.READ_SMS));
  }

  @Test
  public void rationaleCancelShowsRecoveryWithOpenSettings() {
    deny(Manifest.permission.READ_SMS, Manifest.permission.READ_CONTACTS);
    setRationale(Manifest.permission.READ_SMS, true);
    startUpToResume();
    controller.resume();
    AlertDialog rationale = latestDialog();
    rationale.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
    shadowOf(Looper.getMainLooper()).idle();
    AlertDialog recovery = latestDialog();
    assertTrue(recovery.isShowing());
    recovery.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    shadowOf(Looper.getMainLooper()).idle();
    Intent intent = shadowOf(activity).peekNextStartedActivity();
    assertNotNull(intent);
    assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.getAction());
  }

  @Test
  public void smsGrantedRequestsContactsIndependently() {
    grant(Manifest.permission.READ_SMS);
    deny(Manifest.permission.READ_CONTACTS);
    setRationale(Manifest.permission.READ_CONTACTS, false);
    startUpToResume();
    controller.resume();
    assertNotNull(shadowOf(activity).getLastRequestedPermission());
    assertTrue(
        Arrays.asList(shadowOf(activity).getLastRequestedPermission().requestedPermissions)
            .contains(Manifest.permission.READ_CONTACTS));
  }

  @Test
  public void contactsDeniedStillInitializesSmsImport() throws InterruptedException {
    grant(Manifest.permission.READ_SMS);
    deny(Manifest.permission.READ_CONTACTS);
    setRationale(Manifest.permission.READ_CONTACTS, false);
    startUpToResume();
    controller.resume();
    assertNotNull(shadowOf(activity).getLastRequestedPermission());
    int requestCode = shadowOf(activity).getLastRequestedPermission().requestCode;
    activity.onRequestPermissionsResult(
        requestCode,
        new String[] {Manifest.permission.READ_CONTACTS},
        new int[] {PackageManager.PERMISSION_DENIED});
    assertEquals(View.VISIBLE, spinnerVisibility());
    drainDiskToCompletion();
    assertEquals(View.INVISIBLE, spinnerVisibility());
    String toast = ShadowToast.getTextOfLatestToast();
    assertFalse(toast != null && toast.contains("revoked"));
  }

  @Test
  public void deniedSmsResultRoutesToRecoveryNotInit() {
    deny(Manifest.permission.READ_SMS, Manifest.permission.READ_CONTACTS);
    setRationale(Manifest.permission.READ_SMS, false);
    startUpToResume();
    controller.resume();
    assertNotNull(shadowOf(activity).getLastRequestedPermission());
    assertTrue(
        Arrays.asList(shadowOf(activity).getLastRequestedPermission().requestedPermissions)
            .contains(Manifest.permission.READ_SMS));
    int requestCode = shadowOf(activity).getLastRequestedPermission().requestCode;
    activity.onRequestPermissionsResult(
        requestCode,
        new String[] {Manifest.permission.READ_SMS},
        new int[] {PackageManager.PERMISSION_DENIED});
    assertTrue(latestDialog().isShowing());
    assertEquals(View.INVISIBLE, spinnerVisibility());
  }

  public static class ThrowingSmsProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
      return true;
    }

    @Override
    public Cursor query(
        Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
      throw new SecurityException("permission revoked in test");
    }

    @Override
    public String getType(Uri uri) {
      return null;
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

  @Test
  public void revokedPermissionSyncHidesSpinner() throws InterruptedException {
    grant(Manifest.permission.READ_SMS, Manifest.permission.READ_CONTACTS);
    ShadowContentResolver.registerProviderInternal("sms", new ThrowingSmsProvider());
    startUpToResume();
    controller.resume();
    assertEquals(View.VISIBLE, spinnerVisibility());
    drainDiskToCompletion();
    assertEquals(View.INVISIBLE, spinnerVisibility());
    assertNotNull(ShadowToast.getTextOfLatestToast());
    assertTrue(ShadowToast.getTextOfLatestToast().contains("revoked"));
  }
}
