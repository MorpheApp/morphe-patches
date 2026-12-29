/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.view.Menu;
import android.view.View;
import android.graphics.Color;
import android.widget.ImageView;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.ToolbarButton;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;

@SuppressWarnings("unused")
public final class AskMusicPatch {

    private static final int MENU_ITEM_ID = ResourceUtils.getIdIdentifier("morphe_ask_music_menu_item");

    private AskMusicPatch() {
    }

    /**
     * Injection point.
     */
    public static void showToolbarButton(Menu menu) {
        if (!Settings.ASK_MUSIC_ENABLED.get()) return;

        try {
            ToolbarButton.show(menu, MENU_ITEM_ID, str("morphe_music_ask_music_screen_title"),
                    AskMusicPatch::createToolbarButton);
        } catch (Exception ex) {
            Logger.printException(() -> "showToolbarButton failure", ex);
        }
    }

    private static View createToolbarButton(Activity activity) {
        ImageView button = ToolbarButton.create(activity, MENU_ITEM_ID, str("morphe_music_ask_music_screen_title"));
        button.setImageDrawable(new AskMusicGlowViews.SparkleDrawable(activity));
        button.setColorFilter(ResourceUtils.getColor("ytm_color_white", Color.WHITE));
        button.setOnClickListener(v -> openStudio(v.getContext()));
        button.setOnLongClickListener(v -> {
            AskMusicPanelDialogs.showSavedPlaylists(v.getContext());
            return true;
        });
        return button;
    }

    public static void openStudio(Context context) {
        try {
            AskMusicStudioDialog.show(context);
        } catch (Exception ex) {
            Logger.printException(() -> "openStudio failure", ex);
        }
    }
}
