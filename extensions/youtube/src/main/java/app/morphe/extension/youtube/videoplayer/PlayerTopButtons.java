/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6339
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;

import androidx.annotation.Nullable;

import com.google.android.libraries.youtube.common.ui.TouchImageView;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Row of buttons at the top of the player, between the video title and the buttons of the app.
 */
public final class PlayerTopButtons {

    /**
     * Order of the buttons from start to end, no matter in which order they are added.
     */
    public enum Position {
        DEARROW_VOTE,
        SPONSOR_BLOCK_VOTING,
        SPONSOR_BLOCK_CREATE_SEGMENT,
        SERIES_TRACKER,
        SAVE_TO_WATCH_LATER,
        RELOAD_VIDEO,
        PLAYLIST_PANEL,
        PLAY_ALL,
        PICTURE_IN_PICTURE,
        LOOP_VIDEO,
        EXTERNAL_DOWNLOAD
    }

    private record Button(Position position, ImageView view, BooleanSupplier isEnabled) {
    }

    /**
     * Every player layout has its own row, all with the same id.
     */
    private static final int ROW_ID = View.generateViewId();

    private PlayerTopButtons() {
    }

    /**
     * @param controlsView Root view of the player controls.
     * @param isEnabled    If the button is shown together with the other player controls.
     */
    public static ImageView add(View controlsView,
                                Position position,
                                int iconId,
                                BooleanSupplier isEnabled,
                                View.OnClickListener onClickListener,
                                @Nullable View.OnLongClickListener onLongClickListener) {
        Utils.verifyOnMainThread();

        Row row = controlsView.findViewById(ROW_ID);
        if (row == null) {
            row = new Row(controlsView);
            ((RelativeLayout) controlsView).addView(row, createRowParams());
            // The SponsorBlock skip button has no controls of its own to find the button in.
            LegacyPlayerControlButton.findSourceButton(controlsView);
        }

        ImageView view = createView(controlsView.getContext());
        view.setImageResource(iconId);
        PlayerIcons.setClickListeners(view, onClickListener, onLongClickListener);

        row.addButton(new Button(position, view, isEnabled));
        return view;
    }

    private static RelativeLayout.LayoutParams createRowParams() {
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp2;
        params.alignWithParent = true;
        params.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        params.addRule(RelativeLayout.START_OF, ResourceUtils.getIdentifierOrThrow(
                ResourceType.ID, "music_app_deeplink_button"));
        return params;
    }

    /**
     * Same look as the buttons the app has in its layout file.
     */
    private static ImageView createView(Context context) {
        final int padding = ResourceUtils.getDimensionPixelSize("controls_overlay_action_button_padding");

        ImageView view = new TouchImageView(context);
        view.setPadding(padding, padding, padding, padding);
        view.setFocusable(true);

        TypedValue background = new TypedValue();
        if (context.getTheme().resolveAttribute(ResourceUtils.getIdentifierOrThrow(
                ResourceType.ATTR, "ytPlayerOverlayButtonBackground"), background, true)) {
            view.setBackgroundResource(background.resourceId);
        }
        return view;
    }

    @SuppressLint("ViewConstructor")
    private static final class Row extends LinearLayout implements ViewTreeObserver.OnPreDrawListener {
        private final List<Button> buttons = new ArrayList<>();
        /**
         * Settings button of the app. The app fades the player controls one by one,
         * and the row fades together with this button.
         */
        private final View sourceButton;
        private final View title;

        Row(View controlsView) {
            super(controlsView.getContext());
            sourceButton = Objects.requireNonNull(
                    Utils.getChildViewByResourceName(controlsView, "player_overflow_button"));
            title = Objects.requireNonNull(
                    Utils.getChildViewByResourceName(controlsView, "player_video_heading"));

            setId(ROW_ID);
            // If the buttons do not fit, the first ones are cut off and not the ones next to the app buttons.
            setGravity(Gravity.END);
            setVisibility(GONE);
        }

        void addButton(Button button) {
            int index = 0;
            while (index < buttons.size()
                    && buttons.get(index).position.compareTo(button.position) < 0) {
                index++;
            }
            buttons.add(index, button);
            addView(button.view, index, new LayoutParams(
                    PlayerOverlayButton.BUTTON_SIZE, PlayerOverlayButton.BUTTON_SIZE));
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        protected void onDetachedFromWindow() {
            getViewTreeObserver().removeOnPreDrawListener(this);
            super.onDetachedFromWindow();
        }

        @Override
        public boolean onPreDraw() {
            setVisibility(sourceButton.getVisibility());
            setAlpha(sourceButton.getAlpha());

            if (getVisibility() == VISIBLE) {
                int shownButtons = 0;
                for (Button button : buttons) {
                    final boolean isEnabled = button.isEnabled.getAsBoolean();
                    button.view.setVisibility(isEnabled ? VISIBLE : GONE);
                    if (isEnabled) shownButtons++;
                }
                updateTitleMargin(shownButtons * PlayerOverlayButton.BUTTON_SIZE);
            }
            return true;
        }

        /**
         * The app sets the view the title ends at by itself, so the title can only be kept
         * clear of the row with a margin.
         */
        private void updateTitleMargin(int rowWidth) {
            if (!(title.getLayoutParams() instanceof RelativeLayout.LayoutParams params)) return;

            // In vertical fullscreen the title is below the buttons.
            final int margin = params.getRule(RelativeLayout.BELOW) == 0 ? rowWidth : 0;
            if (params.getMarginEnd() != margin) {
                params.setMarginEnd(margin);
                title.setLayoutParams(params);
            }
        }
    }
}
