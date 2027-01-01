/*
 * Copyright 2026 Morphe.
 *
 * https://github.com/MorpheApp/morphe-patches/pull/1780
 * https://github.com/MorpheApp/morphe-patches/pull/3216
 * https://github.com/MorpheApp/morphe-patches/pull/5068
 * https://github.com/MorpheApp/morphe-patches/pull/5730
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.net.Uri;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.Base64;

import androidx.annotation.Nullable;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;
import com.google.protobuf.WireFormat;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AddToPlaylistButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AnimationHints;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactChannelBarModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactChannelBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactChannelBarViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.DislikeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementContainer;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementLayoutLength;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementProperties;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.EnvironmentSubscriptionConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeStatusEntityKey;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscribeState;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscriptionConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItemContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarLikeCount;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarLikeDislike;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarOverflow;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarSize;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarViewModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.NewElement;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.SecondaryContents;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.SlimVideoMetadataSectionRenderer;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.TertiaryContents;
import app.morphe.extension.youtube.patches.utils.ElementTemplate;
import app.morphe.extension.youtube.patches.utils.Elements;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.patches.utils.VideoActionBarItems;
import app.morphe.extension.youtube.patches.utils.requests.ConfigRequest;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class RestoreOldVideoActionBarPatch {

    /**
     * Interface to use obfuscated methods.
     */
    public interface ConfigInfoInterface {
        // Methods are added during patching.
        void patch_setColdConfigData(String coldConfigData);
        void patch_setColdHashData(String coldHashData);
    }

    /**
     * Interface to use obfuscated methods.
     */
    public interface RequestInterface {
        // Method is added during patching.
        String patch_getEndpoint();
    }

    public enum VideoActionBarLayout {
        /**
         * The layout that the server sends to the account.
         */
        DEFAULT,
        /**
         * Buttons with their text inside a pill, that scroll in a row with the subscribe button.
         */
        CLASSIC,
        /**
         * The same buttons of {@link #CLASSIC} in their own row, below a row with the channel and the subscribe button.
         */
        CLASSIC_TWO_ROWS,
        /**
         * Buttons with an icon above their text, and the other buttons in a menu.
         */
        MINIMAL
    }

    /**
     * Tablets show a non-collapsed video action bar with every layout.
     * If it does not work on a foldable device, please remove this.
     */
    private static final VideoActionBarLayout LAYOUT = Utils.isTablet()
            // If 'Disable layout updates' is enabled, the layout is not changed.
            || Settings.DISABLE_LAYOUT_UPDATES.get()
            ? VideoActionBarLayout.DEFAULT
            : Settings.VIDEO_ACTION_BAR_LAYOUT.get();
    // A separate row keeps the native channel name and subscription controls together.
    // Do not opt into the classic layout's request header overrides just to show the count.
    private static final VideoActionBarLayout DISPLAY_LAYOUT = !Utils.isTablet() && !Settings.DISABLE_LAYOUT_UPDATES.get()
            ? PortraitActionButtonsPatch.SINGLE_ROW ? VideoActionBarLayout.CLASSIC
            : PortraitActionButtonsPatch.SHOW_SUBSCRIBERS ? VideoActionBarLayout.CLASSIC_TWO_ROWS : LAYOUT
            : LAYOUT;
    private static final boolean FIX_VIDEO_ACTION_BAR = LAYOUT == VideoActionBarLayout.CLASSIC
            || LAYOUT == VideoActionBarLayout.CLASSIC_TWO_ROWS;

    private static final boolean FORCE_RENDERNEXT = ForceRenderNextPatch.isPatchIncluded()
            && Settings.FORCE_RENDERNEXT.get();

    private static final String VIDEO_ACTION_BAR_TEMPLATE = "compactify_video_action_bar.e";
    /**
     * Template of the action bar of the large screens, such as tablets, whose layout is not changed.
     * The name is also part of the name of {@link #VIDEO_ACTION_BAR_TEMPLATE}.
     */
    private static final String LARGE_SCREEN_VIDEO_ACTION_BAR_TEMPLATE = "video_action_bar.e";

    /**
     * Template of the title of the watch page, with the channel name, the views and the date below it.
     */
    private static final String VIDEO_METADATA_TEMPLATE = "video_metadata.e";

    /**
     * Field path of the video metadata model: element, element type, component type, model, video metadata model.
     */
    private static final int[] VIDEO_METADATA_MODEL_PATH = {1, 168777401, 5, 377581260};

    /**
     * Field path of the video metadata view model relative to {@link #VIDEO_METADATA_MODEL_PATH}.
     */
    private static final int[] VIDEO_METADATA_VIEW_MODEL_PATH = {6, 1019};

    /**
     * Field path of the channel name below the title, relative to {@link #VIDEO_METADATA_VIEW_MODEL_PATH}:
     * subtitle, subtitle model, channel name.
     */
    private static final int[] SUBTITLE_CHANNEL_NAME_PATH = {17, 1017, 1};

    /**
     * Commands of the parts of a text, such as the channel that the channel name opens.
     */
    private static final int TEXT_COMMAND_RUNS_FIELD = 5;

    /**
     * Experiments in the element context that make the title compact, relative to {@link #VIDEO_METADATA_MODEL_PATH}.
     */
    private static final int[] COMPACT_TITLE_EXPERIMENTS_PATH = {4, 1022, 13};
    private static final int[] COMPACT_TITLE_EXPERIMENT_FIELDS = {450682, 490414};
    /**
     * Flags in the element context that make the title compact, relative to {@link #VIDEO_METADATA_MODEL_PATH}.
     */
    private static final int[] COMPACT_TITLE_FLAGS_PATH = {4, 351816585, 1};
    private static final int[] COMPACT_TITLE_FLAG_FIELDS = {12, 19};
    /**
     * Style of the title, relative to {@link #VIDEO_METADATA_VIEW_MODEL_PATH}.
     * A single line title uses another style than a title with multiple lines.
     */
    private static final int TITLE_STYLE_FIELD = 22;
    private static final long TITLE_STYLE_MULTIPLE_LINES = 5;
    /**
     * Context of the title element, relative to {@link #VIDEO_METADATA_MODEL_PATH}.
     */
    private static final int ELEMENT_CONTEXT_FIELD = 4;
    /**
     * Template of the title of the description panel, which has its own model and does not include the video.
     */
    private static final String DESCRIPTION_TITLE_TEMPLATE = "video_title_header.e";
    /**
     * Field path of the title model of the description panel: element, element type, component type, model, title model.
     */
    private static final int[] DESCRIPTION_TITLE_MODEL_PATH = {1, 168777401, 5, 413471385};
    /**
     * Context of the title element, relative to {@link #DESCRIPTION_TITLE_MODEL_PATH}.
     */
    private static final int DESCRIPTION_TITLE_CONTEXT_FIELD = 3;
    /**
     * Template of the title of the player in fullscreen, with the same structure as the title of the description panel.
     */
    private static final String FULLSCREEN_TITLE_TEMPLATE = "player_overlay_video_heading.e";
    private static final int[] FULLSCREEN_TITLE_MODEL_PATH = {1, 168777401, 5, 370844319};
    private static final int FULLSCREEN_TITLE_CONTEXT_FIELD = 2;
    /**
     * Theme in the context of an element, which has the fonts of the text styles.
     */
    private static final int CONTEXT_THEME_FIELD = 470784583;
    /**
     * Experiment in the context of an element that shows the title with the font of its theme.
     */
    private static final int[] CONTEXT_EXPERIMENTS_PATH = {1022, 4};
    private static final int THEME_FONT_EXPERIMENT_FIELD = 515752;
    /**
     * Bytes of the enabled {@link #THEME_FONT_EXPERIMENT_FIELD} in the text of an element: the tag and the value.
     */
    private static final String THEME_FONT_EXPERIMENT_BYTES = "\u00C0\u00EA\u00FB\u0001\u0001";
    private static final int[] THEME_SUBSCRIPTION_PATH = {1, 168777401, 6, 386334485, 1, 1};
    private static final int THEME_KEY_FIELD = 1;
    private static final String THEME_KEY_PREFIX = "theme|";
    /**
     * Minimum time between the reads of the theme of the app, after it is found.
     */
    private static final long APP_THEME_CHECK_INTERVAL_MILLISECONDS = 60_000;

    /**
     * Theme that the server sends for the config of the app. Null if no element with the new YouTube font
     * was loaded yet, such as for an account that does not have it.
     */
    @Nullable
    private static volatile String appThemeKey;
    private static volatile long appThemeCheckTime;

    public static final int LAYOUT_STYLE_CLASSIC = 4;
    private static final int LAYOUT_STYLE_MINIMAL = 6;
    /**
     * Channel name beside the avatar, and the subscribe button at the end of the row, as on tablets.
     */
    private static final int TWO_ROWS_CHANNEL_BAR_STYLE = 2;
    /**
     * Some app versions, such as 20.26, cache only the variant of the channel bar that the action bar uses.
     */
    private static final ElementTemplate CHANNEL_BAR_TEMPLATE = new ElementTemplate(
            "compact_channel_bar.e", "compact_channel_bar.e-js", 391108665, 6, 5);
    private static final int CHANNEL_BAR_ENVIRONMENT_FIELD = 4;
    /**
     * Unit of a length of the layout properties of an element.
     */
    private static final int LENGTH_UNIT_DP = 1;
    /**
     * Padding that the video action bar template gives the list of the buttons on phones,
     * with the classic layout style. Tablets always use the default layout.
     */
    private static final int TWO_ROWS_BUTTONS_PADDING_DP = 10;
    /**
     * Folder of the templates that the app ships in the APK. A file is named as the uri of
     * its template, with an underscore instead of the bar before the hash.
     */
    private static final String BUNDLED_TEMPLATES_FOLDER = "mainapp_filegroup/_srs_resources_eml_bundle";
    private static final Pattern BUNDLED_CHANNEL_BAR_PATTERN =
            Pattern.compile("compact_channel_bar\\.e(?:ml)?(-[a-z]+)?_[0-9a-f]+");
    /**
     * The uri of the channel bar that the app ships in the APK, or null if it was not looked up yet
     * or the app has none.
     */
    @Nullable
    private static volatile String bundledChannelBarUri;
    private static volatile boolean bundledChannelBarSearched;
    private static final String SHARE_BUTTON_ID = "id.video.share.button";
    /**
     * Key of the icon of a toggled button, after its target id.
     */
    private static final String TOGGLED_ICON_KEY = "|toggled";
    /**
     * Icons for buttons that the server sends without an icon, by target id, with the names of
     * the newer app versions first. The like button has no icon, and its template draws an
     * animation instead, which some accounts do not get.
     */
    private static final Map<String, String[]> FALLBACK_ICONS = new HashMap<>();
    static {
        FALLBACK_ICONS.put("id.video.like.button", new String[]{
                "yt_outline_experimental_thumb_up_black_24", "yt_outline_thumb_up_black_24"});
        FALLBACK_ICONS.put("id.video.like.button" + TOGGLED_ICON_KEY, new String[]{
                "yt_fill_experimental_thumb_up_black_24", "yt_fill_thumb_up_black_24"});
        FALLBACK_ICONS.put("id.video.dislike.button", new String[]{
                "yt_outline_experimental_thumb_down_black_24", "yt_outline_thumb_down_black_24"});
        FALLBACK_ICONS.put("id.video.dislike.button" + TOGGLED_ICON_KEY, new String[]{
                "yt_fill_experimental_thumb_down_black_24", "yt_fill_thumb_down_black_24"});
        FALLBACK_ICONS.put(SHARE_BUTTON_ID, new String[]{
                "yt_outline_experimental_share_black_24", "yt_outline_share_black_24"});
        FALLBACK_ICONS.put("id.video.add_to.button", new String[]{
                "yt_outline_experimental_bookmark_black_24", "yt_outline_bookmark_black_24"});
        FALLBACK_ICONS.put("id.video.add_to.button" + TOGGLED_ICON_KEY, new String[]{
                "yt_fill_experimental_bookmark_black_24", "yt_fill_bookmark_black_24"});
        FALLBACK_ICONS.put("id.video.remove_ads.button", new String[]{
                "yt_outline_experimental_flag_black_24", "yt_outline_flag_black_24"});
    }
    /**
     * Icons that the server sent for each button, by target id, so a button that later comes
     * without its icon gets the same one.
     */
    private static final Map<String, String> serverIcons = new ConcurrentHashMap<>();
    private static final String OVERFLOW_BUTTON_ICON = "yt_outline_experimental_overflow_horizontal_black_24";
    private static final String MORE_ACTIONS_TEXT = "accessibility_more_actions_video";
    private static final int LIKE_COUNT_ENTITY_TYPE = 445;
    /**
     * Animations of the buttons that the user taps, such as the like icon of the classic layout.
     */
    private static final int ANIMATION_CATEGORY_ANIMATED_INTERACTION = 5;
    private static final int ANIMATION_DECISION_OFF = 3;
    private static final int CLASSIC_BUTTON_TYPE = 5;
    private static final int CLASSIC_BUTTON_SIZE = 2;
    private static final int CLASSIC_DOWNLOAD_BUTTON_STYLE = 4;
    private static final int MINIMAL_BUTTON_TYPE = 3;
    private static final int MINIMAL_BUTTON_SIZE = 4;
    private static final int MINIMAL_BUTTON_ICON_STYLE = 1;
    /**
     * Values of the action bar of the minimal layout, which are not in the action bar of the classic layout.
     */
    private static final VideoActionBarSize MINIMAL_LAYOUT_SIZE = VideoActionBarSize.newBuilder()
            .setMinButtonsWidth(150)
            .setMaxButtonsWidth(150)
            .setButtonSpacing(2)
            .setMaxVisibleButtons(5)
            .build();
    private static final String AUTHORIZATION_HEADER = "Authorization";
    /**
     * This field value is fetched when the app is first installed.
     * It does not change unless the server-side kill switch is activated.
     * The recent wide rollout of the modern video action bar is also one instance where the server-side kill switch was activated.
     */
    private static final String COLD_CONFIG_DATA_HEADER = "X-Youtube-Cold-Config-Data";
    private static final String COLD_HASH_DATA_HEADER = "X-Youtube-Cold-Hash-Data";
    private static final String VISITOR_ID_HEADER = "X-Goog-Visitor-Id";
    private static boolean needFetch = true;
    /**
     * Field number of the continuation token in the body of 'next' requests.
     * Watch page requests have no continuation. Comment requests do.
     */
    private static final int NEXT_REQUEST_CONTINUATION_FIELD = 8;
    /**
     * Time when the body of a watch page 'next' request was last built, or zero if none is pending.
     * Comment requests also use the 'next' endpoint, and overriding their config
     * prevents newly posted comments from showing until the comment sorting is changed.
     */
    private static volatile long watchNextRequestTime;
    private static final long WATCH_NEXT_REQUEST_TIMEOUT_MILLISECONDS = 10_000;

    private static void fetchRequestIfNeeded(String url, Map<String, String> requestHeaders) {
        if (Settings.INNERTUBE_COLD_CONFIG_DATA.isSetToDefault() || Settings.INNERTUBE_COLD_HASH_DATA.isSetToDefault()) {
            if (needFetch) {
                if (requestHeaders != null)  {
                    String visitorId = requestHeaders.get(VISITOR_ID_HEADER);
                    if (Utils.isNotEmpty(visitorId)) {
                        Map<String, String> minHeaders = new HashMap<>();
                        minHeaders.put(VISITOR_ID_HEADER, visitorId);

                        String authorization = requestHeaders.get(AUTHORIZATION_HEADER);
                        if (Utils.isNotEmpty(authorization)) {
                            minHeaders.put(AUTHORIZATION_HEADER, authorization);
                        }

                        needFetch = false;
                        ConfigRequest.fetchRequest(minHeaders);
                    }
                }
            }
        } else {
            needFetch = false;
        }
    }

    /**
     * Injection point.
     * <p>
     * The channel name below the title of the watch page opens the channel, next to the views
     * and the date that open the description, so the channel opens when the description is meant.
     * The command of the channel name is removed, so the whole subtitle opens the description.
     * <p>
     * Also shows the full title if {@link Settings#SHOW_FULL_VIDEO_TITLE} is enabled,
     * and keeps the font of the title with the layouts that override the config,
     * also of the titles of the description panel and of the player in fullscreen.
     */
    public static byte[] setVideoMetadata(byte[] bytes) {
        String elementText = FeedVideoCardsPatch.getElementText(bytes);
        if (!elementText.contains(VIDEO_METADATA_TEMPLATE)) {
            if (!FIX_VIDEO_ACTION_BAR) {
                if (Logger.isDebugEnabled() && elementText.contains(FULLSCREEN_TITLE_TEMPLATE)) {
                    Logger.printDebug(() -> "Theme of " + FULLSCREEN_TITLE_TEMPLATE + " is not changed with layout: " + LAYOUT
                            + " new font: " + elementText.contains(THEME_FONT_EXPERIMENT_BYTES));
                }
                return bytes;
            }
            if (elementText.contains(DESCRIPTION_TITLE_TEMPLATE)) {
                return setTitleTheme(bytes, DESCRIPTION_TITLE_TEMPLATE, DESCRIPTION_TITLE_MODEL_PATH, DESCRIPTION_TITLE_CONTEXT_FIELD);
            }
            if (elementText.contains(FULLSCREEN_TITLE_TEMPLATE)) {
                return setTitleTheme(bytes, FULLSCREEN_TITLE_TEMPLATE, FULLSCREEN_TITLE_MODEL_PATH, FULLSCREEN_TITLE_CONTEXT_FIELD);
            }
            findAppTheme(bytes, elementText);
            return bytes;
        }

        try {
            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            List<ProtoNode> metadataModel = ProtoNode.message(element, VIDEO_METADATA_MODEL_PATH);
            List<ProtoNode> viewModel = ProtoNode.message(metadataModel, VIDEO_METADATA_VIEW_MODEL_PATH);
            ProtoNode.removeFields(ProtoNode.message(viewModel, SUBTITLE_CHANNEL_NAME_PATH), TEXT_COMMAND_RUNS_FIELD);
            if (Settings.SHOW_FULL_VIDEO_TITLE.get()) {
                showFullTitle(metadataModel, viewModel);
            }
            if (FIX_VIDEO_ACTION_BAR && !Settings.RESTORE_OLD_YOUTUBE_FONT.get()) {
                setAppTheme(element, VIDEO_METADATA_TEMPLATE, ProtoNode.field(metadataModel, ELEMENT_CONTEXT_FIELD));
            }

            return ProtoNode.isModified(element) ? ProtoNode.write(element) : bytes;
        } catch (Exception ex) {
            Logger.printException(() -> "setVideoMetadata failure", ex);
            return bytes;
        }
    }

    private static byte[] setTitleTheme(byte[] bytes, String template, int[] modelPath, int contextField) {
        if (Settings.RESTORE_OLD_YOUTUBE_FONT.get()) {
            return bytes;
        }
        try {
            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element != null) {
                setAppTheme(element, template, ProtoNode.field(ProtoNode.message(element, modelPath), contextField));
                if (ProtoNode.isModified(element)) {
                    return ProtoNode.write(element);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setTitleTheme failure", ex);
        }
        return bytes;
    }

    /**
     * The elements of the other pages, such as the feed, have the theme for the config of the app.
     * The elements of the watch page do not have the experiment, as the server sends them for the overridden config.
     */
    private static void findAppTheme(byte[] bytes, String elementText) {
        final long now = System.currentTimeMillis();
        if (appThemeKey != null && now - appThemeCheckTime < APP_THEME_CHECK_INTERVAL_MILLISECONDS) {
            return;
        }
        if (!elementText.contains(THEME_FONT_EXPERIMENT_BYTES) || !elementText.contains(THEME_KEY_PREFIX)) {
            return;
        }

        try {
            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return;
            }
            for (ProtoNode theme : ProtoNode.findMessages(element, CONTEXT_THEME_FIELD)) {
                ProtoNode context = theme.getParent();
                ProtoNode themeKey = ProtoNode.field(theme.children, THEME_KEY_FIELD);
                if (context != null && context.children != null && themeKey != null && themeKey.isText()
                        && ProtoNode.field(ProtoNode.message(context.children, CONTEXT_EXPERIMENTS_PATH),
                        THEME_FONT_EXPERIMENT_FIELD) != null) {
                    appThemeKey = themeKey.getText();
                    appThemeCheckTime = now;
                    return;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "findAppTheme failure", ex);
        }
    }

    /**
     * With the overridden config the server sends the title without the experiment of the new YouTube font,
     * and with an older theme whose title style has the old font.
     */
    private static void setAppTheme(List<ProtoNode> element, String template, @Nullable ProtoNode context) throws IOException {
        String themeKey = appThemeKey;
        ProtoNode subscribedTheme = ProtoNode.field(ProtoNode.message(element, THEME_SUBSCRIPTION_PATH), THEME_KEY_FIELD);
        Logger.printDebug(() -> "Theme of " + template + ": "
                + (subscribedTheme != null && subscribedTheme.isText() ? subscribedTheme.getText() : null)
                + " theme of the app: " + themeKey + " has context: " + (context != null));
        if (themeKey == null || context == null || context.children == null
                || subscribedTheme == null || !subscribedTheme.isText()) {
            return;
        }
        ProtoNode theme = ProtoNode.field(ProtoNode.message(context.children, CONTEXT_THEME_FIELD), THEME_KEY_FIELD);
        if (theme == null || !theme.isText()) {
            return;
        }
        theme.setText(themeKey);
        subscribedTheme.setText(themeKey);

        if (ProtoNode.field(ProtoNode.message(context.children, CONTEXT_EXPERIMENTS_PATH),
                THEME_FONT_EXPERIMENT_FIELD) != null) {
            return;
        }
        // Add the experiment to the message of the path, and the messages of the path that are missing.
        ProtoNode message = context;
        int depth = 0;
        for (ProtoNode child; depth < CONTEXT_EXPERIMENTS_PATH.length; depth++, message = child) {
            child = ProtoNode.field(message.children, CONTEXT_EXPERIMENTS_PATH[depth]);
            if (child == null || child.children == null) {
                // An empty message is replaced.
                ProtoNode.removeFields(message.children, CONTEXT_EXPERIMENTS_PATH[depth]);
                break;
            }
        }
        byte[] experiment = ProtoNode.encode(output -> output.writeBool(THEME_FONT_EXPERIMENT_FIELD, true));
        for (int i = CONTEXT_EXPERIMENTS_PATH.length - 1; i >= depth; i--) {
            experiment = ProtoNode.encodeMessage(CONTEXT_EXPERIMENTS_PATH[i], experiment);
        }
        message.setPayload(ProtoNode.concat(ProtoNode.write(message.children), experiment));
    }

    private static void showFullTitle(List<ProtoNode> metadataModel, List<ProtoNode> viewModel) {
        ProtoNode.removeFields(ProtoNode.message(metadataModel, COMPACT_TITLE_EXPERIMENTS_PATH),
                COMPACT_TITLE_EXPERIMENT_FIELDS);
        ProtoNode.removeFields(ProtoNode.message(metadataModel, COMPACT_TITLE_FLAGS_PATH),
                COMPACT_TITLE_FLAG_FIELDS);

        ProtoNode titleStyle = ProtoNode.field(viewModel, TITLE_STYLE_FIELD);
        if (titleStyle == null) {
            return;
        }
        Long style = titleStyle.getVarint();
        if (style != null && style != TITLE_STYLE_MULTIPLE_LINES) {
            titleStyle.setVarint(TITLE_STYLE_MULTIPLE_LINES);
        }
    }

    /**
     * Marks the texts of the element of the title, which keep their spans until they are laid out.
     */
    private static final Object VIDEO_METADATA_TEXT_MARKER = new VideoMetadataTextMarker();

    private static final class VideoMetadataTextMarker {
    }

    /**
     * Injection point.
     */
    public static CharSequence onLithoTextLoaded(ContextInterface contextInterface, CharSequence text) {
        try {
            if (!Settings.SHOW_FULL_VIDEO_TITLE.get() || TextUtils.isEmpty(text)) {
                return text;
            }
            String identifier = contextInterface.patch_getIdentifier();
            if (identifier == null || !identifier.startsWith(VIDEO_METADATA_TEMPLATE)) {
                return text;
            }
            Spannable marked = text instanceof Spannable spannable ? spannable : new SpannableString(text);
            marked.setSpan(VIDEO_METADATA_TEXT_MARKER, 0, marked.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
            return marked;
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
            return text;
        }
    }

    /**
     * Injection point.
     * Called before a Litho or a RenderNext text is laid out.
     *
     * @param maxLines The most lines that the app gives the text.
     */
    public static int getTextMaxLines(@Nullable CharSequence text, int maxLines) {
        // The other texts of the element, such as the views and the date, have a single line.
        return maxLines > 1 && Settings.SHOW_FULL_VIDEO_TITLE.get() && text instanceof Spanned spanned
                && spanned.getSpans(0, spanned.length(), VideoMetadataTextMarker.class).length > 0
                ? Integer.MAX_VALUE
                : maxLines;
    }

    /**
     * Injection point.
     * <p>
     * Both layouts are the same element of the watch page with another style, and the server
     * chooses the style, so the action bar of the chosen layout is built from the element it sends.
     */
    public static byte[] setVideoActionBarLayout(byte[] bytes) {
        String elementText = FeedVideoCardsPatch.getElementText(bytes);
        if (!elementText.contains(LARGE_SCREEN_VIDEO_ACTION_BAR_TEMPLATE)) {
            return bytes;
        }

        try {
            Element element = Element.parseFrom(bytes);
            ElementModel model = element.getType().getComponentType().getModel();
            if (!elementText.contains(VIDEO_ACTION_BAR_TEMPLATE)) {
                // The action bar of the large screens keeps its layout, but the buttons that the server sends
                // without an icon name, such as the like and dislike buttons, get the icon of the button.
                VideoActionBarModel actionBarModel = model.getVideoActionBarModel();
                final boolean inHolder = actionBarModel.getVideoActionBarDataHolder().hasVideoActionBarData();
                VideoActionBarData data = inHolder
                        ? actionBarModel.getVideoActionBarDataHolder().getVideoActionBarData()
                        : actionBarModel.getVideoActionBarData();
                VideoActionBarViewModel actionBar = VideoActionBarViewModel.newBuilder()
                        .addAllActions(data.getActionsList())
                        .build();
                VideoActionBarViewModel newActionBar = styleActionBar(actionBar);
                if (newActionBar == actionBar) {
                    return bytes;
                }
                VideoActionBarData newData = data.toBuilder()
                        .clearActions()
                        .addAllActions(newActionBar.getActionsList())
                        .build();
                VideoActionBarModel.Builder newActionBarModel = actionBarModel.toBuilder();
                if (inHolder) {
                    newActionBarModel.setVideoActionBarDataHolder(
                            actionBarModel.getVideoActionBarDataHolder().toBuilder().setVideoActionBarData(newData));
                } else {
                    newActionBarModel.setVideoActionBarData(newData);
                }
                return Elements.withModel(element, model.toBuilder().setVideoActionBarModel(newActionBarModel).build())
                        .toByteArray();
            }

            LockupModel lockupModel = model.getLockupModel();
            AnimationHints animationHints = lockupModel.getContext().getAnimationHints();
            VideoActionBarViewModel actionBar = lockupModel.getViewModel().getVideoActionBarViewModel();
            Logger.printDebug(() -> {
                StringBuilder message = new StringBuilder("Action bar style: ").append(actionBar.getLayoutStyle())
                        .append(" shown layout: ").append(DISPLAY_LAYOUT)
                        .append(" forced RenderNext: ").append(FORCE_RENDERNEXT)
                        .append(" animation decisions: ")
                        .append(animationHints.getDecisionsMap());
                for (VideoActionBarItem action : actionBar.getActionsList()) {
                    VideoActionBarItemContent content = action.getContent();
                    VideoActionBarLikeDislike likeDislike = content.getLikeDislikeButtons();
                    if (content.hasLikeButton() || content.hasLikeDislikeButtons()) {
                        LikeButtonViewModel like = content.hasLikeButton()
                                ? content.getLikeButton()
                                : likeDislike.getLikeButton().getLikeButton();
                        message.append(" like Rive animation bytes: ").append(like.getLikeRiveAnimation().size())
                                .append(" like animation: ").append(like.getLikeAnimationUrl())
                                .append(likeDislike.getLikeAnimationUrl());
                    }
                }
                return message.toString();
            });
            final boolean showsClassic = DISPLAY_LAYOUT == VideoActionBarLayout.DEFAULT
                    ? actionBar.getLayoutStyle() == LAYOUT_STYLE_CLASSIC
                    : DISPLAY_LAYOUT != VideoActionBarLayout.MINIMAL;
            if (FORCE_RENDERNEXT && showsClassic && model.hasLockupModel()
                    && animationHints.getDecisionsOrDefault(ANIMATION_CATEGORY_ANIMATED_INTERACTION, 0) != ANIMATION_DECISION_OFF) {
                // The template shows the like icon as a Lottie animation if the animations of the buttons are on.
                // RenderNext no longer draws it after a tap, and its space is lost, so the dislike button moves over
                // the count. The template shows the icon of the button instead if these animations are off.
                Logger.printDebug(() -> "Like animation replaced with the icon, animation decision: "
                        + animationHints.getDecisionsMap().get(ANIMATION_CATEGORY_ANIMATED_INTERACTION));
                lockupModel = lockupModel.toBuilder()
                        .setContext(lockupModel.getContext().toBuilder().setAnimationHints(animationHints.toBuilder()
                                .putDecisions(ANIMATION_CATEGORY_ANIMATED_INTERACTION, ANIMATION_DECISION_OFF)))
                        .build();
                bytes = Elements.withModel(element, model.toBuilder().setLockupModel(lockupModel).build()).toByteArray();
            }
            if (DISPLAY_LAYOUT == VideoActionBarLayout.DEFAULT) {
                // The layout of the server is kept, but the buttons that the server sends without an icon,
                // such as the Save item of the More menu, get the icon of the button.
                VideoActionBarViewModel newActionBar = styleActionBar(actionBar);
                return newActionBar == actionBar
                        ? bytes
                        : withActionBar(element, lockupModel, newActionBar).toByteArray();
            }

            final boolean minimal = DISPLAY_LAYOUT == VideoActionBarLayout.MINIMAL;
            if (actionBar.getLayoutStyle() != (minimal ? LAYOUT_STYLE_CLASSIC : LAYOUT_STYLE_MINIMAL)) {
                // The server sends the chosen layout, or a layout that is not changed.
                if (actionBar.getLayoutStyle() != (minimal ? LAYOUT_STYLE_MINIMAL : LAYOUT_STYLE_CLASSIC)) {
                    return bytes;
                }

                VideoActionBarViewModel newActionBar = styleActionBar(actionBar);
                return newActionBar == actionBar
                        ? bytes
                        : withActionBar(element, lockupModel, newActionBar).toByteArray();
            }

            VideoActionBarViewModel.Builder newActionBar = actionBar.toBuilder().clearActions();
            if (minimal) {
                VideoActionBarOverflow.Builder overflow = VideoActionBarOverflow.newBuilder();
                for (VideoActionBarItem action : actionBar.getActionsList()) {
                    VideoActionBarItemContent content = action.getContent();
                    if (content.hasSubscribeButton()) {
                        newActionBar.setSubscribeButton(content);
                    } else if (content.hasLikeDislikeButtons()) {
                        VideoActionBarLikeDislike likeDislike = content.getLikeDislikeButtons();
                        LikeButtonViewModel likeButton = likeDislike.getLikeButton().getLikeButton();
                        DislikeButtonViewModel dislikeButton = likeDislike.getDislikeButton().getDislikeButton();
                        VideoActionBarItemContent minimalLikeButton = VideoActionBarItemContent.newBuilder()
                                .setLikeButton(likeButton.toBuilder()
                                        .setToggleButtonViewModel(layoutToggleButton(likeButton.getToggleButtonViewModel(), true))
                                        .setAnimationEnabled1(true)
                                        .setAnimationEnabled2(true)
                                        .setAnimationEnabled3(true)
                                        .setLikeAnimationUrl(likeDislike.getLikeAnimationUrl())
                                        .setLikedAnimationUrl(likeDislike.getLikedAnimationUrl())
                                        .setLikeCountAnimationParams(likeDislike.getLikeCountAnimationParams()))
                                .build();
                        VideoActionBarItemContent minimalDislikeButton = VideoActionBarItemContent.newBuilder()
                                .setDislikeButton(dislikeButton.toBuilder()
                                        .setToggleButtonViewModel(layoutToggleButton(dislikeButton.getToggleButtonViewModel(), true)))
                                .build();
                        newActionBar
                                .addActions(VideoActionBarItem.newBuilder().setContent(minimalLikeButton))
                                .addActions(VideoActionBarItem.newBuilder().setContent(minimalDislikeButton));
                        overflow.addShownItems(minimalLikeButton).addShownItems(minimalDislikeButton);
                    } else if (content.hasSaveButton()) {
                        AddToPlaylistButtonViewModel saveButton = content.getSaveButton();
                        VideoActionBarItemContent minimalSaveButton = content.toBuilder()
                                .setSaveButton(saveButton.toBuilder()
                                        .setToggleButtonViewModel(layoutToggleButton(saveButton.getToggleButtonViewModel(), true)))
                                .build();
                        newActionBar.addActions(action.toBuilder().setContent(minimalSaveButton));
                        overflow.addShownItems(minimalSaveButton);
                    } else if (SHARE_BUTTON_ID.equals(content.getButton().getTargetId())) {
                        VideoActionBarItemContent minimalShareButton = content.toBuilder()
                                .setButton(layoutButton(content.getButton(), true))
                                .build();
                        newActionBar.addActions(action.toBuilder().setContent(minimalShareButton));
                        overflow.addShownItems(minimalShareButton);
                    } else {
                        overflow.addMenuItems(content);
                    }
                }

                if (overflow.getMenuItemsCount() > 0) {
                    overflow.setMenuButton(ButtonViewModelHolder.newBuilder()
                                    .setButtonViewModel(layoutButton(ButtonViewModel.newBuilder()
                                            .setIconName(OVERFLOW_BUTTON_ICON)
                                            .setAccessibilityText(ResourceUtils.getStringIdentifier(MORE_ACTIONS_TEXT) == 0
                                                    ? ""
                                                    : ResourceUtils.getString(MORE_ACTIONS_TEXT))
                                            .build(), true)))
                            .setMenuStyle(1);
                    newActionBar.addActions(VideoActionBarItem.newBuilder()
                            .setContent(VideoActionBarItemContent.newBuilder().setOverflow(overflow)));
                }

                newActionBar.setSize(MINIMAL_LAYOUT_SIZE);
            } else {
                // The subscribe button is the first item of the classic layout.
                if (actionBar.hasSubscribeButton()) {
                    newActionBar.addActions(VideoActionBarItem.newBuilder().setContent(actionBar.getSubscribeButton()));
                }

                // The items of the minimal layout have no text, but the same items in its overflow have.
                VideoActionBarOverflow overflow = VideoActionBarOverflow.getDefaultInstance();
                for (VideoActionBarItem action : actionBar.getActionsList()) {
                    if (action.getContent().hasOverflow()) {
                        overflow = action.getContent().getOverflow();
                    }
                }
                VideoActionBarItemContent shownLikeButton = VideoActionBarItemContent.getDefaultInstance();
                VideoActionBarItemContent shownDislikeButton = VideoActionBarItemContent.getDefaultInstance();
                VideoActionBarItemContent shownSaveButton = VideoActionBarItemContent.getDefaultInstance();
                for (VideoActionBarItemContent content : overflow.getShownItemsList()) {
                    if (content.hasLikeButton()) {
                        shownLikeButton = content;
                    } else if (content.hasDislikeButton()) {
                        shownDislikeButton = content;
                    } else if (content.hasSaveButton()) {
                        shownSaveButton = content;
                    }
                }

                LikeButtonViewModel likeButton = LikeButtonViewModel.getDefaultInstance();
                for (VideoActionBarItem action : actionBar.getActionsList()) {
                    VideoActionBarItemContent content = action.getContent();
                    if (content.hasLikeButton()) {
                        likeButton = content.getLikeButton();
                    } else if (content.hasDislikeButton()) {
                        // The count of the likes is an entity of the video, with the key of the like status of another type.
                        LikeStatusEntityKey likeKey = LikeStatusEntityKey.parseFrom(Base64.decode(
                                likeButton.getLikeStatusEntityKey().replace("%3D", "="), Base64.URL_SAFE));
                        String likeCountKey = Base64.encodeToString(
                                        likeKey.toBuilder().setEntityType(LIKE_COUNT_ENTITY_TYPE).build().toByteArray(),
                                        Base64.URL_SAFE | Base64.NO_WRAP)
                                .replace("=", "%3D");

                        ToggleButtonViewModelHolder likeToggleButton = shownLikeButton.hasLikeButton()
                                ? shownLikeButton.getLikeButton().getToggleButtonViewModel()
                                : likeButton.getToggleButtonViewModel();
                        ToggleButtonViewModelHolder dislikeToggleButton = shownDislikeButton.hasDislikeButton()
                                ? shownDislikeButton.getDislikeButton().getToggleButtonViewModel()
                                : content.getDislikeButton().getToggleButtonViewModel();
                        newActionBar.addActions(VideoActionBarItem.newBuilder()
                                .setContent(VideoActionBarItemContent.newBuilder()
                                        .setLikeDislikeButtons(VideoActionBarLikeDislike.newBuilder()
                                                .setLikeButton(VideoActionBarItemContent.newBuilder()
                                                        .setLikeButton(likeButton.toBuilder()
                                                                .setToggleButtonViewModel(layoutToggleButton(likeToggleButton, false))
                                                                .clearAnimationEnabled1()
                                                                .clearAnimationEnabled2()
                                                                .clearAnimationEnabled3()
                                                                .clearLikeAnimationUrl()
                                                                .clearLikedAnimationUrl()
                                                                .clearLikeCountAnimationParams()
                                                                // The icon stays empty with the animation of the minimal layout.
                                                                .clearLikeRiveAnimation()))
                                                .setDislikeButton(VideoActionBarItemContent.newBuilder()
                                                        .setDislikeButton(content.getDislikeButton().toBuilder()
                                                                .setToggleButtonViewModel(layoutToggleButton(dislikeToggleButton, false))))
                                                .setShowLikeCount(true)
                                                .setLikeCount(VideoActionBarLikeCount.newBuilder().setEntityKey(likeCountKey))
                                                .setLikeCountAnimationParams(likeButton.getLikeCountAnimationParams())
                                                .setAnimationEnabled1(true)
                                                .setAnimationEnabled2(true)
                                                .setLikeAnimationUrl(likeButton.getLikeAnimationUrl())
                                                .setLikedAnimationUrl(likeButton.getLikedAnimationUrl()))));
                    } else if (content.hasSaveButton()) {
                        ToggleButtonViewModelHolder saveToggleButton = shownSaveButton.hasSaveButton()
                                ? shownSaveButton.getSaveButton().getToggleButtonViewModel()
                                : content.getSaveButton().getToggleButtonViewModel();
                        newActionBar.addActions(action.toBuilder()
                                .setContent(classicSaveButton(content, saveToggleButton)));
                    } else if (content.hasDownloadButton()) {
                        newActionBar.addActions(action.toBuilder().setContent(classicDownloadButton(content)));
                    } else if (SHARE_BUTTON_ID.equals(content.getButton().getTargetId())) {
                        newActionBar.addActions(action.toBuilder().setContent(content.toBuilder()
                                .setButton(layoutButton(content.getButton(), false))));
                    }
                }

                // The items of the menu of the minimal layout are in the row of the classic layout.
                // The server chooses per video if the Download or the Save button is in the menu.
                for (VideoActionBarItemContent content : overflow.getMenuItemsList()) {
                    if (content.hasDownloadButton()) {
                        newActionBar.addActions(VideoActionBarItem.newBuilder()
                                .setContent(classicDownloadButton(content)));
                    } else if (content.hasSaveButton()) {
                        newActionBar.addActions(VideoActionBarItem.newBuilder().setContent(
                                classicSaveButton(content, content.getSaveButton().getToggleButtonViewModel())));
                    } else if (content.hasButton()) {
                        newActionBar.addActions(VideoActionBarItem.newBuilder().setContent(content.toBuilder()
                                .setButton(layoutButton(content.getButton(), false))));
                    }
                }

                newActionBar.clearSubscribeButton().clearSize();
            }

            return withActionBar(element, lockupModel, styleActionBar(newActionBar
                    .setLayoutStyle(minimal ? LAYOUT_STYLE_MINIMAL : LAYOUT_STYLE_CLASSIC)
                    .setLayoutConfig(actionBar.getLayoutConfig().toBuilder().setIconButtons(minimal))
                    .build()))
                    .toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "setVideoActionBarLayout failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * <p>
     * The channel and the buttons of the phone layouts are one element, so the row of each one is
     * another element of the section that the watch page shows, as on tablets.
     *
     * @return The section with the two rows, or null if the section does not change.
     */
    public static byte[] getTwoRowsSection(MessageLite section) {
        if (DISPLAY_LAYOUT != VideoActionBarLayout.CLASSIC_TWO_ROWS) {
            return null;
        }

        byte[] sectionBytes;
        try {
            sectionBytes = section.toByteArray();
        } catch (RuntimeException ex) {
            // A section that 'Hide related videos' changed in place after its serialized size was saved.
            // Depending on the change, this throws an IllegalStateException or a RuntimeException.
            Logger.printDebug(() -> "Two rows not applied, the section changed in place", ex);
            return null;
        }

        try {
            SecondaryContents contents = SecondaryContents.parseFrom(sectionBytes);
            if (!contents.hasSlimVideoMetadataSectionRenderer()) {
                return null;
            }

            SlimVideoMetadataSectionRenderer renderer = contents.getSlimVideoMetadataSectionRenderer();
            SlimVideoMetadataSectionRenderer.Builder newRenderer = renderer.toBuilder().clearTertiaryContents();
            boolean changed = false;
            for (TertiaryContents row : renderer.getTertiaryContentsList()) {
                byte[] bytes = row.getElementRenderer().getNewElement().toByteArray();
                if (!FeedVideoCardsPatch.getElementText(bytes).contains(VIDEO_ACTION_BAR_TEMPLATE)) {
                    newRenderer.addTertiaryContents(row);
                    continue;
                }

                Element element = Element.parseFrom(setVideoActionBarLayout(bytes));
                ComponentType componentType = element.getType().getComponentType();
                LockupModel lockupModel = componentType.getModel().getLockupModel();
                VideoActionBarViewModel actionBar = lockupModel.getViewModel().getVideoActionBarViewModel();
                String channelBarUri = getChannelBarUri();
                if (channelBarUri == null || actionBar.getActionsCount() == 0
                        || !actionBar.getActions(0).getContent().hasSubscribeButton()) {
                    newRenderer.addTertiaryContents(row);
                    continue;
                }

                // The settings that hide the channel and its Subscribe button are applied to the new channel bar here.
                if (!Settings.HIDE_CHANNEL_PROFILE_BUTTON.get() && !Settings.HIDE_ACTION_BAR.get()) {
                    CompactChannelBarViewModel channel = CompactChannelBarViewModel.parseFrom(
                            actionBar.getActions(0).getContent().getSubscribeButton());
                    CompactChannelBarViewModel.Builder newChannel = channel.toBuilder()
                            .setChannelBarStyle(TWO_ROWS_CHANNEL_BAR_STYLE)
                            .setChannelBarHeader(channel.getChannelBarHeader().toBuilder()
                                    .setChannelBarHeaderViewModel(channel.getChannelBarHeader()
                                            .getChannelBarHeaderViewModel().toBuilder().clearStyle()));
                    if (Settings.HIDE_CHANNEL_PROFILE_SUBSCRIBE_BUTTON.get()) {
                        newChannel.clearSubscribeButton();
                    }

                    SubscriptionConfig config = CHANNEL_BAR_TEMPLATE.subscriptionConfig(componentType.getSubscriptionConfig());
                    newRenderer.addTertiaryContents(elementRow(row, element.toBuilder()
                            .setProperties(element.getProperties().toBuilder()
                                    .setIdentifierProperties(element.getProperties().getIdentifierProperties().toBuilder()
                                            .setIdentifier(channelBarUri)))
                            .setType(element.getType().toBuilder()
                                    .setComponentType(ComponentType.newBuilder()
                                            .setTemplateConfig(ElementTemplate.templateConfig(channelBarUri))
                                            .setModel(ElementModel.newBuilder()
                                                    .setCompactChannelBarModel(CompactChannelBarModel.newBuilder()
                                                            .setContext(lockupModel.getContext())
                                                            .setSubscribeState(SubscribeState.newBuilder().setKey(channel
                                                                    .getSubscribeButton().getSubscribeButtonViewModel()
                                                                    .getStateEntityStoreKey()))
                                                            .setViewModel(CompactChannelBarViewModelHolder.newBuilder()
                                                                    .setCompactChannelBarViewModel(newChannel))
                                                            .setUseThemeFromContext(true)))
                                            .setSubscriptionConfig(config.toBuilder()
                                                    .setEnvironmentSubscriptionConfig(EnvironmentSubscriptionConfig.newBuilder()
                                                            .setModelField(CHANNEL_BAR_TEMPLATE.modelField)
                                                            .setResultField(CHANNEL_BAR_ENVIRONMENT_FIELD)))))
                            .build()));
                }

                VideoActionBarViewModel.Builder buttons = actionBar.toBuilder().clearActions();
                // The hidden buttons are removed when the element is loaded.
                for (int i = 1, count = actionBar.getActionsCount(); i < count; i++) {
                    VideoActionBarItem action = actionBar.getActions(i);
                    VideoActionBarItemContent content = action.getContent();
                    // The share button has its text, as there is enough room without the channel.
                    buttons.addActions(!PortraitActionButtonsPatch.ICONS_ONLY
                            && SHARE_BUTTON_ID.equals(content.getButton().getTargetId())
                            ? action.toBuilder().setContent(content.toBuilder().setButton(content.getButton().toBuilder()
                                    .setTitle(content.getButton().getAccessibilityText()))).build()
                            : action);
                }

                // The buttons start where the avatar of the row above starts.
                buttons.setLayoutConfig(actionBar.getLayoutConfig().toBuilder().clearEnableMarginStartAdjustment());
                // The template starts the buttons after the padding that the layout with the channel has,
                // so that the avatar is not at the edge of the screen. The app ignores the layout properties
                // of the element of the row, so the template is put in a container, and moved back by the padding
                // that the template gives the list of the buttons on phones with the classic layout style.
                ElementProperties properties = element.getProperties();
                Element buttonsElement = withActionBar(element, lockupModel, buttons.build()).toBuilder()
                        .setProperties(properties.toBuilder()
                                .clearIdentifierProperties()
                                .setLayoutProperties(properties.getLayoutProperties().toBuilder()
                                        .setMargin(properties.getLayoutProperties().getMargin().toBuilder()
                                                .setStart(ElementLayoutLength.newBuilder()
                                                        .setValue(-TWO_ROWS_BUTTONS_PADDING_DP)
                                                        .setUnit(LENGTH_UNIT_DP)))))
                        .build();
                newRenderer.addTertiaryContents(elementRow(row, Element.newBuilder()
                        .setType(ElementType.newBuilder().setContainer(ElementContainer.getDefaultInstance()))
                        .setProperties(ElementProperties.newBuilder()
                                .setIdentifierProperties(properties.getIdentifierProperties()))
                        .addChildren(buttonsElement)
                        .build()));
                changed = true;
            }

            return changed
                    ? contents.toBuilder().setSlimVideoMetadataSectionRenderer(newRenderer).build().toByteArray()
                    : null;
        } catch (Exception ex) {
            Logger.printException(() -> "getTwoRowsSection failure", ex);
        }

        return null;
    }

    /**
     * The response has no element of the channel bar, so its uri is taken from the template cache.
     *
     * @return The uri of the channel bar, or null if the app has none.
     */
    @Nullable
    private static String getChannelBarUri() throws IOException {
        String uri = CHANNEL_BAR_TEMPLATE.getUri();
        // The template cache can be without the channel bar, such as when the app starts on 20.26,
        // or after the app dropped the version it had. The app does not show a version that is
        // not cached, so the version the app ships in the APK is used, which it can always show.
        return uri != null ? uri : getBundledChannelBarUri();
    }

    /**
     * @return The uri of the channel bar that the app ships in the APK, or null if the app has none.
     */
    @Nullable
    private static String getBundledChannelBarUri() throws IOException {
        if (bundledChannelBarSearched) {
            return bundledChannelBarUri;
        }

        String[] names = Utils.getContext().getAssets().list(BUNDLED_TEMPLATES_FOLDER);
        if (names != null) {
            for (String name : names) {
                if (BUNDLED_CHANNEL_BAR_PATTERN.matcher(name).matches()) {
                    final int hashStart = name.lastIndexOf('_');
                    String uri = name.substring(0, hashStart) + '|' + name.substring(hashStart + 1);
                    Logger.printDebug(() -> "Bundled channel bar template: " + uri);
                    bundledChannelBarUri = uri;
                    break;
                }
            }
        }
        bundledChannelBarSearched = true;
        return bundledChannelBarUri;
    }

    private static Element withActionBar(Element element, LockupModel lockupModel, VideoActionBarViewModel actionBar) {
        ElementModel model = element.getType().getComponentType().getModel();
        return Elements.withModel(element, model.toBuilder()
                .setLockupModel(lockupModel.toBuilder().setViewModel(lockupModel.getViewModel().toBuilder()
                        .setVideoActionBarViewModel(actionBar)))
                .build());
    }

    private static TertiaryContents elementRow(TertiaryContents row, Element element)
            throws InvalidProtocolBufferException {
        return row.toBuilder()
                .setElementRenderer(row.getElementRenderer().toBuilder()
                        .setNewElement(NewElement.parseFrom(element.toByteArray())))
                .build();
    }

    private static VideoActionBarViewModel styleActionBar(VideoActionBarViewModel bar) {
        bar = withButtonIcons(bar);
        if (!PortraitActionButtonsPatch.COMPACT && !PortraitActionButtonsPatch.ICONS_ONLY) return bar;
        return PortraitButtonLayout.customize(bar, PortraitActionButtonsPatch.COMPACT,
                PortraitActionButtonsPatch.ICONS_ONLY);
    }

    private interface ButtonMapper {
        ButtonViewModel map(ButtonViewModel button, boolean toggled);
    }

    /**
     * Buttons without an icon get the icon that the server sent for the same button,
     * or a fallback icon of the app.
     *
     * @return The same action bar if no button changes.
     */
    private static VideoActionBarViewModel withButtonIcons(VideoActionBarViewModel actionBar) {
        // The icons of the whole action bar are saved first,
        // because the same button can be in the row and in the overflow.
        mapButtons(actionBar, (button, toggled) -> {
            if (!button.getTargetId().isEmpty() && !button.getIconName().isEmpty()) {
                serverIcons.put(toggled ? button.getTargetId() + TOGGLED_ICON_KEY : button.getTargetId(),
                        button.getIconName());
            }
            return button;
        });

        return mapButtons(actionBar, (button, toggled) -> {
            String targetId = button.getTargetId();
            if (!button.getIconName().isEmpty() || targetId.isEmpty()) {
                return button;
            }

            String icon = toggled ? buttonIcon(targetId + TOGGLED_ICON_KEY) : null;
            if (icon == null) {
                // A toggled button without its own icon shows the icon of the button.
                icon = buttonIcon(targetId);
            }
            if (icon == null) {
                return button;
            }
            String newIcon = icon;
            Logger.printDebug(() -> "Button " + targetId + (toggled ? " (toggled)" : "") + " has no icon, using: " + newIcon);
            return button.toBuilder().setIconName(newIcon).build();
        });
    }

    @Nullable
    private static String buttonIcon(String key) {
        String icon = serverIcons.get(key);
        if (icon != null) {
            return icon;
        }

        String[] fallbackIcons = FALLBACK_ICONS.get(key);
        if (fallbackIcons != null) {
            for (String fallbackIcon : fallbackIcons) {
                // Older app versions have other names for the same icons.
                if (ResourceUtils.getIdentifier(ResourceType.DRAWABLE, fallbackIcon) != 0) {
                    return fallbackIcon;
                }
            }
        }
        return null;
    }

    /**
     * @return The same action bar if the mapper changes no button.
     */
    private static VideoActionBarViewModel mapButtons(VideoActionBarViewModel actionBar, ButtonMapper mapper) {
        List<VideoActionBarItem> actions = VideoActionBarItems.mapActions(actionBar.getActionsList(),
                item -> mapButtons(item, mapper));
        return actions == null ? actionBar : actionBar.toBuilder().clearActions().addAllActions(actions).build();
    }

    /**
     * @return The same content if the mapper changes no button.
     */
    private static VideoActionBarItemContent mapButtons(VideoActionBarItemContent content, ButtonMapper mapper) {
        if (VideoActionBarItems.hasNested(content)) {
            VideoActionBarLikeDislike likeDislike = content.getLikeDislikeButtons();
            LikeButtonViewModel likeButton = likeDislike.getLikeButton().getLikeButton();
            if (FORCE_RENDERNEXT && !likeButton.getLikeRiveAnimation().isEmpty()) {
                // RenderNext leaves the space of the Rive animation of the classic layout empty,
                // so the button gets its icon. Litho and the minimal layout show the animation.
                Logger.printDebug(() -> "Like Rive animation replaced with the icon, animation bytes: "
                        + likeButton.getLikeRiveAnimation().size() + " shown layout: " + DISPLAY_LAYOUT);
                content = content.toBuilder().setLikeDislikeButtons(likeDislike.toBuilder()
                        .setLikeButton(likeDislike.getLikeButton().toBuilder()
                                .setLikeButton(likeButton.toBuilder().clearLikeRiveAnimation()))).build();
            }
            return VideoActionBarItems.mapNested(content, item -> mapButtons(item, mapper));
        }

        if (content.hasButton()) {
            ButtonViewModel button = mapper.map(content.getButton(), false);
            return button == content.getButton() ? content : content.toBuilder().setButton(button).build();
        }

        if (content.hasLikeButton()) {
            LikeButtonViewModel likeButton = content.getLikeButton();
            ToggleButtonViewModelHolder toggleButton = mapToggleButton(likeButton.getToggleButtonViewModel(), mapper);
            return toggleButton == likeButton.getToggleButtonViewModel()
                    ? content
                    : content.toBuilder().setLikeButton(likeButton.toBuilder().setToggleButtonViewModel(toggleButton)).build();
        }

        if (content.hasDislikeButton()) {
            DislikeButtonViewModel dislikeButton = content.getDislikeButton();
            ToggleButtonViewModelHolder toggleButton = mapToggleButton(dislikeButton.getToggleButtonViewModel(), mapper);
            return toggleButton == dislikeButton.getToggleButtonViewModel()
                    ? content
                    : content.toBuilder().setDislikeButton(dislikeButton.toBuilder().setToggleButtonViewModel(toggleButton)).build();
        }

        if (content.hasSaveButton()) {
            AddToPlaylistButtonViewModel saveButton = content.getSaveButton();
            ToggleButtonViewModelHolder toggleButton = mapToggleButton(saveButton.getToggleButtonViewModel(), mapper);
            return toggleButton == saveButton.getToggleButtonViewModel()
                    ? content
                    : content.toBuilder().setSaveButton(saveButton.toBuilder().setToggleButtonViewModel(toggleButton)).build();
        }

        return content;
    }

    /**
     * @return The same holder if the mapper changes no button.
     */
    private static ToggleButtonViewModelHolder mapToggleButton(ToggleButtonViewModelHolder holder, ButtonMapper mapper) {
        ToggleButtonViewModel toggleButton = holder.getToggleButtonViewModel();
        if (!toggleButton.hasDefaultButtonViewModel() || !toggleButton.hasToggledButtonViewModel()) {
            return holder;
        }

        ButtonViewModel defaultButton = toggleButton.getDefaultButtonViewModel().getButtonViewModel();
        ButtonViewModel toggledButton = toggleButton.getToggledButtonViewModel().getButtonViewModel();
        ButtonViewModel newDefaultButton = mapper.map(defaultButton, false);
        ButtonViewModel newToggledButton = mapper.map(toggledButton, true);
        if (newDefaultButton == defaultButton && newToggledButton == toggledButton) {
            return holder;
        }

        return holder.toBuilder()
                .setToggleButtonViewModel(toggleButton.toBuilder()
                        .setDefaultButtonViewModel(toggleButton.getDefaultButtonViewModel().toBuilder()
                                .setButtonViewModel(newDefaultButton))
                        .setToggledButtonViewModel(toggleButton.getToggledButtonViewModel().toBuilder()
                                .setButtonViewModel(newToggledButton)))
                .build();
    }

    /**
     * The buttons of the minimal layout have the text outside the button, below its icon.
     * The buttons of the classic layout have the text inside the button.
     */
    private static ButtonViewModel layoutButton(ButtonViewModel button, boolean minimal) {
        ButtonViewModel.Builder builder = button.toBuilder();
        if (minimal) {
            builder.clearTitle()
                    .setType(MINIMAL_BUTTON_TYPE)
                    .setButtonSize(MINIMAL_BUTTON_SIZE)
                    .setIconStyle(MINIMAL_BUTTON_ICON_STYLE);
        } else {
            // The share button of the classic layout has only its icon.
            if (SHARE_BUTTON_ID.equals(button.getTargetId())) {
                builder.clearTitle();
            }
            builder.clearIconStyle()
                    .setType(CLASSIC_BUTTON_TYPE)
                    .setButtonSize(CLASSIC_BUTTON_SIZE);
        }
        return builder.build();
    }

    private static VideoActionBarItemContent classicDownloadButton(VideoActionBarItemContent content) {
        return content.toBuilder()
                .setDownloadButton(content.getDownloadButton().toBuilder()
                        .setStyle(CLASSIC_DOWNLOAD_BUTTON_STYLE)
                        .clearPremiumOfferText())
                .build();
    }

    private static VideoActionBarItemContent classicSaveButton(VideoActionBarItemContent content,
                                                               ToggleButtonViewModelHolder toggleButton) {
        return content.toBuilder()
                .setSaveButton(content.getSaveButton().toBuilder()
                        .clearStyle()
                        .setToggleButtonViewModel(layoutToggleButton(toggleButton, false)))
                .build();
    }

    private static ToggleButtonViewModelHolder layoutToggleButton(ToggleButtonViewModelHolder holder, boolean minimal) {
        ToggleButtonViewModel toggleButton = holder.getToggleButtonViewModel();
        return holder.toBuilder()
                .setToggleButtonViewModel(toggleButton.toBuilder()
                        .setDefaultButtonViewModel(toggleButton.getDefaultButtonViewModel().toBuilder()
                                .setButtonViewModel(layoutButton(toggleButton.getDefaultButtonViewModel().getButtonViewModel(), minimal)))
                        .setToggledButtonViewModel(toggleButton.getToggledButtonViewModel().toBuilder()
                                .setButtonViewModel(layoutButton(toggleButton.getToggledButtonViewModel().getButtonViewModel(), minimal))))
                .build();
    }

    /**
     * Injection point.
     * Turns off a feature flag that interferes with overriding config.
     */
    public static boolean useMediaSessionFeatureFlag(boolean original) {
        if (FIX_VIDEO_ACTION_BAR) {
            if (original) {
                Logger.printVerbose(() -> "useMediaSessionFeatureFlag turned off");
            }
            return false;
        }
        return original;
    }


    /**
     * Injection point.
     */
    public static Map<String, String> fixVideoActionBar(String url, Map<String, String> requestHeaders) {
        if (FIX_VIDEO_ACTION_BAR && url != null) {
            fetchRequestIfNeeded(url, requestHeaders);

            Uri uri = Uri.parse(url);
            String path = uri.getPath();
            if (path != null && path.contains("next") && requestHeaders != null && isWatchNextRequest()) {
                if (requestHeaders.get(COLD_CONFIG_DATA_HEADER) != null) {
                    String coldConfigData = Settings.INNERTUBE_COLD_CONFIG_DATA.get();
                    if (Utils.isNotEmpty(coldConfigData)) {
                        requestHeaders.put(COLD_CONFIG_DATA_HEADER, coldConfigData);
                    }
                }
                if (requestHeaders.get(COLD_HASH_DATA_HEADER) != null) {
                    String coldHashData = Settings.INNERTUBE_COLD_HASH_DATA.get();
                    if (Utils.isNotEmpty(coldHashData)) {
                        requestHeaders.put(COLD_HASH_DATA_HEADER, coldHashData);
                    }
                }
            }
        }

        return requestHeaders;
    }

    /**
     * Whether a 'next' request is for the watch page, and not for comments.
     */
    private static boolean isWatchNextRequest() {
        final long requestTime = watchNextRequestTime;
        watchNextRequestTime = 0;
        return requestTime != 0
                && System.currentTimeMillis() - requestTime < WATCH_NEXT_REQUEST_TIMEOUT_MILLISECONDS;
    }

    /**
     * Injection point.
     * Called when the body of an InnerTube request is built.
     */
    public static void onBuildRequestBody(MessageLite body, RequestInterface request) {
        try {
            if (FIX_VIDEO_ACTION_BAR && body != null && request != null
                    && "next".equals(request.patch_getEndpoint())
                    && !hasTopLevelField(body.toByteArray(), NEXT_REQUEST_CONTINUATION_FIELD)) {
                watchNextRequestTime = System.currentTimeMillis();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onBuildRequestBody failure", ex);
        }
    }

    /**
     * @return If the serialized protocol buffer message has a top level field with the given number.
     *         If the message cannot be read, true is returned.
     */
    @SuppressWarnings("SameParameterValue")
    private static boolean hasTopLevelField(byte[] message, int fieldNumber) {
        try {
            CodedInputStream input = CodedInputStream.newInstance(message);
            for (int tag; (tag = input.readTag()) != 0; ) {
                if (WireFormat.getTagFieldNumber(tag) == fieldNumber) {
                    return true;
                }
                input.skipField(tag);
            }
            return false;
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not read message", ex);
            return true;
        }
    }

    /**
     * Injection point.
     */
    public static void fixVideoActionBar(ConfigInfoInterface configInfo) {
        if (FIX_VIDEO_ACTION_BAR && configInfo != null) {
            String coldConfigData = Settings.INNERTUBE_COLD_CONFIG_DATA.get();
            if (Utils.isNotEmpty(coldConfigData)) {
                configInfo.patch_setColdConfigData(coldConfigData);
            }
            String coldHashData = Settings.INNERTUBE_COLD_HASH_DATA.get();
            if (Utils.isNotEmpty(coldHashData)) {
                configInfo.patch_setColdHashData(coldHashData);
            }
        }
    }

    /**
     * Injection point.
     */
    public static boolean fixRelatedVideoOverlay(boolean original) {
        if (FIX_VIDEO_ACTION_BAR
                && !Settings.INNERTUBE_COLD_CONFIG_DATA.isSetToDefault()
                && !Settings.INNERTUBE_COLD_HASH_DATA.isSetToDefault()) {
            return false;
        }

        return original;
    }

    /**
     * Injection point.
     * Called with the flags that show a comment at the start of the fullscreen quick actions.
     * The responses for the overridden config do not have the comment, and have the comments button instead.
     */
    public static boolean useFullscreenPivot(boolean original) {
        return original && !FIX_VIDEO_ACTION_BAR;
    }
}
