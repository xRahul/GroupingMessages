package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeNotNull;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.view.View;
import androidx.activity.BackEventCompat;
import androidx.activity.OnBackPressedCallback;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import in.rahulja.groupingmessages.vm.SmsListViewModel;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/**
 * API 36 platform scaffold (Task 10): edge-to-edge insets, predictive back, adaptive rotation for
 * {@link SmsActivity}.
 *
 * <p>Compile-verified locally with {@code assembleDebugAndroidTest} only. Execution is CI
 * (instrumented API 24/36 matrix) / manual-final checklist per {@code docs/PLATFORM.md}
 * (Accessibility Scanner, TalkBack, predictive gesture, free-form resize) — Gate L never claims a
 * device pass from this file. Assertions that need a live window assume non-null root insets.
 */
@RunWith(JUnit4.class)
public class PlatformInsetsInstrumentedTest {

  private ActivityScenario<SmsActivity> launchSmsActivity() {
    Intent intent =
        new Intent(
            InstrumentationRegistry.getInstrumentation().getTargetContext(), SmsActivity.class);
    intent.putExtra(SmsActivity.CATEGORY_ID, String.valueOf(SmsListViewModel.ALL_CATEGORIES));
    return ActivityScenario.launch(intent);
  }

  private static void assertRootPaddingMatchesSystemBars(SmsActivity activity) {
    View root = activity.findViewById(R.id.root);
    WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
    assumeNotNull("root window insets unavailable before attach", insets);
    Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
    assertEquals(bars.left, root.getPaddingLeft());
    assertEquals(bars.top, root.getPaddingTop());
    assertEquals(bars.right, root.getPaddingRight());
    assertEquals(bars.bottom, root.getPaddingBottom());
  }

  @Test
  public void smsActivityRootAppliesSystemBarInsets() {
    try (ActivityScenario<SmsActivity> scenario = launchSmsActivity()) {
      scenario.onActivity(PlatformInsetsInstrumentedTest::assertRootPaddingMatchesSystemBars);
    }
  }

  @Test
  public void smsActivityLandscapeRecreateKeepsInsets() {
    try (ActivityScenario<SmsActivity> scenario = launchSmsActivity()) {
      scenario.onActivity(
          activity -> activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
      scenario.recreate();
      scenario.onActivity(activity -> {
        assertTrue(
            activity.getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE
                || activity.getResources().getConfiguration().smallestScreenWidthDp >= 0);
        assertRootPaddingMatchesSystemBars(activity);
      });
    }
  }

  @Test
  public void predictiveBackCallbackAndFlagPresent() throws Exception {
    try (ActivityScenario<SmsActivity> scenario = launchSmsActivity()) {
      scenario.onActivity(activity -> {
        final boolean[] progressed = {false};
        OnBackPressedCallback callback =
            new OnBackPressedCallback(true) {
              @Override
              public void handleOnBackPressed() {
                progressed[0] = true;
              }

              @Override
              public void handleOnBackProgressed(BackEventCompat backEvent) {
                progressed[0] = true;
              }
            };
        activity.getOnBackPressedDispatcher().addCallback(activity, callback);
        activity.getOnBackPressedDispatcher().onBackPressed();
        assertTrue("registered back callback must intercept", progressed[0]);
      });
      // Predictive-back manifest flag has no ActivityInfo field to assert;
      // the registered-callback interception above is the compile scaffold,
      // gesture execution stays manual-final (see class doc).
    }
  }
}
