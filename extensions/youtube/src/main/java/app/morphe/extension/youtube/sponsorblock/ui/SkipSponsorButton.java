/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.sponsorblock.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.GlassPlayerControlsPatch;
import app.morphe.extension.youtube.patches.HidePlayerOverlayButtonsPatch;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.settings.Settings;

public class SkipSponsorButton extends FrameLayout {
    /**
     * Extra vertical padding for SB buttons when using bold player layouts.
     * YT seems to use the same skip button vertical padding for both the old and
     * new player layouts, and it's not enough for the bold layout and the SB buttons clip
     * the bold player buttons.
     */
    private static final int SB_BUTTON_EXTRA_VERTICAL_PADDING =
            LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS
            ? 0
            : Dim.dp10;
    private final LinearLayout skipSponsorBtnContainer;
    private final TextView skipSponsorTextView;
    private final Paint background;
    private final RectF backgroundRect = new RectF();
    /**
     * The background of the button while it is drawn as frosted glass, as the backgrounds of the player control
     * buttons, otherwise null.
     */
    @Nullable
    private final GradientDrawable glassBackground;
    private SponsorSegment segment;
    final int bottomMargin;

    public SkipSponsorButton(Context context) {
        this(context, null);
    }

    public SkipSponsorButton(Context context, AttributeSet attributeSet) {
        this(context, attributeSet, 0);
    }

    public SkipSponsorButton(Context context, AttributeSet attributeSet, int defStyleAttr) {
        this(context, attributeSet, defStyleAttr, 0);
    }

    public SkipSponsorButton(Context context, AttributeSet attributeSet, int defStyleAttr, int defStyleRes) {
        super(context, attributeSet, defStyleAttr, defStyleRes);

        LayoutInflater.from(context).inflate(ResourceUtils.getIdentifierOrThrow(context,
                        ResourceType.LAYOUT, "morphe_sb_skip_sponsor_button"),
                this, true);
        setMinimumHeight(ResourceUtils.getDimensionPixelSize("ad_skip_ad_button_min_height"));
        skipSponsorBtnContainer = Objects.requireNonNull(findViewById(ResourceUtils.getIdentifierOrThrow(
                context, ResourceType.ID, "morphe_sb_skip_sponsor_button_container")));

        background = new Paint();
        background.setColor(ResourceUtils.getColor("skip_ad_button_background_color"));
        background.setStyle(Paint.Style.FILL);

        if (GlassPlayerControlsPatch.Surface.SKIP_BUTTONS.isGlass()) {
            glassBackground = new GradientDrawable();
            // As dark as the player buttons, as the background of the app would hide the glass.
            glassBackground.setColor(Color.argb(
                    HidePlayerOverlayButtonsPatch.CONTROL_BUTTONS_BACKGROUND_OPACITY * 255 / 100, 0, 0, 0));
            skipSponsorBtnContainer.setBackground(GlassPlayerControlsPatch.toGlass(
                    glassBackground, GlassPlayerControlsPatch.Surface.SKIP_BUTTONS));
        } else {
            glassBackground = null;
        }

        skipSponsorTextView = Objects.requireNonNull(findViewById(ResourceUtils.getIdentifier(context,
                ResourceType.ID, "morphe_sb_skip_sponsor_button_text")));
        bottomMargin = ResourceUtils.getDimensionPixelSize("skip_button_default_bottom_margin")
                + SB_BUTTON_EXTRA_VERTICAL_PADDING;

        updateLayout();

        skipSponsorBtnContainer.setOnClickListener(v -> skipButtonClicked());
    }

    public void skipButtonClicked() {
        // The view controller fades this button out.
        if (!isEnabled()) {
            return;
        }
        SegmentPlaybackController.onSkipSegmentClicked(segment);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        updateGlassCorners();
    }

    @Override  // android.view.ViewGroup
    protected final void dispatchDraw(@NonNull Canvas canvas) {
        if (glassBackground != null) {
            // The glass is the background of the container.
            super.dispatchDraw(canvas);
            return;
        }

        final int left = skipSponsorBtnContainer.getLeft();
        final int top = skipSponsorBtnContainer.getTop();
        final int right = left + skipSponsorBtnContainer.getWidth();
        final int bottom = top + skipSponsorBtnContainer.getHeight();

        if (Settings.SB_SQUARE_LAYOUT.get()) {
            // Square button.
            canvas.drawRect(left, top, right, bottom, background);
        } else {
            // Rounded button.
            final float cornerRadius = skipSponsorBtnContainer.getHeight() / 2f;
            backgroundRect.set(left, top, right, bottom);
            canvas.drawRoundRect(backgroundRect, cornerRadius, cornerRadius, background);
        }

        super.dispatchDraw(canvas);
    }

    /**
     * Update the layout of this button.
     */
    public void updateLayout() {
        if (Settings.SB_SQUARE_LAYOUT.get()) {
            // No padding for square corners.
            setPadding(0, 0, 0, 0);
        } else {
            // Apply padding for rounded corners.
            final int padding = SponsorBlockViewController.ROUNDED_LAYOUT_MARGIN;
            setPadding(padding, 0, padding, 0);
        }
        updateGlassCorners();
    }

    /**
     * Rounds the glass as the background of the button is drawn without the glass.
     */
    private void updateGlassCorners() {
        if (glassBackground == null) {
            return;
        }
        final float radius = Settings.SB_SQUARE_LAYOUT.get() ? 0 : skipSponsorBtnContainer.getHeight() / 2f;
        if (glassBackground.getCornerRadius() != radius) {
            glassBackground.setCornerRadius(radius);
        }
    }

    public void updateSkipButtonText(SponsorSegment segment) {
        this.segment = segment;
        CharSequence newText = segment.getSkipButtonText();

        //noinspection StringEqualsCharSequence
        if (newText.equals(skipSponsorTextView.getText())) {
            return;
        }
        skipSponsorTextView.setText(newText);
    }
}
