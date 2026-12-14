/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4451
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.soundproof.ui;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.ui.Dim.dp;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Optional;

import app.morphe.extension.music.patches.soundproof.SoundProofManager;
import app.morphe.extension.music.patches.soundproof.SoundProofManager.LiveState;
import app.morphe.extension.music.patches.soundproof.domain.ArtistAssessment;
import app.morphe.extension.music.patches.soundproof.domain.ArtistRecord;
import app.morphe.extension.music.patches.soundproof.domain.ArtistStatus;
import app.morphe.extension.music.patches.soundproof.domain.VoteMajority;
import app.morphe.extension.music.patches.soundproof.domain.VoteMajority.VoteSide;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;

/**
 * Bottom sheet with the community votes for the artist of the current track, the vote buttons,
 * a switch to whitelist the artist, and a switch for the automatic skip.
 * <p>
 * It follows the current track while open.
 */
final class SoundProofSheet implements SoundProofManager.StateListener {

    private static final int TINT_ALPHA = 41; // 16 %
    private static final float DISABLED_ALPHA = 0.4f;
    private static final String CHECK_MARK = "✓ ";

    private final Context context;
    private final Dialog dialog;
    /** Artist and votes, rebuilt for each assessment. */
    private final LinearLayout content;
    /** Kept out of {@link #content}, like {@link #skipSwitch}. Hidden while there is no artist to whitelist. */
    private final Switch whitelistSwitch;
    /** Kept out of {@link #content}, so that rebuilding it does not cut the switch animation. */
    private final Switch skipSwitch;

    static void show(Context context) {
        try {
            new SoundProofSheet(context).open();
        } catch (Exception ex) {
            Logger.printException(() -> "SoundProof sheet failure", ex);
        }
    }

    private SoundProofSheet(Context context) {
        this.context = context;

        content = verticalLayout();
        whitelistSwitch = CustomDialog.createSwitch(
                context, str("morphe_music_soundproof_sheet_never_skip_artist"), false);
        whitelistSwitch.setOnCheckedChangeListener((button, isChecked) ->
                SoundProofManager.getInstance().setArtistWhitelisted(isChecked));
        skipSwitch = CustomDialog.createSwitch(
                context, str("morphe_music_soundproof_skip_ai_artists_title"), false);
        skipSwitch.setOnCheckedChangeListener((button, isChecked) ->
                SoundProofManager.getInstance().setSkipEnabled(isChecked));

        LinearLayout body = verticalLayout();
        body.addView(content);
        body.addView(whitelistSwitch, withTopMargin(Dim.dp16));
        body.addView(skipSwitch);
        body.addView(CustomDialog.createSecondaryText(
                context, str("morphe_music_soundproof_sheet_source"), 12), withTopMargin(Dim.dp16));

        LinearLayout sheet = SheetBottomDialog.createMainLayout(
                context, str("morphe_music_soundproof_screen_title"));
        SheetBottomDialog.addScrollableContent(sheet, body);

        dialog = SheetBottomDialog.createSlideDialog(context, sheet);
        dialog.setOnDismissListener(d -> SoundProofManager.getInstance().removeListener(this));
    }

    private void open() {
        SoundProofManager manager = SoundProofManager.getInstance();
        manager.reloadLiveStatus();
        onStateChanged();
        manager.addListener(this);
        dialog.show();
    }

    @Override
    public void onStateChanged() {
        SoundProofManager manager = SoundProofManager.getInstance();
        // Each does nothing when its switch was the one that changed.
        skipSwitch.setChecked(manager.isSkipEnabled());
        whitelistSwitch.setChecked(manager.isArtistWhitelisted());
        whitelistSwitch.setVisibility(manager.getVoteTarget().isPresent() ? View.VISIBLE : View.GONE);
        // Also follows the track while the sheet is open.
        manager.loadLiveStatus();

        ArtistAssessment assessment = manager.getCurrentAssessment();
        content.removeAllViews();
        String credit = manager.getCurrentCredit();
        Optional<ArtistRecord> artist = assessment.artist();
        String artistName = artist.map(ArtistRecord::name).orElse(credit);

        content.addView(header(assessment.status(), artistName, artist.map(ArtistRecord::verified).orElse(false)),
                matchWidth());

        Optional<VoteMajority> majority = artist.flatMap(VoteMajority::of);
        if (majority.isPresent()) {
            content.addView(votes(artist.get(), majority.get()), withTopMargin(Dim.dp16));
        } else {
            content.addView(emptyState(assessment.status()), withTopMargin(Dim.dp16));
        }

        if (manager.getVoteTarget().isPresent()) {
            content.addView(voteSection(manager), withTopMargin(Dim.dp16));
        }
    }

    // region Sections

    private View header(ArtistStatus status, @Nullable String artistName, boolean isVerified) {
        LinearLayout row = horizontalLayout();
        row.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconCircle = new FrameLayout(context);
        iconCircle.setBackground(CustomDialog.createCircleBackground(tinted(StatusAppearance.colorOf(status))));
        ImageView iconView = new ImageView(context);
        iconView.setImageDrawable(StatusAppearance.iconOf(status));
        iconCircle.addView(iconView, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        row.addView(iconCircle, new LinearLayout.LayoutParams(dp(44), dp(44)));

        TextView name = CustomDialog.toSingleLine(
                CustomDialog.createBoldText(context, artistName == null ? "" : artistName, 18));
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        nameParams.setMarginStart(Dim.dp12);
        row.addView(name, nameParams);

        if (isVerified) {
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipParams.setMarginStart(Dim.dp8);
            row.addView(verifiedChip(), chipParams);
        }
        return row;
    }

    private View verifiedChip() {
        TextView chip = CustomDialog.createSecondaryText(
                context, CHECK_MARK + str("morphe_music_soundproof_sheet_verified"), 12);
        GradientDrawable border = new GradientDrawable();
        border.setCornerRadius(dp(12));
        border.setStroke(dp(1), ThemeUtils.getDialogFaintColor());
        chip.setBackground(border);
        chip.setPadding(Dim.dp8, dp(3), Dim.dp8, dp(3));
        return chip;
    }

    private View votes(ArtistRecord artist, VoteMajority majority) {
        LinearLayout section = verticalLayout();

        boolean isAiMajority = majority.side() == VoteSide.AI;
        LinearLayout headline = horizontalLayout();
        TextView percent = text(str(isAiMajority
                        ? "morphe_music_soundproof_sheet_percent_ai"
                        : "morphe_music_soundproof_sheet_percent_human", majority.percent()),
                40, isAiMajority ? StatusAppearance.AI_COLOR : StatusAppearance.HUMAN_COLOR, true);
        headline.addView(percent);
        String totalVotes = artist.totalVotes() == 1
                ? str("morphe_music_soundproof_sheet_one_vote")
                : str("morphe_music_soundproof_sheet_votes", artist.totalVotes());
        LinearLayout.LayoutParams totalParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        totalParams.setMarginStart(Dim.dp10);
        headline.addView(CustomDialog.createSecondaryText(context, totalVotes, 14), totalParams);
        section.addView(headline);

        section.addView(proportionBar(artist), barParams(Dim.dp10, Dim.dp10));

        LinearLayout counts = horizontalLayout();
        counts.addView(text(str("morphe_music_soundproof_sheet_human_votes", artist.humanVotes()),
                        14, StatusAppearance.HUMAN_COLOR, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView aiVotes = text(str("morphe_music_soundproof_sheet_ai_votes", artist.aiVotes()),
                14, StatusAppearance.AI_COLOR, false);
        aiVotes.setGravity(Gravity.END);
        counts.addView(aiVotes, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        section.addView(counts, withTopMargin(Dim.dp10));
        return section;
    }

    private View proportionBar(ArtistRecord artist) {
        LinearLayout bar = horizontalLayout();
        bar.setBackground(barShape(Color.TRANSPARENT));
        bar.setClipToOutline(true);

        if (artist.humanVotes() > 0) {
            bar.addView(segment(StatusAppearance.HUMAN_COLOR), weighted(artist.humanVotes(), 0));
        }
        if (artist.aiVotes() > 0) {
            int gap = artist.humanVotes() > 0 ? dp(2) : 0;
            bar.addView(segment(StatusAppearance.AI_COLOR), weighted(artist.aiVotes(), gap));
        }
        return bar;
    }

    private static Drawable barShape(int color) {
        return CustomDialog.createRoundedBackground(5, color);
    }

    private View emptyState(ArtistStatus status) {
        boolean isUnavailable = status == ArtistStatus.UNAVAILABLE;
        LinearLayout section = verticalLayout();
        section.addView(text(str(isUnavailable
                        ? "morphe_music_soundproof_sheet_unavailable_title"
                        : "morphe_music_soundproof_sheet_no_votes_title"),
                16, ThemeUtils.getDialogTextColor(), true));
        if (isUnavailable) {
            TextView body = CustomDialog.createSecondaryText(
                    context, str("morphe_music_soundproof_sheet_unavailable_summary"), 14);
            body.setLineSpacing(0, 1.3f);
            section.addView(body, withTopMargin(Dim.dp8));
        } else {
            // Empty bar where the proportion bar of a voted artist sits.
            View emptyBar = new View(context);
            emptyBar.setBackground(barShape(ThemeUtils.getDialogFaintColor()));
            section.addView(emptyBar, barParams(Dim.dp10, Dim.dp10));
        }
        return section;
    }

    private View voteSection(SoundProofManager manager) {
        LiveState liveState = manager.getLiveState();
        if (liveState == LiveState.FAILED) {
            return CustomDialog.createSecondaryText(context, str("morphe_music_soundproof_sheet_live_failed"), 14);
        }
        if (manager.isVoteLocked()) {
            return CustomDialog.createSecondaryText(context, str("morphe_music_soundproof_sheet_voting_locked"), 14);
        }

        // The current vote is only known once the server answered.
        boolean isEnabled = liveState == LiveState.READY && !manager.isVoting();
        Optional<VoteSide> myVote = manager.getMyVote();
        LinearLayout buttons = horizontalLayout();
        buttons.addView(voteButton(VoteSide.HUMAN, myVote.orElse(null), isEnabled), weighted(1, 0));
        buttons.addView(voteButton(VoteSide.AI, myVote.orElse(null), isEnabled), weighted(1, Dim.dp8));
        LinearLayout section = verticalLayout();
        section.addView(buttons, barParams(0, Dim.dp36));
        return section;
    }

    /**
     * Tinted when not voted for. The side voted for gets a check mark and an outline, and a tap
     * on it removes the vote.
     */
    private View voteButton(VoteSide side, @Nullable VoteSide myVote, boolean isEnabled) {
        boolean isHuman = side == VoteSide.HUMAN;
        int color = isHuman ? StatusAppearance.HUMAN_COLOR : StatusAppearance.AI_COLOR;
        boolean isVoted = side == myVote;
        String label = str(isHuman ? "morphe_music_soundproof_sheet_vote_human" : "morphe_music_soundproof_sheet_vote_ai");

        TextView button = text(isVoted ? CHECK_MARK + label : label, 15, color, true);
        button.setGravity(Gravity.CENTER);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(Dim.dp20);
        background.setColor(tinted(color));
        if (isVoted) {
            background.setStroke(dp(2), color);
        }
        button.setBackground(background);
        button.setEnabled(isEnabled);
        button.setAlpha(isEnabled ? 1f : DISABLED_ALPHA);
        button.setOnClickListener(view -> SoundProofManager.getInstance().vote(side));
        return button;
    }

    // endregion

    // region View helpers

    private TextView text(String value, float sizeSp, int color, boolean isBold) {
        TextView view = CustomDialog.createText(context, value, sizeSp);
        view.setTextColor(color);
        if (isBold) {
            view.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return view;
    }

    private View segment(int color) {
        View segment = new View(context);
        segment.setBackgroundColor(color);
        return segment;
    }

    private static int tinted(int color) {
        return Utils.withAlpha(color, TINT_ALPHA);
    }

    private LinearLayout verticalLayout() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout horizontalLayout() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        return layout;
    }

    private static LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams withTopMargin(int topMargin) {
        LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = topMargin;
        return params;
    }

    private static LinearLayout.LayoutParams barParams(int topMargin, int height) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height);
        params.topMargin = topMargin;
        return params;
    }

    private static LinearLayout.LayoutParams weighted(int weight, int startMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        params.setMarginStart(startMargin);
        return params;
    }

    // endregion
}
