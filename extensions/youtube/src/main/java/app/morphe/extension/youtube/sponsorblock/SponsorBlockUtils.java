/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.sponsorblock;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.util.Pair;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.lang.ref.WeakReference;
import java.text.NumberFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController;
import app.morphe.extension.shared.sponsorblock.objects.CategoryBehaviour;
import app.morphe.extension.shared.sponsorblock.objects.SegmentCategory;
import app.morphe.extension.shared.sponsorblock.objects.SponsorChapter;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment.SegmentVote;
import app.morphe.extension.shared.sponsorblock.requests.SBRequester;
import app.morphe.extension.shared.sponsorblock.requests.SBRequester.SegmentSubmitAction;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoState;
import app.morphe.extension.youtube.sponsorblock.ui.SponsorBlockViewController;

/**
 * Not thread safe. All fields/methods must be accessed from the main thread.
 */
public class SponsorBlockUtils {
    private static final int LOCKED_COLOR = Color.parseColor("#FFC83D");
    /**
     * Text size and opacity of the score line in the segment list,
     * the same as the details of the DeArrow vote dialog.
     */
    private static final float SCORE_TEXT_SIZE = 13f / 16f;
    private static final int SCORE_TEXT_ALPHA = 179; // 70% opacity.
    private static final String MANUAL_EDIT_TIME_TEXT_HINT = "hh:mm:ss.sss";
    private static final Pattern manualEditTimePattern
            = Pattern.compile("((\\d{1,2}):)?(\\d{1,2}):(\\d{2})(\\.(\\d{1,3}))?");
    private static final NumberFormat statsNumberFormatter = NumberFormat.getNumberInstance();

    private static long newSponsorSegmentDialogShownMillis;
    private static long newSponsorSegmentStartMillis = -1;
    private static long newSponsorSegmentEndMillis = -1;
    private static boolean newSponsorSegmentPreviewed;
    private static SegmentCategory newUserCreatedSegmentCategory;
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

    private static final DialogInterface.OnClickListener segmentTypeListener = new DialogInterface.OnClickListener() {
        @Override
        public void onClick(DialogInterface dialog, int which) {
            try {
                SegmentCategory category = SegmentCategory.categoriesWithoutUnsubmitted()[which];
                final boolean enableButton;
                if (category.behaviour == CategoryBehaviour.IGNORE) {
                    Utils.showSnackbarLong(str("morphe_sb_new_segment_disabled_category"));
                    enableButton = false;
                } else {
                    newUserCreatedSegmentCategory = category;
                    enableButton = true;
                }

                ((AlertDialog) dialog)
                        .getButton(DialogInterface.BUTTON_POSITIVE)
                        .setEnabled(enableButton);
            } catch (Exception ex) {
                Logger.printException(() -> "segmentTypeListener failure", ex);
            }
        }
    };
    private static final DialogInterface.OnClickListener segmentCategorySelectedDialogListener = (dialog, which) -> {
        dialog.dismiss();
        submitNewSegment();
    };
    private static final EditByHandSaveDialogListener editByHandSaveDialogListener = new EditByHandSaveDialogListener();
    private static void showEditByHandInputDialog(boolean isStart, Context context) {
        final EditText textView = new EditText(context);
        textView.setHint(MANUAL_EDIT_TIME_TEXT_HINT);
        if (isStart) {
            if (newSponsorSegmentStartMillis >= 0)
                textView.setText(formatSegmentTime(newSponsorSegmentStartMillis));
        } else {
            if (newSponsorSegmentEndMillis >= 0)
                textView.setText(formatSegmentTime(newSponsorSegmentEndMillis));
        }

        editByHandSaveDialogListener.settingStart = isStart;
        editByHandSaveDialogListener.editTextRef = new WeakReference<>(textView);

        Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                context,
                str(isStart ? "morphe_sb_new_segment_time_start" : "morphe_sb_new_segment_time_end"),
                null,
                textView,
                null,
                () -> editByHandSaveDialogListener.saveTime(false),
                null,
                str("morphe_sb_new_segment_now"),
                () -> editByHandSaveDialogListener.saveTime(true),
                true
        );
        dialogPair.first.show();
    }
    private static CharSequence[] getVoteOptionTitles(SegmentVote[] voteOptions, boolean isLocked) {
        final int voteOptionsLength = voteOptions.length;
        final boolean userIsVip = Settings.SB_USER_IS_VIP.get();
        CharSequence[] items = new CharSequence[voteOptionsLength];

        for (int i = 0; i < voteOptionsLength; i++) {
            SegmentVote voteOption = voteOptions[i];
            CharSequence title = voteOption.title.toString();
            if (userIsVip && isLocked && voteOption.highlightIfVipAndVideoIsLocked) {
                SpannableString coloredTitle = new SpannableString(title);
                coloredTitle.setSpan(new ForegroundColorSpan(LOCKED_COLOR),
                        0, title.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                title = coloredTitle;
            }
            items[i] = title;
        }
        return items;
    }

    private static void onSegmentVoteClicked(Context context, SponsorSegment segment) {
        try {
            SegmentVote[] voteOptions = (segment.category == SegmentCategory.HIGHLIGHT)
                    ? SegmentVote.voteTypesWithoutCategoryChange // Highlight segments cannot change category.
                    : SegmentVote.values();
            CharSequence[] items = getVoteOptionTitles(voteOptions, segment.isLocked);

            new AlertDialog.Builder(context).setItems(items, (dialog1, which1) -> {
                SegmentVote voteOption = voteOptions[which1];
                switch (voteOption) {
                    case UPVOTE:
                    case DOWNVOTE:
                        SBRequester.voteForSegmentOnBackgroundThread(segment, voteOption);
                        break;
                    case CATEGORY_CHANGE:
                        onNewCategorySelect(segment, context);
                        break;
                }
            }).show();
        } catch (Exception ex) {
            Logger.printException(() -> "onSegmentVoteClicked failure", ex);
        }
    }

    private static void onChapterVoteClicked(Context context, SponsorChapter chapter) {
        try {
            // Chapters have only one category.
            SegmentVote[] voteOptions = SegmentVote.voteTypesWithoutCategoryChange;
            CharSequence[] items = getVoteOptionTitles(voteOptions, chapter.isLocked);

            new AlertDialog.Builder(context).setItems(items, (dialog, which) -> {
                SegmentVote voteOption = voteOptions[which];
                SBRequester.voteForChapterOnBackgroundThread(chapter, voteOption,
                        voteOption == SegmentVote.DOWNVOTE
                                ? () -> SegmentPlaybackController.removeChapter(chapter)
                                : null);
            }).show();
        } catch (Exception ex) {
            Logger.printException(() -> "onChapterVoteClicked failure", ex);
        }
    }

    private SponsorBlockUtils() {
    }

    static void setNewSponsorSegmentPreviewed() {
        newSponsorSegmentPreviewed = true;
    }

    static void clearUnsubmittedSegmentTimes() {
        newSponsorSegmentDialogShownMillis = 0;
        newSponsorSegmentEndMillis = newSponsorSegmentStartMillis = -1;
        newSponsorSegmentPreviewed = false;
    }

    private static void submitNewSegment() {
        try {
            Utils.verifyOnMainThread();
            final SegmentCategory segmentCategory = newUserCreatedSegmentCategory;
            final boolean isHighlight = segmentCategory == SegmentCategory.HIGHLIGHT;
            final long start = newSponsorSegmentStartMillis;
            final long end = (isHighlight ? start : newSponsorSegmentEndMillis);
            final String videoId = VideoInformation.getVideoId();
            final long videoLength = VideoInformation.getVideoLength();
            SegmentSubmitAction submitType = isHighlight ? SegmentSubmitAction.HIGHLIGHT : SegmentSubmitAction.SKIP;

            if (start < 0 || end < 0 || videoLength <= 0 || videoId.isEmpty() || segmentCategory == null
                    || (!isHighlight && start >= end)) {
                Logger.printException(() -> "Invalid parameters");
                return;
            }

            clearUnsubmittedSegmentTimes();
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

    public static void onMarkLocationClicked() {
        try {
            Utils.verifyOnMainThread();
            newSponsorSegmentDialogShownMillis = getNewSegmentVideoTime();
            Context context = SponsorBlockViewController.getOverLaysViewGroupContext();

            Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                    context,
                    str("morphe_sb_new_segment_title"),
                    str("morphe_sb_new_segment_mark_time_as_question",
                            formatSegmentTime(newSponsorSegmentDialogShownMillis)),
                    null,
                    str("morphe_sb_new_segment_mark_end"),
                    () -> {
                        final long videoLength = VideoInformation.getVideoLength();
                        newSponsorSegmentEndMillis =
                                VideoState.getCurrent() == VideoState.ENDED && videoLength > 0
                                        ? videoLength
                                        : newSponsorSegmentDialogShownMillis;
                    },
                    null,
                    str("morphe_sb_new_segment_mark_start"),
                    () -> newSponsorSegmentStartMillis = newSponsorSegmentDialogShownMillis,
                    true,
                    false
            );
            dialogPair.first.show();
        } catch (Exception ex) {
            Logger.printException(() -> "onMarkLocationClicked failure", ex);
        }
    }

    public static void onPublishClicked() {
        try {
            Utils.verifyOnMainThread();
            Context context = SponsorBlockViewController.getOverLaysViewGroupContext();

            final boolean hasStart = newSponsorSegmentStartMillis >= 0;
            final boolean hasEnd = newSponsorSegmentEndMillis >= 0;

            if (!hasStart && !hasEnd) {
                Utils.showSnackbarShort(str("morphe_sb_new_segment_mark_locations_first"));
                return;
            }

            if (hasStart && !hasEnd) {
                // Only start marked - offer to submit start as highlight.
                Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                        context,
                        str("morphe_sb_new_segment_highlight_title"),
                        str("morphe_sb_new_segment_highlight_content",
                                formatSegmentTime(newSponsorSegmentStartMillis)),
                        null,
                        str("morphe_sb_new_segment_highlight_title"),
                        () -> {
                            newUserCreatedSegmentCategory = SegmentCategory.HIGHLIGHT;
                            newSponsorSegmentEndMillis = newSponsorSegmentStartMillis;
                            submitNewSegment();
                        },
                        () -> {}, null, null, true
                );
                dialogPair.first.show();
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

            // Normal segment submit flow - show confirm then category picker.
            final long segmentLength = (newSponsorSegmentEndMillis - newSponsorSegmentStartMillis) / 1000;
            Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                    context,
                    str("morphe_sb_new_segment_confirm_title"),
                    str("morphe_sb_new_segment_confirm_content",
                            formatSegmentTime(newSponsorSegmentStartMillis),
                            formatSegmentTime(newSponsorSegmentEndMillis),
                            getTimeSavedString(segmentLength)),
                    null,
                    str("morphe_submit"),
                    () -> {
                        SponsorBlockViewController.hideNewSegmentLayout();
                        CharSequence[] titles = getTitlesWithColorDot(
                                SegmentCategory.categoriesWithoutUnsubmitted());
                        newUserCreatedSegmentCategory = null;
                        new AlertDialog.Builder(SponsorBlockViewController.getOverLaysViewGroupContext())
                                .setTitle(str("morphe_sb_new_segment_choose_category"))
                                .setSingleChoiceItems(titles, -1, segmentTypeListener)
                                .setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(android.R.string.ok, segmentCategorySelectedDialogListener)
                                .show()
                                .getButton(DialogInterface.BUTTON_POSITIVE)
                                .setEnabled(false);
                    },
                    () -> {}, null, null, true
            );
            dialogPair.first.show();
        } catch (Exception ex) {
            Logger.printException(() -> "onPublishClicked failure", ex);
        }
    }

    public static void onVotingClicked(Context context) {
        try {
            Utils.verifyOnMainThread();
            SponsorSegment[] segments = SegmentPlaybackController.getSegments();
            SponsorChapter[] chapters = SegmentPlaybackController.getChapters();

            List<CharSequence> titleList = new ArrayList<>();
            List<Runnable> voteActions = new ArrayList<>();
            if (segments != null) {
                for (SponsorSegment segment : segments) {
                    if (segment.category == SegmentCategory.UNSUBMITTED) {
                        continue;
                    }

                    String startTime = formatSegmentTime(segment.start);
                    String time = segment.category == SegmentCategory.HIGHLIGHT
                            ? startTime
                            : str("morphe_sb_vote_segment_time_to_from", startTime, formatSegmentTime(segment.end));
                    titleList.add(createVoteItemTitle(segment.category.getTitleWithColorDot(),
                            time, segment.votes, segment.isLocked));
                    voteActions.add(() -> onSegmentVoteClicked(context, segment));
                }
            }
            if (chapters != null) {
                for (SponsorChapter chapter : chapters) {
                    String time = str("morphe_sb_vote_segment_time_to_from",
                            formatSegmentTime(chapter.start), formatSegmentTime(chapter.end));
                    titleList.add(createVoteItemTitle(str("morphe_sb_vote_chapter_title", chapter.title),
                            time, chapter.votes, chapter.isLocked));
                    voteActions.add(() -> onChapterVoteClicked(context, chapter));
                }
            }

            if (titleList.isEmpty()) {
                // Button is hidden if no segments or chapters exist.
                // But if prior video had segments, and current video does not,
                // then the button persists until the overlay fades out (this is intentional, as abruptly hiding the button is jarring).
                Utils.showSnackbarShort(str("morphe_sb_vote_no_segments"));
                return;
            }

            CharSequence[] titles = titleList.toArray(new CharSequence[0]);
            new AlertDialog.Builder(context).setItems(titles, (dialog, which) ->
                    voteActions.get(which).run()).show();
        } catch (Exception ex) {
            Logger.printException(() -> "onVotingClicked failure", ex);
        }
    }

    /**
     * @return A voting dialog item with the title and time in bold, and the score below them.
     */
    private static CharSequence createVoteItemTitle(CharSequence title, String time, int votes, boolean isLocked) {
        SpannableStringBuilder spannableBuilder = new SpannableStringBuilder();
        spannableBuilder.append(title);
        spannableBuilder.append('\n');
        spannableBuilder.append(time);
        spannableBuilder.setSpan(new StyleSpan(Typeface.BOLD),
                0, spannableBuilder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        spannableBuilder.append('\n');
        final int scoreStart = spannableBuilder.length();
        spannableBuilder.append(str("morphe_sb_vote_segment_votes",
                statsNumberFormatter.format(votes)));
        if (isLocked) {
            spannableBuilder.append(" · ").append(str("morphe_sb_vote_segment_locked"));
        }
        final int scoreEnd = spannableBuilder.length();
        spannableBuilder.setSpan(new RelativeSizeSpan(SCORE_TEXT_SIZE),
                scoreStart, scoreEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        // Fade the text color of the dialog theme, which differs from the app theme.
        spannableBuilder.setSpan(new CharacterStyle() {
            @Override
            public void updateDrawState(TextPaint paint) {
                paint.setAlpha(SCORE_TEXT_ALPHA);
            }
        }, scoreStart, scoreEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        return spannableBuilder;
    }

    private static void onNewCategorySelect(SponsorSegment segment, Context context) {
        try {
            Utils.verifyOnMainThread();
            final SegmentCategory[] values = SegmentCategory.categoriesWithoutHighlights();

            new AlertDialog.Builder(context)
                    .setTitle(str("morphe_sb_new_segment_choose_category"))
                    .setItems(getTitlesWithColorDot(values), (dialog, which) -> SBRequester.voteToChangeCategoryOnBackgroundThread(segment, values[which]))
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "onNewCategorySelect failure", ex);
        }
    }

    private static CharSequence[] getTitlesWithColorDot(SegmentCategory[] categories) {
        CharSequence[] titles = new CharSequence[categories.length];
        for (int i = 0; i < categories.length; i++) {
            titles[i] = categories[i].getTitleWithColorDot();
        }
        return titles;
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
            Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                    SponsorBlockViewController.getOverLaysViewGroupContext(),
                    null,
                    dialogMessage,
                    null,
                    null,
                    () -> {},
                    null, null, null, true
            );
            dialogPair.first.setCancelable(false);
            dialogPair.first.show();
        });
    }

    public static void onEditByHandClicked() {
        try {
            Utils.verifyOnMainThread();
            Context context = SponsorBlockViewController.getOverLaysViewGroupContext();
            Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                    context,
                    str("morphe_sb_new_segment_edit_by_hand_title"),
                    str("morphe_sb_new_segment_edit_by_hand_content"),
                    null,
                    str("morphe_sb_new_segment_mark_end"),
                    () -> showEditByHandInputDialog(false, context),
                    null,
                    str("morphe_sb_new_segment_mark_start"),
                    () -> showEditByHandInputDialog(true, context),
                    true,
                    false
            );
            dialogPair.first.show();
        } catch (Exception ex) {
            Logger.printException(() -> "onEditByHandClicked failure", ex);
        }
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

    private static String formatSegmentTime(long segmentTime) {
        // Use same time formatting as shown in the video player.
        final long videoLength = VideoInformation.getVideoLength();

        // Cannot use DateFormatter, as videos over 24 hours will roll over and not display correctly.
        final long hours = TimeUnit.MILLISECONDS.toHours(segmentTime);
        final long minutes = TimeUnit.MILLISECONDS.toMinutes(segmentTime) % 60;
        final long seconds = TimeUnit.MILLISECONDS.toSeconds(segmentTime) % 60;
        final long milliseconds = segmentTime % 1000;

        final String formatPattern;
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

    private static class EditByHandSaveDialogListener {
        private boolean settingStart;
        private WeakReference<EditText> editTextRef = new WeakReference<>(null);

        public void saveTime(boolean useCurrentTime) {
            try {
                final EditText editText = editTextRef.get();
                if (editText == null) return;

                final long time;
                if (useCurrentTime) {
                    time = getNewSegmentVideoTime();
                } else {
                    time = parseSegmentTime(editText.getText().toString());
                    if (time < 0) {
                        Utils.showSnackbarLong(str("morphe_sb_new_segment_edit_by_hand_parse_error"));
                        return;
                    }
                }

                if (settingStart) {
                    newSponsorSegmentStartMillis = Math.max(time, 0);
                } else {
                    newSponsorSegmentEndMillis = time;
                }

                if (useCurrentTime) {
                    showEditByHandInputDialog(settingStart, editText.getContext());
                }
            } catch (Exception ex) {
                Logger.printException(() -> "EditByHandSaveDialogListener failure", ex);
            }
        }
    }
}
