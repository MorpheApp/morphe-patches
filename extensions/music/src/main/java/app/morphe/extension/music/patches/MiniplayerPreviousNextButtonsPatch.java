/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.view.View;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.patches.jam.JamPlayback;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.MediaSessionPatch;

@SuppressWarnings("unused")
public class MiniplayerPreviousNextButtonsPatch {
    private static int previousButtonId = 0;
    private static int nextButtonId = 0;

    /**
     * Injection point.
     */
    public static void setPreviousNextButtonOnClickListener(View view) {
        int previousButtonViewId = getPreviousButtonId();
        if (previousButtonViewId != 0) {
            View previousButtonView = view.findViewById(previousButtonViewId);
            Utils.hideViewUnderCondition(!Settings.MINIPLAYER_PREVIOUS_BUTTON.get(), previousButtonView);
            previousButtonView.setOnClickListener(v -> {
                if (!JamPlayback.playButton(v)) {
                    MediaSessionPatch.skipToPrevious();
                }
            });
        }
        int nextButtonViewId = getNextButtonId();
        if (nextButtonViewId != 0) {
            View nextButtonView = view.findViewById(nextButtonViewId);
            Utils.hideViewUnderCondition(!Settings.MINIPLAYER_NEXT_BUTTON.get(), nextButtonView);
            nextButtonView.setOnClickListener(v -> {
                if (!JamPlayback.playButton(v)) {
                    MediaSessionPatch.skipToNext();
                }
            });
        }
    }

    /**
     * Injection point.
     */
    public static View[] setPreviousNextButton(View view, View[] original) {
        View previousButtonView = null;
        View nextButtonView = null;

        int previousButtonViewId = getPreviousButtonId();
        if (previousButtonViewId != 0) {
            previousButtonView = view.findViewById(previousButtonViewId);
        }
        int nextButtonViewId = getNextButtonId();
        if (nextButtonViewId != 0) {
            nextButtonView = view.findViewById(nextButtonViewId);
        }

        int extraCount = (nextButtonView != null ? 1 : 0) + (previousButtonView != null ? 1 : 0);
        if (extraCount == 0) return original;

        View[] newArray = new View[original.length + extraCount];
        System.arraycopy(original, 0, newArray, 0, original.length);

        int i = original.length;
        if (previousButtonView != null) newArray[i++] = previousButtonView;
        if (nextButtonView != null) newArray[i] = nextButtonView;

        return newArray;
    }

    private static int getPreviousButtonId() {
        if (previousButtonId == 0) {
            previousButtonId = ResourceUtils.getIdentifier(ResourceType.ID, "mini_player_previous_button");
        }

        return previousButtonId;
    }

    private static int getNextButtonId() {
        if (nextButtonId == 0) {
            nextButtonId = ResourceUtils.getIdentifier(ResourceType.ID, "mini_player_next_button");
        }

        return nextButtonId;
    }

}
