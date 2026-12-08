/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5917
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.videobookmarks;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Typeface;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.LoadVideoPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.SearchResultsSheet;
import app.morphe.extension.youtube.patches.videobookmarks.VideoBookmarks.Bookmark;
import app.morphe.extension.youtube.patches.videobookmarks.VideoBookmarks.Video;

/**
 * Sheet with the bookmarks of one video, or of all videos with a search field.
 * A bookmark is opened with a tap, and renamed or deleted with a tap and hold.
 */
public final class VideoBookmarksSheet {

    private static final int DIALOG_ANIMATION_DURATION_MILLISECONDS = 300;

    /**
     * Share of the screen height the bookmarks take up at most.
     */
    private static final int LIST_MAX_HEIGHT_PERCENT = 60;

    private static final int THUMBNAIL_WIDTH = Dim.dp(96);
    private static final int THUMBNAIL_HEIGHT = Dim.dp(54);
    private static final int TIME_MIN_WIDTH = Dim.dp(64);

    private static final float SECONDARY_TEXT_ALPHA = 0.7f;

    private final Context context;
    /**
     * Video whose bookmarks are shown, or null to show the bookmarks of all videos.
     */
    @Nullable
    private final String videoId;
    private final SheetBottomDialog.SlideDialog dialog;
    private final LinearLayout listContainer;
    private String query = "";

    /**
     * Shows the bookmarks of the video playing.
     */
    public static void showCurrentVideo(Context context) {
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) return;

        String title = VideoInformation.getVideoTitle();
        new VideoBookmarksSheet(context, videoId, title.isEmpty() ? videoId : title);
    }

    /**
     * Shows the bookmarks of all videos.
     */
    public static void showAll(Context context) {
        new VideoBookmarksSheet(context, null, str("morphe_video_bookmarks_title"));
    }

    private VideoBookmarksSheet(Context context, @Nullable String videoId, String title) {
        Utils.verifyOnMainThread();
        this.context = context;
        this.videoId = videoId;

        SheetBottomDialog.DraggableLinearLayout mainLayout =
                SheetBottomDialog.createMainLayout(context, null);
        mainLayout.addView(createTitle(title));

        if (videoId == null) {
            EditText searchBar = CustomDialog.createSearchBar(context,
                    str("morphe_video_bookmarks_search_hint"), text -> {
                        query = text.trim().toLowerCase(Locale.getDefault());
                        showBookmarks();
                    });
            LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            searchParams.setMargins(Dim.dp16, 0, Dim.dp16, Dim.dp8);
            mainLayout.addView(searchBar, searchParams);
        }

        listContainer = new LinearLayout(context);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(0, 0, 0, Dim.dp16);

        ScrollView scrollView = SheetBottomDialog.createCappedScrollView(context, LIST_MAX_HEIGHT_PERCENT);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        scrollView.addView(listContainer);
        mainLayout.addView(scrollView);

        showBookmarks();

        dialog = SheetBottomDialog.createSlideDialog(context, mainLayout, DIALOG_ANIMATION_DURATION_MILLISECONDS);
        dialog.setOnDismissListener(dismissed -> SearchResultsSheet.clearThumbnails());
        dialog.show();
    }

    private void showBookmarks() {
        listContainer.removeAllViews();

        if (videoId != null) {
            Video video = VideoBookmarks.get(videoId);
            if (video == null) {
                showMessage(str("morphe_video_bookmarks_empty"));
                return;
            }
            for (Bookmark bookmark : video.bookmarks) {
                listContainer.addView(createBookmarkRow(video, bookmark));
            }
            return;
        }

        List<Video> videos = VideoBookmarks.getAll();
        if (videos.isEmpty()) {
            showMessage(str("morphe_video_bookmarks_empty"));
            return;
        }

        for (Video video : videos) {
            List<Bookmark> matches = filter(video);
            if (matches.isEmpty()) continue;

            listContainer.addView(createVideoRow(video));
            for (Bookmark bookmark : matches) {
                listContainer.addView(createBookmarkRow(video, bookmark));
            }
        }
        if (listContainer.getChildCount() == 0) {
            showMessage(str("morphe_video_bookmarks_no_results"));
        }
    }

    /**
     * @return All bookmarks if the title matches the search, otherwise only the bookmarks whose label matches.
     */
    private List<Bookmark> filter(Video video) {
        if (query.isEmpty() || matches(video.title)) {
            return video.bookmarks;
        }

        List<Bookmark> matches = new ArrayList<>();
        for (Bookmark bookmark : video.bookmarks) {
            if (matches(bookmark.label)) {
                matches.add(bookmark);
            }
        }
        return matches;
    }

    private boolean matches(String text) {
        return text.toLowerCase(Locale.getDefault()).contains(query);
    }

    private void showMessage(String message) {
        TextView messageView = createText(message, 14);
        messageView.setAlpha(SECONDARY_TEXT_ALPHA);
        messageView.setGravity(Gravity.CENTER);
        messageView.setPadding(Dim.dp32, Dim.dp24, Dim.dp32, Dim.dp24);
        listContainer.addView(messageView);
    }

    private TextView createTitle(String title) {
        TextView titleView = createText(title, 18);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setPadding(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp12);
        return titleView;
    }

    private View createVideoRow(Video video) {
        LinearLayout row = SearchResultsSheet.createRowContainer(context);
        row.setOnClickListener(view -> {
            // The videos are listed by their last bookmark, which is where the video opens.
            long createdMillis = -1;
            long timeMillis = 0;
            for (Bookmark bookmark : video.bookmarks) {
                if (bookmark.createdMillis > createdMillis) {
                    createdMillis = bookmark.createdMillis;
                    timeMillis = bookmark.timeMillis;
                }
            }
            open(video.videoId, timeMillis);
        });

        ImageView thumbnail = SearchResultsSheet.createThumbnailView(context);
        LinearLayout.LayoutParams thumbnailParams =
                new LinearLayout.LayoutParams(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT);
        thumbnailParams.setMarginEnd(Dim.dp12);
        row.addView(thumbnail, thumbnailParams);
        SearchResultsSheet.loadThumbnail(thumbnail,
                "https://i.ytimg.com/vi/" + video.videoId + "/mqdefault.jpg");

        TextView title = createText(video.title.isEmpty() ? video.videoId : video.title, 14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        return row;
    }

    private View createBookmarkRow(Video video, Bookmark bookmark) {
        LinearLayout row = SearchResultsSheet.createRowContainer(context);
        row.setMinimumHeight(Dim.dp48);
        row.setOnClickListener(view -> open(video.videoId, bookmark.timeMillis));
        row.setOnLongClickListener(view -> {
            edit(video, bookmark);
            return true;
        });

        TextView time = createText(VideoBookmarks.formatTime(bookmark.timeMillis), 14);
        time.setTypeface(Typeface.DEFAULT_BOLD);
        time.setMinWidth(TIME_MIN_WIDTH);
        row.addView(time);

        if (!bookmark.label.isEmpty()) {
            TextView label = createText(bookmark.label, 14);
            label.setSingleLine();
            label.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }

        return row;
    }

    private TextView createText(String text, int textSizeSp) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(ThemeUtils.getAppForegroundColor());
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        return view;
    }

    /**
     * Seeks to the bookmark if its video is playing, otherwise opens the video at the bookmark.
     */
    private void open(String bookmarkVideoId, long timeMillis) {
        dialog.dismiss();

        if (timeMillis > 0 && bookmarkVideoId.equals(VideoInformation.getVideoId())) {
            VideoInformation.seekTo(timeMillis);
            return;
        }

        String url = "https://www.youtube.com/watch?v=" + bookmarkVideoId
                + (timeMillis > 0 ? "&t=" + timeMillis / 1000 + "s" : "");
        Utils.runOnMainThreadDelayed(() -> LoadVideoPatch.openUrl(url, false),
                DIALOG_ANIMATION_DURATION_MILLISECONDS);
    }

    /**
     * Asks for the label of the bookmark, with a button to delete it.
     */
    private void edit(Video video, Bookmark bookmark) {
        try {
            EditText editText = CustomDialog.createEditText(context);
            editText.setHint(str("morphe_video_bookmarks_label_hint"));
            editText.setSingleLine(true);
            editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            editText.setText(bookmark.label);
            editText.setSelection(bookmark.label.length());

            new CustomDialog.Builder(context)
                    .setTitle(VideoBookmarks.formatTime(bookmark.timeMillis))
                    .setEditText(editText)
                    .setOkButton(str("morphe_settings_save"), () -> {
                        VideoBookmarks.rename(video.videoId, bookmark, editText.getText().toString().trim());
                        showBookmarks();
                    })
                    .setCancelButton()
                    .setNeutralButton(str("morphe_video_bookmarks_delete"), () -> {
                        VideoBookmarks.remove(video.videoId, bookmark);
                        showBookmarks();
                    })
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "edit failure", ex);
        }
    }
}
