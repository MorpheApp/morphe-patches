/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5572
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.sponsorblock.ui;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.shared.PipDismissHelper;
import app.morphe.extension.youtube.videoplayer.LegacyPlayerControlButton;

/**
 * Sheet of the chapters in the seekbar, shown when the chapter title next to the video time is
 * tapped while the seekbar shows SponsorBlock chapters. The app has its own list for its chapters.
 * <p>
 * SponsorBlock chapters have no thumbnails, so they show the SponsorBlock logo instead.
 * Original chapters show their thumbnail, if the app has it.
 */
public final class SponsorBlockChaptersSheet {

    /**
     * A chapter listed in the sheet.
     *
     * @param start          Start of the chapter in milliseconds.
     * @param end            End of the chapter in milliseconds.
     * @param isSponsorBlock If the chapter is a SponsorBlock chapter, otherwise an original chapter.
     * @param thumbnail      Thumbnail details message of an original chapter, or null if there is none.
     */
    public record ListedChapter(long start, long end, CharSequence title, boolean isSponsorBlock,
                                @Nullable MessageLite thumbnail) {
    }

    private static final int THUMBNAIL_WIDTH = Dim.dp(112);
    private static final int THUMBNAIL_HEIGHT = Dim.dp(63);
    private static final int CORNER_RADIUS = Dim.dp8;
    private static final int THUMBNAIL_TIMEOUT_MILLISECONDS = 10_000;

    /**
     * Field numbers of the thumbnail details message and its thumbnails.
     */
    private static final int THUMBNAILS_FIELD = 1;
    private static final int THUMBNAIL_URL_FIELD = 1;
    private static final int THUMBNAIL_WIDTH_FIELD = 2;

    /**
     * Opacity of the time under each chapter title.
     */
    private static final float TIME_ALPHA = 0.7f;

    /**
     * Opacity of the foreground color for the thumbnail background and the current chapter.
     */
    private static final int THUMBNAIL_BACKGROUND_ALPHA = 0x20;
    private static final int CURRENT_CHAPTER_ALPHA = 0x1A;
    private static final int RIPPLE_ALPHA = 0x33;

    private SponsorBlockChaptersSheet() {
    }

    public static void show(Context context, List<ListedChapter> chapters) {
        Utils.verifyOnMainThread();

        final int foregroundColor = ThemeUtils.getAppForegroundColor();
        final long videoTime = VideoInformation.getVideoTime();

        SheetBottomDialog.DraggableLinearLayout mainLayout = SheetBottomDialog.createMainLayout(
                context, LegacyPlayerControlButton.getDialogBackgroundColor());

        LinearLayout contentLayout = new LinearLayout(context);
        contentLayout.setOrientation(LinearLayout.VERTICAL);
        contentLayout.setPadding(Dim.dp8, 0, Dim.dp8, Dim.dp8);
        contentLayout.addView(SheetBottomDialog.createTitle(context,
                str("morphe_sb_chapters_sheet_title"), foregroundColor));

        SheetBottomDialog.SlideDialog dialog = SheetBottomDialog.createSlideDialog(
                context, mainLayout, LegacyPlayerControlButton.fadeInDuration);

        LinearLayout listLayout = new LinearLayout(context);
        listLayout.setOrientation(LinearLayout.VERTICAL);
        View currentRow = null;
        for (ListedChapter chapter : chapters) {
            final boolean isCurrent = chapter.start() <= videoTime && videoTime < chapter.end();
            View row = createRow(context, chapter, isCurrent, foregroundColor, () -> {
                dialog.dismiss();
                VideoInformation.seekTo(chapter.start());
            });
            listLayout.addView(row);
            if (isCurrent) {
                currentRow = row;
            }
        }

        ScrollView scrollView = SheetBottomDialog.createCappedScrollView(context);
        scrollView.addView(listLayout);
        contentLayout.addView(scrollView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));
        mainLayout.addView(contentLayout);

        if (currentRow != null) {
            View row = currentRow;
            scrollView.post(() -> scrollView.scrollTo(0, row.getTop()));
        }

        PipDismissHelper.dismissOnPip(dialog);
        dialog.show();
    }

    private static View createRow(Context context, ListedChapter chapter, boolean isCurrent,
                                  int foregroundColor, Runnable onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(withAlpha(foregroundColor, RIPPLE_ALPHA)),
                isCurrent ? createRoundedRectangle(withAlpha(foregroundColor, CURRENT_CHAPTER_ALPHA)) : null,
                createRoundedRectangle(Color.WHITE)));
        row.setOnClickListener(v -> onClick.run());

        ImageView thumbnail = new ImageView(context);
        thumbnail.setBackground(createRoundedRectangle(withAlpha(foregroundColor, THUMBNAIL_BACKGROUND_ALPHA)));
        thumbnail.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Drawable logo = chapter.isSponsorBlock() ? ResourceUtils.getDrawable("morphe_sb_logo") : null;
        if (logo != null) {
            thumbnail.setImageDrawable(logo);
            thumbnail.setScaleType(ImageView.ScaleType.FIT_CENTER);
            thumbnail.setPadding(0, Dim.dp16, 0, Dim.dp16);
            thumbnail.setColorFilter(foregroundColor);
        } else if (chapter.thumbnail() != null) {
            thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbnail.setClipToOutline(true);
            loadThumbnail(thumbnail, chapter.thumbnail());
        }
        LinearLayout.LayoutParams thumbnailParams = new LinearLayout.LayoutParams(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT);
        thumbnailParams.setMarginEnd(Dim.dp12);
        row.addView(thumbnail, thumbnailParams);

        LinearLayout textLayout = new LinearLayout(context);
        textLayout.setOrientation(LinearLayout.VERTICAL);
        row.addView(textLayout, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView titleView = new TextView(context);
        titleView.setText(chapter.title());
        titleView.setTextSize(16);
        titleView.setTextColor(foregroundColor);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        textLayout.addView(titleView);

        TextView timeView = new TextView(context);
        timeView.setText(formatTime(chapter.start()));
        timeView.setTextSize(13);
        timeView.setTextColor(foregroundColor);
        timeView.setAlpha(TIME_ALPHA);
        textLayout.addView(timeView);

        return row;
    }

    private static void loadThumbnail(ImageView imageView, MessageLite thumbnailDetails) {
        Utils.runOnBackgroundThread(() -> {
            String url = null;
            try {
                url = getThumbnailUrl(thumbnailDetails);
                if (url == null) {
                    Logger.printDebug(() -> "Chapter thumbnail has no url");
                    return;
                }

                HttpURLConnection connection = Requester.openConnection(url);
                connection.setConnectTimeout(THUMBNAIL_TIMEOUT_MILLISECONDS);
                connection.setReadTimeout(THUMBNAIL_TIMEOUT_MILLISECONDS);
                Bitmap bitmap;
                try (InputStream input = connection.getInputStream()) {
                    bitmap = BitmapFactory.decodeStream(input);
                } finally {
                    connection.disconnect();
                }
                if (bitmap == null) {
                    String failedUrl = url;
                    Logger.printDebug(() -> "Could not decode chapter thumbnail: " + failedUrl);
                    return;
                }
                Utils.runOnMainThread(() -> imageView.setImageBitmap(bitmap));
            } catch (IOException ex) {
                String failedUrl = url;
                Logger.printInfo(() -> "Could not load chapter thumbnail: " + failedUrl, ex);
            } catch (Exception ex) {
                Logger.printException(() -> "loadThumbnail failure", ex);
            }
        });
    }

    /**
     * @return The url of the smallest thumbnail that is at least as wide as the thumbnail view,
     *         otherwise of the widest thumbnail, or null if there are no thumbnails.
     */
    @Nullable
    private static String getThumbnailUrl(MessageLite thumbnailDetails) {
        List<ProtoNode> message = ProtoNode.parse(thumbnailDetails.toByteArray());
        if (message == null) {
            return null;
        }

        String url = null;
        long width = 0;
        for (ProtoNode thumbnail : message) {
            if (thumbnail.getFieldNumber() != THUMBNAILS_FIELD) {
                continue;
            }
            ProtoNode urlField = ProtoNode.field(thumbnail.children, THUMBNAIL_URL_FIELD);
            ProtoNode widthField = ProtoNode.field(thumbnail.children, THUMBNAIL_WIDTH_FIELD);
            if (urlField == null || !urlField.isText()) {
                continue;
            }
            Long thumbnailWidth = widthField == null ? null : widthField.getVarint();
            final long candidateWidth = thumbnailWidth == null ? 0 : thumbnailWidth;
            if (url == null || (width < THUMBNAIL_WIDTH
                    ? candidateWidth > width
                    : candidateWidth >= THUMBNAIL_WIDTH && candidateWidth < width)) {
                url = urlField.getText();
                width = candidateWidth;
            }
        }
        return url;
    }

    /**
     * @return The time as the app shows chapter times, such as 1:40 or 1:02:05.
     */
    private static String formatTime(long millis) {
        final long seconds = millis / 1000;
        return seconds >= 3600
                ? String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60)
                : String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private static GradientDrawable createRoundedRectangle(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(CORNER_RADIUS);
        return drawable;
    }
}
