package in.rahulja.groupingmessages.vm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.HttpURLConnection;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mockito;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Task 10 allowlist seams: code-constant endpoint/redirect allowlist enforced inside {@code
 * resolveRedirect} (manual hop) and on the initial endpoint. Recorded endpoint (Task 1):
 * https://github.com/xRahul/GroupingMessages/releases/latest
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class SettingsViewModelTest {

  static {
    System.setProperty("net.bytebuddy.experimental", "true");
  }

  private HttpURLConnection connection;

  @Before
  public void setUp() {
    connection = Mockito.mock(HttpURLConnection.class);
  }

  @Test
  public void allowlistConstantsMatchRecordedEndpoint() {
    assertEquals("https", SettingsViewModel.ALLOWED_REDIRECT_SCHEME);
    assertEquals("github.com", SettingsViewModel.ALLOWED_REDIRECT_HOST);
    assertEquals(
        "/xRahul/GroupingMessages/releases/tag/", SettingsViewModel.ALLOWED_REDIRECT_PATH_PREFIX);
    assertEquals(
        "/xRahul/GroupingMessages/releases/latest", SettingsViewModel.ALLOWED_UPDATE_ENDPOINT_PATH);
  }

  @Test
  public void recordedInitialEndpointIsAllowed() {
    assertTrue(
        SettingsViewModel.isAllowedUpdateEndpoint(
            "https://github.com/xRahul/GroupingMessages/releases/latest"));
  }

  @Test
  public void nonRecordedInitialEndpointsAreRejected() {
    assertFalse(
        SettingsViewModel.isAllowedUpdateEndpoint(
            "http://github.com/xRahul/GroupingMessages/releases/latest"));
    assertFalse(
        SettingsViewModel.isAllowedUpdateEndpoint(
            "https://evil.example/xRahul/GroupingMessages/releases/latest"));
    assertFalse(
        SettingsViewModel.isAllowedUpdateEndpoint(
            "https://github.com:8443/xRahul/GroupingMessages/releases/latest"));
    assertFalse(
        SettingsViewModel.isAllowedUpdateEndpoint(
            "https://user@github.com/xRahul/GroupingMessages/releases/latest"));
    assertFalse(
        SettingsViewModel.isAllowedUpdateEndpoint(
            "https://github.com/xRahul/GroupingMessages/releases/tag/v1.0.0"));
    assertFalse(SettingsViewModel.isAllowedUpdateEndpoint(null));
  }

  @Test
  public void resolveRedirectRejectsNonAllowlistHostDirectly() throws Exception {
    when(connection.getHeaderField("Location"))
        .thenReturn("https://evil.example/xRahul/GroupingMessages/releases/tag/v9.9.9");
    try {
      SettingsViewModel.resolveRedirect(connection);
      fail("non-allowlist redirect host must abort inside resolveRedirect");
    } catch (SettingsViewModel.UntrustedRedirectException expected) {
      assertTrue(expected.getMessage().contains("evil.example"));
    }
  }

  @Test
  public void resolveRedirectRejectsPlainHttpDirectly() throws Exception {
    when(connection.getHeaderField("Location"))
        .thenReturn("http://github.com/xRahul/GroupingMessages/releases/tag/v9.9.9");
    try {
      SettingsViewModel.resolveRedirect(connection);
      fail("plain-http redirect scheme must abort inside resolveRedirect");
    } catch (SettingsViewModel.UntrustedRedirectException expected) {
      // expected
    }
  }

  @Test
  public void resolveRedirectAcceptsAllowlistedTagUrl() throws Exception {
    String tagUrl = "https://github.com/xRahul/GroupingMessages/releases/tag/v9.9.9";
    when(connection.getHeaderField("Location")).thenReturn(tagUrl);

    assertEquals(tagUrl, SettingsViewModel.resolveRedirect(connection));
    verify(connection).setInstanceFollowRedirects(false);
  }

  @Test
  public void resolveRedirectHttpErrorStatusThrowsHttpStatus() throws Exception {
    when(connection.getResponseCode()).thenReturn(404);
    when(connection.getHeaderField("Location"))
        .thenReturn("https://github.com/xRahul/GroupingMessages/releases/tag/v9.9.9");
    try {
      SettingsViewModel.resolveRedirect(connection);
      fail("HTTP error status must abort resolveRedirect");
    } catch (SettingsViewModel.HttpStatusException expected) {
      assertEquals(404, expected.statusCode);
    }
  }

  @Test
  public void trustedReleaseUrlRejectsEmptyTag() {
    assertFalse(
        SettingsViewModel.isTrustedReleaseUrl(
            "https://github.com/xRahul/GroupingMessages/releases/tag/"));
    assertTrue(
        SettingsViewModel.isTrustedReleaseUrl(
            "https://github.com/xRahul/GroupingMessages/releases/tag/v1.0.0"));
  }
}
