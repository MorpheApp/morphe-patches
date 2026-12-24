package app.morphe.extension.youtube.patches;

import android.net.Uri;
import android.util.Base64;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;

@SuppressWarnings("unused")
public class OpenShortsInRegularPlayerPatch {

    public enum ShortsPlayerType {
        SHORTS_PLAYER,
        REGULAR_PLAYER,
        REGULAR_PLAYER_FULLSCREEN
    }

    /**
     * Fields of the body of a request that sends a comment or a reply.
     */
    private static final int COMMENT_PARAMS_FIELD = 2;
    private static final int COMMENT_VIDEO_TIME_FIELD = 17;
    private static final int COMMENT_PARAMS_VIDEO_ID_FIELD = 2;

    /**
     * Video ids of the Shorts opened in the regular player.
     */
    private static final Set<String> openedShorts = ConcurrentHashMap.newKeySet();

    /**
     * Injection point.
     * <p>
     * The regular player sends a comment with the time of the video it was written at. Shorts do not have
     * comments at a time of the video, and the Shorts player always sends no time, so the time is removed.
     */
    @Nullable
    public static byte[] overrideRequestBody(@Nullable String url, Map<String, String> headers, @Nullable byte[] body) {
        try {
            if (url == null || body == null || openedShorts.isEmpty() || !url.contains("/comment/create_comment")) {
                return body;
            }

            List<ProtoNode> request = ProtoNode.parseShallow(body);
            ProtoNode videoTime = ProtoNode.field(request, COMMENT_VIDEO_TIME_FIELD);
            ProtoNode params = ProtoNode.field(request, COMMENT_PARAMS_FIELD);
            if (videoTime == null || params == null) {
                return body;
            }

            ProtoNode videoId = ProtoNode.field(ProtoNode.parseShallow(
                    Base64.decode(Uri.decode(params.decodeUtf8()), Base64.URL_SAFE)), COMMENT_PARAMS_VIDEO_ID_FIELD);
            if (videoId == null || !openedShorts.contains(videoId.decodeUtf8())) {
                return body;
            }

            Logger.printDebug(() -> "Removing the video time of the comment of a Short");
            videoTime.setVarint(0);
            return ProtoNode.write(request);
        } catch (Exception ex) {
            Logger.printException(() -> "overrideRequestBody failure", ex);
            return body;
        }
    }

    /**
     * Injection point.
     */
    public static boolean onVideoIntentLoaded(Map<Object, Object> playbackStartDescriptorMap, String videoId) {
        try {
            ShortsPlayerType type = Settings.SHORTS_PLAYER_TYPE.get();
            if (type == ShortsPlayerType.SHORTS_PLAYER) {
                return false; // Default unpatched behavior.
            }

            if (videoId.isEmpty()) {
                // Shorts was opened using launcher app shortcut.
                //
                // This check will not detect if the Shorts app shortcut is used
                // while the app is running in the background (instead the regular player is opened).
                // To detect that the hooked method map parameter can be checked
                // if integer key 'com.google.android.apps.youtube.app.endpoint.flags'
                // has bitmask 16 set.
                //
                // This use case seems unlikely if the user has the Shorts
                // set to open in the regular player, so it's ignored as
                // checking the map makes the patch more complicated.
                Logger.printDebug(() -> "Ignoring Short with no videoId");
                return false;
            }

            if (NavigationBar.NavigationButton.getSelectedNavigationButton() ==
                    NavigationBar.NavigationButton.SHORTS) {
                return false; // Always use Shorts player for the Shorts nav button.
            }

            Logger.printDebug(() -> "Opening Shorts in the regular player");
            openedShorts.add(videoId);

            final boolean forceFullScreen = (type == ShortsPlayerType.REGULAR_PLAYER_FULLSCREEN);
            OpenVideosFullscreenHookPatch.setOpenNextVideoFullscreen(forceFullScreen);

            LoadVideoPatch.openUrl("https://www.youtube.com/watch?v=" + videoId, false);
            return true;
        } catch (Exception ex) {
            OpenVideosFullscreenHookPatch.setOpenNextVideoFullscreen(null);
            Logger.printException(() -> "openShort failure", ex);
            return false;
        }
    }
}
