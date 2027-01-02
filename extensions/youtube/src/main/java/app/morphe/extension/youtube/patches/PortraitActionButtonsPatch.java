/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.view.ViewGroup;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.youtube.settings.Settings;

/** The watch page action bar. Fullscreen quick actions and Shorts have separate templates. */
@SuppressWarnings("unused")
public final class PortraitActionButtonsPatch {
    private static final boolean ENABLED = isPatchIncluded()
            && Settings.CUSTOMIZE_PORTRAIT_BUTTONS.isAvailable() && Settings.CUSTOMIZE_PORTRAIT_BUTTONS.get();
    static final boolean SHOW_SUBSCRIBERS = isEnabled(Settings.SHOW_ACTION_BAR_SUBSCRIBERS);
    static final boolean SUBSCRIBERS_SUFFIX = SHOW_SUBSCRIBERS && Settings.PORTRAIT_SUBSCRIBERS_SUFFIX.get();
    static final boolean SINGLE_ROW = isEnabled(Settings.PORTRAIT_SINGLE_ROW)
            && !Utils.isTablet() && !Settings.DISABLE_LAYOUT_UPDATES.get();
    static final boolean SINGLE_ROW_COMPACT = SINGLE_ROW && Settings.COMPACT_PORTRAIT_SINGLE_ROW.get();
    static final SubscriberCountPosition COUNT_POSITION = Settings.PORTRAIT_SUBSCRIBER_COUNT_POSITION.get();
    static final ControlShape RATING_SHAPE = shapeOf(Settings.PORTRAIT_RATING_SHAPE);
    static final ControlShape SUBSCRIBE_SHAPE = shapeOf(Settings.PORTRAIT_SUBSCRIBE_SHAPE);
    static final boolean COMPACT_BELL = isEnabled(Settings.COMPACT_PORTRAIT_BELL);
    static final boolean COMPACT = isEnabled(Settings.COMPACT_ACTION_BUTTON_SPACING);
    static final boolean ICONS_ONLY = isEnabled(Settings.HIDE_ACTION_BUTTON_LABELS);
    static final ButtonShape SHAPE = ICONS_ONLY ? Settings.PORTRAIT_BUTTON_SHAPE.get() : ButtonShape.ORIGINAL;

    /** If the Subscribe button or the bell changes, not only the subscriber count. */
    static final boolean STYLE_SUBSCRIBE = COMPACT_BELL || SUBSCRIBE_SHAPE != ControlShape.ORIGINAL;
    private static final boolean CHANGE_CHANNEL_ROW = !SINGLE_ROW && (SHOW_SUBSCRIBERS || STYLE_SUBSCRIBE);
    private static final boolean CHANGE_BUTTONS = COMPACT || ICONS_ONLY || SINGLE_ROW || STYLE_SUBSCRIBE
            || RATING_SHAPE != ControlShape.ORIGINAL;

    private static boolean isEnabled(BooleanSetting setting) {
        return ENABLED && setting.isAvailable() && setting.get();
    }

    private static ControlShape shapeOf(EnumSetting<ControlShape> setting) {
        return ENABLED && setting.isAvailable() ? setting.get() : ControlShape.ORIGINAL;
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /** Injection point. */
    public static CharSequence onLithoTextLoaded(ContextInterface context, CharSequence text) {
        if ((!ICONS_ONLY && !SHOW_SUBSCRIBERS) || context == null || text == null || text.length() == 0) {
            return text;
        }
        try {
            String identifier = context.patch_getIdentifier();
            if (identifier == null) return text;
            if (SHOW_SUBSCRIBERS && !SINGLE_ROW && COUNT_POSITION == SubscriberCountPosition.UNDER_SUBSCRIBE
                    && identifier.startsWith("compact_channel_bar.e")) {
                return ChannelSubscriberCount.markName(text);
            }
            if (ICONS_ONLY && Utils.startsWithAny(identifier, "video_action_bar.e", "compactify_video_action_bar.e")) {
                // Download and Clip are templates, not ButtonViewModels. Some layouts also put
                // the label outside the button, where clearing the title alone has no effect.
                StringBuilder path = context.patch_getPathBuilder();
                if (path != null && !Utils.containsAny(path, "compact_channel_bar", "like_button.e",
                        "like_dislike_button.e", "menu_item.e", "menu_sheet.e")
                        && Utils.containsAny(path, "download_button.e", "clip_button.e", "add_to_playlist_button.e",
                        "video_action_button.e", "overflow_menu_button.e")
                        && text.codePoints().noneMatch(Character::isDigit)) {
                    return "";
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
        }
        return text;
    }

    /** Injection point. */
    public static void onLayout(ViewGroup host) {
        if (!CHANGE_CHANNEL_ROW && !CHANGE_BUTTONS) return;
        try {
            if (CHANGE_CHANNEL_ROW) ChannelSubscriberCount.onLayout(host);
            if (CHANGE_BUTTONS) ActionButtonSpacing.onLayout(host);
        } catch (Exception ex) {
            Logger.printException(() -> "onLayout failure", ex);
        }
    }
}
