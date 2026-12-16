package in.rahulja.groupingmessages;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import androidx.core.content.ContextCompat;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Dark-mode popup theme (Task 10): the toolbar popup overlay referenced by {@code
 * tool_bar.xml:app:popupTheme} must resolve a dark {@code colorSurface} under a night
 * configuration, instead of forcing the light overlay surface.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class PopupThemeDarkTest {

  @Test
  public void popupOverlayResolvesDarkSurfaceInNightMode() {
    Context base = RuntimeEnvironment.getApplication();
    Configuration night = new Configuration(base.getResources().getConfiguration());
    night.uiMode =
        (night.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_YES;
    Context nightBase = base.createConfigurationContext(night);
    Context popup = new ContextThemeWrapper(nightBase, R.style.AppTheme_PopupOverlay);

    TypedValue value = new TypedValue();
    assertTrue(
        "colorSurface must resolve under AppTheme.PopupOverlay",
        popup
            .getTheme()
            .resolveAttribute(com.google.android.material.R.attr.colorSurface, value, true));
    int color =
        value.resourceId != 0 ? ContextCompat.getColor(popup, value.resourceId) : value.data;

    double luminance = relativeLuminance(color);
    assertTrue(
        "night popup colorSurface must be dark, luminance="
            + luminance
            + " color=#"
            + Integer.toHexString(color),
        luminance < 0.35);
  }

  private static double relativeLuminance(int color) {
    return 0.2126 * linear((color >> 16) & 0xFF)
        + 0.7152 * linear((color >> 8) & 0xFF)
        + 0.0722 * linear(color & 0xFF);
  }

  private static double linear(int channel) {
    double c = channel / 255.0;
    return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  }
}
