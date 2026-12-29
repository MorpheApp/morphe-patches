/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6374
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.sponsorblock;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.text.NumberFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController;
import app.morphe.extension.shared.sponsorblock.VotedSegments;
import app.morphe.extension.shared.sponsorblock.objects.CategoryBehaviour;
import app.morphe.extension.shared.sponsorblock.objects.SegmentCategory;
import app.morphe.extension.shared.sponsorblock.objects.SponsorChapter;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment.SegmentVote;
import app.morphe.extension.shared.sponsorblock.requests.SBRequester;
import app.morphe.extension.shared.sponsorblock.requests.SBRequester.SegmentSubmitAction;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.VoteRow;
import app.morphe.extension.youtube.shared.PipDismissHelper;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoState;
import app.morphe.extension.youtube.sponsorblock.ui.SponsorBlockViewController;

/**
 * Not thread safe. All fields/methods must be accessed from the main thread.
 */
public class SponsorBlockUtils {
    private static final int LOCKED_COLOR = Color.parseColor("#FFC83D");
    /**
     * Low enough to keep the video and the marked times in the seekbar visible above the sheet in portrait.
     */
    private static final int CATEGORIES_MAX_HEIGHT_PERCENT = 35;
    private static final String MANUAL_EDIT_TIME_TEXT_HINT = "hh:mm:ss.sss";
    private static final Pattern manualEditTimePattern
            = Pattern.compile("((\\d{1,2}):)?(\\d{1,2}):(\\d{2})(\\.(\\d{1,3}))?");
    private static final NumberFormat statsNumberFormatter = NumberFormat.getNumberInstance();

    private static long newSponsorSegmentStartMillis = -1;
    private static long newSponsorSegmentEndMillis = -1;
    private static boolean newSponsorSegmentPreviewed;
    /**
     * Video that a seek moved to its start while the video was not playing, until the next seek
     * or until the video plays again.
     */
    private static volatile String videoSeekedToStartId;

    static {
        VideoState.getOnChange().addObserver(state -> {
            if (state == VideoState.PLAYING) {
                videoSeekedToStartId = null;
            }
        });
    }

    private SponsorBlockUtils() {
    }

    /**
     * Picks a category, and submits it with a button.
     *
     * @param time        Start and end of the segment.
     * @param onlyEnabled If a category that is turned off in the settings cannot be picked.
     */
    private static void showCategorySheet(Context context, String time, SegmentCategory[] options,
                                          boolean onlyEnabled, Consumer<SegmentCategory> onSubmit) {
        LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context,
                str("morphe_sb_new_segment_choose_category"));
        SheetBottomDialog.SlideDialog dialog = SheetBottomDialog.createSlideDialog(context, mainLayout);

        TextView timeView = CustomDialog.createSecondaryText(context, time, 14);
        timeView.setGravity(Gravity.CENTER);
        timeView.setPadding(0, 0, 0, Dim.dp16);
        mainLayout.addView(timeView);

        ChoiceGroup<SegmentCategory> categories = ChoiceGroup.list(context);
        Button submit = CustomDialog.createAccentButton(context, str("morphe_submit"), () -> {
            dialog.dismiss();
            onSubmit.accept(categories.getChecked());
        });
        CustomDialog.setEnabled(submit, false);

        categories.setOptions(List.of(options), SegmentCategory::getTitleWithColorDot);
        categories.setOnPicked(category -> {
            final boolean usable = !onlyEnabled || category.behaviour != CategoryBehaviour.IGNORE;
            if (!usable) {
                // A snackbar is behind the sheet.
                Utils.showToastLong(str("morphe_sb_new_segment_disabled_category"));
                categories.setChecked(null);
            }
            CustomDialog.setEnabled(submit, usable);
        });
        SheetBottomDialog.addScrollableContent(mainLayout, categories.getView(), CATEGORIES_MAX_HEIGHT_PERCENT);
        mainLayout.addView(CustomDialog.createButtonRow(context, submit));

        PipDismissHelper.dismissOnPip(dialog);
        dialog.show();
    }

    static void setNewSponsorSegmentPreviewed() {
        newSponsorSegmentPreviewed = true;
        Utils.runOnMainThreadNowOrLater(SponsorBlockViewController::updateNewSegmentLayout);
    }

    static void clearUnsubmittedSegmentTimes() {
        newSponsorSegmentEndMillis = newSponsorSegmentStartMillis = -1;
        newSponsorSegmentPreviewed = false;
        Utils.runOnMainThreadNowOrLater(SponsorBlockViewController::updateNewSegmentLayout);
    }

    /**
     * Changed times have to be previewed again before the segment can be submitted.
     */
    private static void setNewSegmentTime(boolean isStart, long time) {
        if (isStart) {
            newSponsorSegmentStartMillis = time;
        } else {
            newSponsorSegmentEndMillis = time;
        }
        newSponsorSegmentPreviewed = false;
        SegmentPlaybackController.removeUnsubmittedSegments();
        SponsorBlockViewController.updateNewSegmentLayout();
    }

    /**
     * @return The marked start or end of the new segment, or null if it is not marked.
     */
    @Nullable
    public static String getNewSegmentTimeText(boolean isStart) {
        final long time = isStart ? newSponsorSegmentStartMillis : newSponsorSegmentEndMillis;
        return time < 0 ? null : formatSegmentTime(time);
    }

    public static boolean isNewSegmentPreviewed() {
        return newSponsorSegmentPreviewed;
    }

    /**
     * Draws the marked times in the seekbar while the panel of the new segment is open.
     */
    static void drawNewSegment(Canvas canvas, float posY) {
        try {
            if (!SponsorBlockViewController.isNewSegmentLayoutVisible()
                    || SegmentPlaybackController.isAdProgressTextVisible()) return;

            final long start = newSponsorSegmentStartMillis;
            final long end = newSponsorSegmentEndMillis;
            final long videoLength = VideoInformation.getVideoLength();
            if (videoLength <= 0 || (start < 0 && end < 0)) return;

            Paint paint = SegmentCategory.UNSUBMITTED.paint;
            if (start >= 0 && end > start) {
                SegmentPlaybackController.drawTimeBar(canvas, posY, videoLength, start, end, paint);
                return;
            }
            if (start >= 0) {
                SegmentPlaybackController.drawTimeBar(canvas, posY, videoLength, start, start, paint);
            }
            if (end >= 0) {
                SegmentPlaybackController.drawTimeBar(canvas, posY, videoLength, end, end, paint);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "drawNewSegment failure", ex);
        }
    }

    private static void submitNewSegment(SegmentCategory segmentCategory) {
        try {
            Utils.verifyOnMainThread();
            final boolean isHighlight = segmentCategory == SegmentCategory.HIGHLIGHT;
            final long start = newSponsorSegmentStartMillis;
            final long end = (isHighlight ? start : newSponsorSegmentEndMillis);
            String videoId = VideoInformation.getVideoId();
            final long videoLength = VideoInformation.getVideoLength();
            SegmentSubmitAction submitType = isHighlight ? SegmentSubmitAction.HIGHLIGHT : SegmentSubmitAction.SKIP;

            if (start < 0 || end < 0 || videoLength <= 0 || videoId.isEmpty()
                    || (!isHighlight && start >= end)) {
                Logger.printException(() -> "Invalid parameters");
                return;
            }

            clearUnsubmittedSegmentTimes();
            SponsorBlockViewController.hideNewSegmentLayout();
            Utils.runOnBackgroundThread(() -> {
                try {
                    SBRequester.submitSegments(videoId, segmentCategory, submitType, start, end, videoLength);
                    SegmentPlaybackController.executeDownloadSegments(videoId);
                } catch (Exception ex) {
                    Logger.printException(() -> "submitNewSegment failure", ex);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "submitNewSegment failure", ex);
        }
    }

    /**
     * Injection point.
     * Called when the player seeks, such as with the seekbar or the rewind button of the new segment.
     *
     * @param seekTime The time the player seeks to, which is before the start of the video
     *                 when a relative seek goes past the start.
     */
    @SuppressWarnings("unused")
    public static void onVideoSeek(long seekTime) {
        videoSeekedToStartId = seekTime <= 0 && VideoState.getCurrent() != VideoState.PLAYING
                ? VideoInformation.getVideoId()
                : null;
    }

    /**
     * @return The current video time for a new segment, or the start of the video after a seek to the start.
     *         A seek to the start of a video lands on its first frame, which some formats, such as H.264,
     *         have after the start, such as at 40 ms.
     */
    private static long getNewSegmentVideoTime() {
        return VideoInformation.getVideoId().equals(videoSeekedToStartId)
                ? 0
                : VideoInformation.getVideoTime();
    }

    public static void onMarkTimeClicked(boolean isStart) {
        try {
            Utils.verifyOnMainThread();
            final long videoLength = VideoInformation.getVideoLength();
            setNewSegmentTime(isStart, !isStart && VideoState.getCurrent() == VideoState.ENDED && videoLength > 0
                    ? videoLength
                    : getNewSegmentVideoTime());
        } catch (Exception ex) {
            Logger.printException(() -> "onMarkTimeClicked failure", ex);
        }
    }

    public static void onEditTimeClicked(boolean isStart) {
        try {
            Utils.verifyOnMainThread();
            Context context = SponsorBlockViewController.getOverLaysViewGroupContext();
            EditText editText = new EditText(context);
            editText.setHint(MANUAL_EDIT_TIME_TEXT_HINT);
            editText.setText(getNewSegmentTimeText(isStart));

            new CustomDialog.Builder(context)
                    .setTitle(str(isStart ? "morphe_sb_new_segment_time_start" : "morphe_sb_new_segment_time_end"))
                    .setEditText(editText)
                    .setOkButton(() -> {
                        final long time = parseSegmentTime(editText.getText().toString());
                        if (time < 0) {
                            Utils.showSnackbarLong(str("morphe_sb_new_segment_edit_by_hand_parse_error"));
                        } else {
                            setNewSegmentTime(isStart, time);
                        }
                    })
                    .setCancelButton()
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "onEditTimeClicked failure", ex);
        }
    }

    public static void onPublishClicked() {
        try {
            Utils.verifyOnMainThread();
            Context context = SponsorBlockViewController.getOverLaysViewGroupContext();

            final boolean hasStart = newSponsorSegmentStartMillis >= 0;
            final boolean hasEnd = newSponsorSegmentEndMillis >= 0;

            if (!hasStart) {
                Utils.showSnackbarShort(str("morphe_sb_new_segment_mark_locations_first"));
                return;
            }

            if (!hasEnd) {
                // Only start marked - offer to submit start as highlight.
                new CustomDialog.Builder(context)
                        .setTitle(str("morphe_sb_new_segment_highlight_title"))
                        .setMessage(str("morphe_sb_new_segment_highlight_content",
                                formatSegmentTime(newSponsorSegmentStartMillis)))
                        .setOkButton(str("morphe_sb_new_segment_highlight_title"),
                                () -> submitNewSegment(SegmentCategory.HIGHLIGHT))
                        .setCancelButton()
                        .show();
                return;
            }

            // Both start and end marked.
            if (newSponsorSegmentStartMillis >= newSponsorSegmentEndMillis) {
                Utils.showSnackbarShort(str("morphe_sb_new_segment_start_is_before_end"));
                return;
            }

            if (!newSponsorSegmentPreviewed) {
                Utils.showSnackbarShort(str("morphe_sb_new_segment_preview_segment_first"));
                return;
            }

            final long segmentLength = (newSponsorSegmentEndMillis - newSponsorSegmentStartMillis) / 1000;
            showCategorySheet(context,
                    formatTimeRange(newSponsorSegmentStartMillis, newSponsorSegmentEndMillis)
                            + " · " + getTimeSavedString(segmentLength),
                    SegmentCategory.categoriesWithoutUnsubmitted(), true, SponsorBlockUtils::submitNewSegment);
        } catch (Exception ex) {
            Logger.printException(() -> "onPublishClicked failure", ex);
        }
    }

    /**
     * Shows the segments and chapters of the video to vote on, and a button to create a new segment.
     */
    public static void showSegmentsSheet(Context context) {
        try {
            Utils.verifyOnMainThread();
            LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context,
                    str("morphe_sponsorblock_screen_title"));
            SheetBottomDialog.SlideDialog dialog = SheetBottomDialog.createSlideDialog(context, mainLayout);

            LinearLayout listLayout = new LinearLayout(context);
            listLayout.setOrientation(LinearLayout.VERTICAL);

            Map<String, SegmentVote> userVotes = VotedSegments.loadAll();
            SponsorSegment[] segments = SegmentPlaybackController.getAllSegments();
            if (segments != null) {
                for (SponsorSegment segment : segments) {
                    if (segment.category == SegmentCategory.UNSUBMITTED) {
                        continue;
                    }

                    final boolean isHighlight = segment.category == SegmentCategory.HIGHLIGHT;
                    String time = isHighlight
                            ? formatSegmentTime(segment.start)
                            : formatTimeRange(segment.start, segment.end);
                    LinearLayout row = createVoteRow(context, dialog, segment.category.getTitleWithColorDot(),
                            time, segment.UUID, segment.votes, segment.isLocked, userVotes.get(segment.UUID));
                    setRowSeek(row, dialog, () -> SegmentPlaybackController.seekToSegment(segment));
                    // Highlight segments cannot change category.
                    if (!isHighlight) {
                        VoteRow.addButton(row, "pencil", str("morphe_sb_vote_category"), false, () -> {
                            dialog.dismiss();
                            showCategorySheet(context, time, SegmentCategory.categoriesWithoutHighlights(), false,
                                    category -> SBRequester.voteToChangeCategoryOnBackgroundThread(segment, category));
                        });
                    }
                    listLayout.addView(row);
                }
            }

            SponsorChapter[] chapters = SegmentPlaybackController.getChapters();
            if (chapters != null) {
                for (SponsorChapter chapter : chapters) {
                    LinearLayout row = createVoteRow(context, dialog,
                            str("morphe_sb_vote_chapter_title", chapter.title),
                            formatTimeRange(chapter.start, chapter.end),
                            chapter.UUID, chapter.votes, chapter.isLocked, userVotes.get(chapter.UUID));
                    setRowSeek(row, dialog, () -> VideoInformation.seekTo(chapter.start));
                    listLayout.addView(row);
                }
            }

            if (listLayout.getChildCount() == 0) {
                listLayout.addView(CustomDialog.createEmptyText(context, str("morphe_sb_vote_no_segments")));
            }
            SheetBottomDialog.addScrollableContent(mainLayout, listLayout);

            mainLayout.addView(CustomDialog.createButtonRow(context, CustomDialog.createAccentButton(context,
                    str("morphe_sb_new_segment_create"), () -> {
                        dialog.dismiss();
                        SponsorBlockViewController.showNewSegmentLayout();
                    })));

            PipDismissHelper.dismissOnPip(dialog);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showSegmentsSheet failure", ex);
        }
    }

    /**
     * Closes the sheet and seeks when the row is tapped outside its buttons.
     */
    private static void setRowSeek(LinearLayout row, SheetBottomDialog.SlideDialog dialog, Runnable seek) {
        String videoId = SegmentPlaybackController.getCurrentVideoId();
        row.setBackgroundResource(ThemeUtils.getThemeResourceId(row.getContext(),
                android.R.attr.selectableItemBackground));
        row.setOnClickListener(v -> {
            try {
                dialog.dismiss();
                // The next video can start while the sheet is open.
                if (Objects.equals(videoId, SegmentPlaybackController.getCurrentVideoId())) {
                    seek.run();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "setRowSeek failure", ex);
            }
        });
    }

    private static LinearLayout createVoteRow(Context context, SheetBottomDialog.SlideDialog dialog,
                                              CharSequence title, String time, String uuid, int votes,
                                              boolean isLocked, @Nullable SegmentVote currentVote) {
        final boolean isDownvoted = currentVote == SegmentVote.DOWNVOTE;
        List<CharSequence> details = new ArrayList<>(4);
        details.add(time);
        details.add(str("morphe_sb_vote_segment_votes", statsNumberFormatter.format(votes)));
        if (isLocked) {
            SpannableString locked = new SpannableString(str("morphe_sb_vote_segment_locked"));
            // The votes of a VIP user also change locked segments.
            if (Settings.SB_USER_IS_VIP.get()) {
                locked.setSpan(new ForegroundColorSpan(LOCKED_COLOR),
                        0, locked.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            details.add(locked);
        }
        if (isDownvoted) {
            details.add(str("morphe_sb_vote_segment_hidden"));
        }

        return VoteRow.create(context, null, title, details, true,
                currentVote == SegmentVote.UPVOTE, isDownvoted, downvote -> {
            // The sheet is closed first, so a vote is not sent twice.
            dialog.dismiss();
            SegmentVote tapped = downvote ? SegmentVote.DOWNVOTE : SegmentVote.UPVOTE;
            SBRequester.voteOnBackgroundThread(uuid, tapped == currentVote ? SegmentVote.UNDO : tapped);
        });
    }

    public static void onPreviewClicked() {
        try {
            Utils.verifyOnMainThread();
            if (newSponsorSegmentStartMillis < 0 || newSponsorSegmentEndMillis < 0) {
                Utils.showSnackbarShort(str("morphe_sb_new_segment_mark_locations_first"));
            } else if (newSponsorSegmentStartMillis >= newSponsorSegmentEndMillis) {
                Utils.showSnackbarShort(str("morphe_sb_new_segment_start_is_before_end"));
            } else {
                SegmentPlaybackController.removeUnsubmittedSegments(); // If user hits preview more than once before playing.
                SegmentPlaybackController.addUnsubmittedSegment(
                        new SponsorSegment(SegmentCategory.UNSUBMITTED, null,
                                newSponsorSegmentStartMillis, newSponsorSegmentEndMillis, false, 0));
                VideoInformation.seekTo(newSponsorSegmentStartMillis - 2000);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPreviewClicked failure", ex);
        }
    }

    public static void showErrorDialog(String dialogMessage) {
        Utils.runOnMainThreadNowOrLater(() -> {
            CustomDialog customDialog = new CustomDialog.Builder(
                    SponsorBlockViewController.getOverLaysViewGroupContext())
                    .setMessage(dialogMessage)
                    .setOkButton()
                    .build();
            customDialog.getDialog().setCancelable(false);
            customDialog.show();
        });
    }

    public static String getNumberOfSkipsString(int viewCount) {
        return statsNumberFormatter.format(viewCount);
    }

    private static long parseSegmentTime(String time) {
        Matcher matcher = manualEditTimePattern.matcher(time);
        if (!matcher.matches()) {
            return -1;
        }
        String hoursStr = matcher.group(2); // Hours are optional.
        String minutesStr = matcher.group(3);
        String secondsStr = matcher.group(4);
        String millisecondsStr = matcher.group(6); // Milliseconds are optional.

        try {
            final int hours = (hoursStr != null) ? Integer.parseInt(hoursStr) : 0;
            //noinspection ConstantConditions
            final int minutes = Integer.parseInt(minutesStr);
            //noinspection ConstantConditions
            final int seconds = Integer.parseInt(secondsStr);
            final int milliseconds;
            if (millisecondsStr != null) {
                // Pad out with zeros if not all decimal places were used.
                millisecondsStr = String.format(Locale.US, "%-3s", millisecondsStr).replace(' ', '0');
                milliseconds = Integer.parseInt(millisecondsStr);
            } else {
                milliseconds = 0;
            }

            return (hours * 3600000L) + (minutes * 60000L) + (seconds * 1000L) + milliseconds;
        } catch (NumberFormatException ex) {
            Logger.printInfo(() -> "Time format exception: " + time, ex);
            return -1;
        }
    }

    private static String formatTimeRange(long start, long end) {
        return str("morphe_sb_vote_segment_time_to_from", formatSegmentTime(start), formatSegmentTime(end));
    }

    private static String formatSegmentTime(long segmentTime) {
        // Use same time formatting as shown in the video player.
        final long videoLength = VideoInformation.getVideoLength();

        // Cannot use DateFormatter, as videos over 24 hours will roll over and not display correctly.
        final long hours = TimeUnit.MILLISECONDS.toHours(segmentTime);
        final long minutes = TimeUnit.MILLISECONDS.toMinutes(segmentTime) % 60;
        final long seconds = TimeUnit.MILLISECONDS.toSeconds(segmentTime) % 60;
        final long milliseconds = segmentTime % 1000;

        String formatPattern;
        Object[] formatArgs = {minutes, seconds, milliseconds};

        if (videoLength < (10 * 60 * 1000)) {
            formatPattern = "%01d:%02d.%03d"; // Less than 10 minutes.
        } else if (videoLength < (60 * 60 * 1000)) {
            formatPattern = "%02d:%02d.%03d"; // Less than 1 hour.
        } else if (videoLength < (10 * 60 * 60 * 1000)) {
            formatPattern = "%01d:%02d:%02d.%03d"; // Less than 10 hours.
            formatArgs = new Object[]{hours, minutes, seconds, milliseconds};
        } else {
            formatPattern = "%02d:%02d:%02d.%03d"; // Why is this on YouTube?
            formatArgs = new Object[]{hours, minutes, seconds, milliseconds};
        }

        return String.format(Locale.US, formatPattern, formatArgs);
    }

    public static String getTimeSavedString(long totalSecondsSaved) {
        Duration duration = Duration.ofSeconds(totalSecondsSaved);
        final long hours = duration.toHours();
        final long minutes = duration.toMinutes() % 60;

        // Format all numbers so non-western numbers use a consistent appearance.
        String minutesFormatted = statsNumberFormatter.format(minutes);
        if (hours > 0) {
            String hoursFormatted = statsNumberFormatter.format(hours);
            return str("morphe_sb_stats_saved_hour_format", hoursFormatted, minutesFormatted);
        }

        final long seconds = duration.getSeconds() % 60;
        String secondsFormatted = statsNumberFormatter.format(seconds);
        if (minutes > 0) {
            return str("morphe_sb_stats_saved_minute_format", minutesFormatted, secondsFormatted);
        }

        return str("morphe_sb_stats_saved_second_format", secondsFormatted);
    }
}
