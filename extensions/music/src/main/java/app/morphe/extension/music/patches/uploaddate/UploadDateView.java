/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7018
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.uploaddate;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.time.LocalDate;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.AfterTextChanged;

/**
 * Upload date below a native artist text, with the style of the artist.
 * Added to the layouts of the player when patching, and to the native menu headers by the extension.
 */
@SuppressLint("AppCompatCustomView")
public final class UploadDateView extends TextView {

    /**
     * Size of the date, relative to the artist.
     */
    private static final float DATE_TEXT_SIZE_RATIO = 0.875f;

    /**
     * If the view is part of the player layout.
     */
    private final boolean isPlayerView;

    /**
     * Title of the player, or null if this is not the view of the player.
     */
    @Nullable
    private TextView playerTitle;

    @Nullable
    private String videoId;

    UploadDateView(Context context) {
        super(context);
        isPlayerView = false;
        setSingleLine(true);
    }

    /**
     * Used by the layouts of the player.
     */
    public UploadDateView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        isPlayerView = true;
        setSingleLine(true);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try {
            if (!isPlayerView || !ShowUploadDatePatch.ENABLED) return;

            if (playerTitle == null) {
                View songView = (View) getParent();
                setStyleOf(songView.findViewById(ResourceUtils.getIdentifier(ResourceType.ID, "artist")));

                playerTitle = songView.findViewById(ResourceUtils.getIdentifier(ResourceType.ID, "title"));
                playerTitle.addTextChangedListener((AfterTextChanged) text -> {
                    // The view is gone if the song has no date.
                    if (getVisibility() != GONE) showDate();
                });
            }
            ShowUploadDatePatch.setPlayerView(this);
        } catch (Exception ex) {
            Logger.printException(() -> "onAttachedToWindow failure", ex);
        }
    }

    void setStyleOf(TextView artist) {
        setTextColor(artist.getTextColors());
        setTextSize(TypedValue.COMPLEX_UNIT_PX, artist.getTextSize() * DATE_TEXT_SIZE_RATIO);
        setTypeface(artist.getTypeface());
    }

    void setVideoId(@Nullable String newVideoId) {
        videoId = newVideoId;
        if (newVideoId == null) {
            setVisibility(GONE);
            return;
        }
        // Keeps the space of the date, so the layout does not move when the date is shown.
        setVisibility(INVISIBLE);
        loadDate();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) loadDate();
    }

    /**
     * Does not fetch while the app is in the background, where songs can play for hours.
     * The date is then fetched when the window is visible again.
     */
    private void loadDate() {
        String currentVideoId = videoId;
        if (currentVideoId == null) return;

        if (getWindowVisibility() == VISIBLE) {
            UploadDateRequest.fetch(currentVideoId, () -> Utils.runOnMainThread(() -> {
                // The view can show another song by now.
                if (currentVideoId.equals(videoId) && !showDate()) setVisibility(GONE);
            }));
        }
        // The fetch does not call back if the date is already cached.
        showDate();
    }

    /**
     * @return If the date is known.
     */
    private boolean showDate() {
        LocalDate date = videoId == null ? null : UploadDateRequest.getDate(videoId);
        if (date == null) return false;
        setText(ShowUploadDatePatch.formatDate(date));
        // The video ID of a song that is loading can be known before its title.
        final boolean isTitleBlank = playerTitle != null && playerTitle.length() == 0;
        setVisibility(isTitleBlank ? INVISIBLE : VISIBLE);
        return true;
    }
}
