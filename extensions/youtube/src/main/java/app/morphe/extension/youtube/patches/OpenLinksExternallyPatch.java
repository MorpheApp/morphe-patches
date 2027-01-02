package app.morphe.extension.youtube.patches;

import android.net.Uri;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.io.IOException;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.innertube.utils.ProtoFields;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class OpenLinksExternallyPatch {

    /**
     * Fields of InAppBrowserRenderer, and of the renderers and messages in it.
     */
    private static final int FIELD_WEB_VIEW = 3;
    private static final int FIELD_WEB_VIEW_RENDERER = 449330433;
    private static final int FIELD_URL = 14;
    private static final int FIELD_TRUSTED_URL = 1;
    private static final int FIELD_TRUSTED_URL_VALUE = 4;

    /**
     * Return the intent to open links with. If empty, the link will be opened with the default browser.
     *
     * @param originalIntent The original intent to open links with.
     * @return The intent to open links with. Empty means the link will be opened with the default browser.
     */
    public static String getIntent(String originalIntent) {
        if (Settings.EXTERNAL_BROWSER.get()) return "";

        return originalIntent;
    }

    /**
     * Injection point.
     * <p>
     * The app can open a link in a page of its own with a web view, which does not use the custom tabs service.
     *
     * @param inAppBrowserRenderer The page the app is about to open, or null if the app has nothing to open.
     * @return The link to open with the default browser, or null to open the page.
     */
    @Nullable
    public static Uri getInAppBrowserLink(@Nullable MessageLite inAppBrowserRenderer) {
        if (inAppBrowserRenderer == null || !Settings.EXTERNAL_BROWSER.get()) return null;

        try {
            String link = getLink(inAppBrowserRenderer.toByteArray());
            if (link == null) {
                Logger.printDebug(() -> "In-app browser page has no link");
                return null;
            }

            Uri uri = Uri.parse(link);
            final boolean external = isExternalLink(uri.getScheme(), uri.getHost(), uri.getPath());
            Logger.printDebug(() -> "In-app browser link: " + link + " external: " + external);
            return external ? uri : null;
        } catch (Exception ex) {
            Logger.printException(() -> "getInAppBrowserLink failure", ex);
            return null;
        }
    }

    @Nullable
    static String getLink(byte[] inAppBrowserRenderer) throws IOException {
        byte[] webView = ProtoFields.readBytes(inAppBrowserRenderer, FIELD_WEB_VIEW);
        byte[] webViewRenderer = webView == null
                ? null
                : ProtoFields.readBytes(webView, FIELD_WEB_VIEW_RENDERER);
        if (webViewRenderer == null) return null;

        String url = ProtoFields.readString(webViewRenderer, FIELD_URL);
        if (url != null) return url;

        byte[] trustedUrl = ProtoFields.readBytes(webViewRenderer, FIELD_TRUSTED_URL);
        return trustedUrl == null ? null : ProtoFields.readString(trustedUrl, FIELD_TRUSTED_URL_VALUE);
    }

    /**
     * The pages of YouTube itself can depend on the app they are shown in, such as to close the page
     * when they are done, so only the links to other sites are opened with the default browser.
     */
    static boolean isExternalLink(@Nullable String scheme, @Nullable String host, @Nullable String path) {
        if (host == null || !("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))) {
            return false;
        }

        String lowerCaseHost = host.toLowerCase(Locale.ROOT);
        final boolean youTube = lowerCaseHost.equals("youtube.com") || lowerCaseHost.endsWith(".youtube.com");
        // The links to other sites can go through a YouTube page that redirects to them.
        return !youTube || "/redirect".equals(path);
    }
}
