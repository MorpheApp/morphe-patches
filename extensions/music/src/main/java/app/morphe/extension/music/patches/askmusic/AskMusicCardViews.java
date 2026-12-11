package app.morphe.extension.music.patches.askmusic;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class AskMusicCardViews {

    public interface Actions {
        void onSendMessage(String text);
        void onPlaySingleTrack(PlaylistPlan.TrackSuggestion track);
        void onPlayPlaylist(PlaylistPlan plan);
        void onSavePlaylist(PlaylistPlan plan);
        void onCopyText(String label, String text);
        void onHaptic(View v);
        boolean isBusy();
    }

    private AskMusicCardViews() {}

    public static View buildClarifyCard(
            Context context,
            List<GeminiPlaylistClient.ClarifyQuestion> questions,
            Actions actions) {

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg(context, "#161221", 18, "#4C1D95"));
        int pad = dp(context, 14);
        card.setPadding(pad, pad, pad, pad);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(context, 16);
        card.setLayoutParams(cardLp);

        card.addView(makeBadgeRow(context, "Quick Clues"));

        final int[] selectedIndexPerQ = new int[questions.size()];
        Arrays.fill(selectedIndexPerQ, -1);
        final boolean[] locked = {false};

        for (int qIdx = 0; qIdx < questions.size(); qIdx++) {
            final int qi = qIdx;
            GeminiPlaylistClient.ClarifyQuestion cq = questions.get(qIdx);

            TextView qTv = new TextView(context);
            qTv.setText(cq.question);
            qTv.setTextColor(Color.WHITE);
            qTv.setTextSize(14);
            qTv.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qLp.topMargin = dp(context, 12);
            qLp.bottomMargin = dp(context, 6);
            card.addView(qTv, qLp);

            final List<View> circles = new ArrayList<>();

            for (int oIdx = 0; oIdx < cq.options.size(); oIdx++) {
                final int oi = oIdx;
                String optText = cq.options.get(oIdx);

                LinearLayout optRow = new LinearLayout(context);
                optRow.setOrientation(LinearLayout.HORIZONTAL);
                optRow.setGravity(Gravity.CENTER_VERTICAL);
                optRow.setPadding(dp(context, 10), dp(context, 9), dp(context, 10), dp(context, 9));
                optRow.setBackground(roundedBg(context, "#1E182D", 12, "#34284D"));

                FrameLayout radioOuter = new FrameLayout(context);
                radioOuter.setBackground(roundedBg(context, "#161221", 10, "#6D28D9"));
                View radioInner = new View(context);
                radioInner.setBackground(roundedBg(context, "#FFFFFF", 6, null));
                radioInner.setVisibility(View.GONE);
                radioOuter.addView(radioInner, new FrameLayout.LayoutParams(
                        dp(context, 8), dp(context, 8), Gravity.CENTER));
                circles.add(radioInner);

                optRow.addView(radioOuter, new LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)));

                TextView optLabel = new TextView(context);
                optLabel.setText(optText);
                optLabel.setTextColor(Color.parseColor("#F5F3FF"));
                optLabel.setTextSize(13);
                LinearLayout.LayoutParams olLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                olLp.leftMargin = dp(context, 10);
                optRow.addView(optLabel, olLp);

                optRow.setOnClickListener(v -> {
                    if (locked[0] || actions.isBusy()) return;
                    actions.onHaptic(v);
                    selectedIndexPerQ[qi] = (selectedIndexPerQ[qi] == oi) ? -1 : oi;
                    for (int k = 0; k < circles.size(); k++) {
                        boolean sel = (k == selectedIndexPerQ[qi]);
                        circles.get(k).setVisibility(sel ? View.VISIBLE : View.GONE);
                        View parentRow = (View) circles.get(k).getParent().getParent();
                        parentRow.setBackground(roundedBg(context,
                                sel ? "#2D1D48" : "#1E182D", 12,
                                sel ? "#EC4899" : "#34284D"));
                        ((View) circles.get(k).getParent()).setBackground(roundedBg(context,
                                sel ? "#EC4899" : "#161221", 10,
                                sel ? "#EC4899" : "#6D28D9"));
                    }
                });

                LinearLayout.LayoutParams orLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                orLp.bottomMargin = dp(context, 6);
                card.addView(optRow, orLp);
            }
        }

        TextView skipHint = new TextView(context);
        skipHint.setText("මේව මතක නැත්තං ඔයාට මතක ටික පහළින් type කරලා කියන්නකො.");
        skipHint.setTextColor(Color.parseColor("#C4B5FD"));
        skipHint.setTextSize(11.5f);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shLp.topMargin = dp(context, 6);
        card.addView(skipHint, shLp);

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(context, 10);

        Button submitBtn = makeGradientButton(context, "Submit Clues");
        Button skipBtn = makeSecondaryButton(context, "Don't Remember");

        submitBtn.setOnClickListener(v -> {
            if (locked[0] || actions.isBusy()) return;
            actions.onHaptic(v);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < questions.size(); i++) {
                if (selectedIndexPerQ[i] >= 0) {
                    if (sb.length() > 0) sb.append(" | ");
                    sb.append(questions.get(i).question)
                            .append(": ")
                            .append(questions.get(i).options.get(selectedIndexPerQ[i]));
                }
            }
            if (sb.length() == 0) {
                Toast.makeText(context, "Select an option or tap Don't Remember", Toast.LENGTH_SHORT).show();
                return;
            }
            locked[0] = true;
            submitBtn.setText("Submitted");
            submitBtn.setAlpha(0.55f);
            skipBtn.setEnabled(false);
            skipBtn.setAlpha(0.45f);
            actions.onSendMessage(sb.toString());
        });

        skipBtn.setOnClickListener(v -> {
            if (locked[0] || actions.isBusy()) return;
            actions.onHaptic(v);
            locked[0] = true;
            submitBtn.setEnabled(false);
            submitBtn.setAlpha(0.45f);
            skipBtn.setText("Skipped");
            skipBtn.setAlpha(0.55f);
            actions.onSendMessage("මට මේ details මතක නෑ");
        });

        btnRow.addView(submitBtn, weightLp(context, 1.2f, 0, 6));
        btnRow.addView(skipBtn, weightLp(context, 1f, 0, 0));
        card.addView(btnRow, aLp);

        return card;
    }

    public static View buildSingleTrackCard(
            Context context,
            PlaylistPlan.TrackSuggestion track,
            Actions actions) {

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg(context, "#161221", 18, "#4C1D95"));
        int pad = dp(context, 14);
        card.setPadding(pad, pad, pad, pad);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(context, 16);
        card.setLayoutParams(cardLp);

        card.addView(makeBadgeRow(context, "Single Track"));

        LinearLayout infoRow = new LinearLayout(context);
        infoRow.setOrientation(LinearLayout.HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams irLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        irLp.topMargin = dp(context, 10);

        ImageView cover = new ImageView(context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(roundedBg(context, "#271F3A", 12, null));
        cover.setClipToOutline(true);
        YouTubeMusicResolver.loadThumbnail(track.getResolvedVideoId(), bmp -> {
            if (bmp != null) cover.setImageBitmap(bmp);
        });
        infoRow.addView(cover, new LinearLayout.LayoutParams(dp(context, 64), dp(context, 64)));

        LinearLayout meta = new LinearLayout(context);
        meta.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mLp.leftMargin = dp(context, 12);

        TextView titleTv = new TextView(context);
        titleTv.setText(track.getTitle());
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(16);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setMaxLines(2);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(titleTv);

        if (!track.getArtist().isEmpty()) {
            TextView artistTv = new TextView(context);
            artistTv.setText(track.getArtist());
            artistTv.setTextColor(Color.parseColor("#C4B5FD"));
            artistTv.setTextSize(13);
            artistTv.setMaxLines(1);
            artistTv.setEllipsize(TextUtils.TruncateAt.END);
            meta.addView(artistTv);
        }

        if (!track.getReason().isEmpty()) {
            TextView reasonTv = new TextView(context);
            reasonTv.setText(track.getReason());
            reasonTv.setTextColor(Color.parseColor("#A193B8"));
            reasonTv.setTextSize(11);
            reasonTv.setMaxLines(2);
            reasonTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(context, 3);
            meta.addView(reasonTv, rLp);
        }

        infoRow.addView(meta, mLp);
        card.addView(infoRow, irLp);

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(context, 12);

        Button playBtn = makeGradientButton(context, "▶ Play");
        playBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            Toast.makeText(context, "Playing " + track.getTitle(), Toast.LENGTH_SHORT).show();
            actions.onPlaySingleTrack(track);
        });

        Button lyricsBtn = makeSecondaryButton(context, "Lyrics");
        lyricsBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            if (!actions.isBusy()) {
                actions.onSendMessage("Show lyrics and meaning of '"
                        + track.getTitle() + "' by " + track.getArtist());
            }
        });

        Button mixBtn = makeSecondaryButton(context, "✦ Similar Mix");
        mixBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            if (!actions.isBusy()) {
                actions.onSendMessage("Create a playable playlist inspired by '"
                        + track.getTitle() + "' by " + track.getArtist());
            }
        });

        btnRow.addView(playBtn, weightLp(context, 1f, 0, 5));
        btnRow.addView(lyricsBtn, weightLp(context, 0.95f, 2, 5));
        btnRow.addView(mixBtn, weightLp(context, 1.25f, 2, 0));
        card.addView(btnRow, aLp);

        return card;
    }

    public static View buildLyricsCard(
            Context context,
            AskMorpheLyricsBridge.LyricsCardData data,
            Actions actions) {

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg(context, "#161221", 18, "#4C1D95"));
        int pad = dp(context, 14);
        card.setPadding(pad, pad, pad, pad);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(context, 16);
        card.setLayoutParams(cardLp);

        card.addView(makeBadgeRow(context, "Lyrics • " + data.provider));

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hrLp.topMargin = dp(context, 10);

        ImageView cover = new ImageView(context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(roundedBg(context, "#271F3A", 10, null));
        cover.setClipToOutline(true);
        YouTubeMusicResolver.loadThumbnail(data.videoId, bmp -> {
            if (bmp != null) cover.setImageBitmap(bmp);
        });
        headerRow.addView(cover, new LinearLayout.LayoutParams(dp(context, 58), dp(context, 58)));

        LinearLayout meta = new LinearLayout(context);
        meta.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mLp.leftMargin = dp(context, 12);

        TextView tTitle = new TextView(context);
        tTitle.setText(data.title);
        tTitle.setTextColor(Color.WHITE);
        tTitle.setTextSize(16);
        tTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tTitle.setMaxLines(2);
        tTitle.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(tTitle);

        if (!data.artist.isEmpty()) {
            TextView tArtist = new TextView(context);
            tArtist.setText(data.artist);
            tArtist.setTextColor(Color.parseColor("#C4B5FD"));
            tArtist.setTextSize(13);
            meta.addView(tArtist);
        }
        headerRow.addView(meta, mLp);
        card.addView(headerRow, hrLp);

        boolean hasMeaning = data.meaningText != null && !data.meaningText.isEmpty();
        final boolean[] showingMeaning = {data.showMeaningFirst && hasMeaning};

        LinearLayout tabRow = new LinearLayout(context);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = dp(context, 12);

        TextView tabLyrics = makeTabPill(context, "Lyrics");
        TextView tabMeaning = makeTabPill(context, "Meaning");
        tabRow.addView(tabLyrics, weightLp(context, 1f, 0, 5));
        if (hasMeaning) tabRow.addView(tabMeaning, weightLp(context, 1f, 5, 0));
        card.addView(tabRow, trLp);

        TextView bodyTv = new TextView(context);
        bodyTv.setTextColor(Color.parseColor("#F5F3FF"));
        bodyTv.setTextSize(13.5f);
        bodyTv.setLineSpacing(0, 1.32f);
        bodyTv.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        bodyTv.setBackground(roundedBg(context, "#110D1B", 12, "#2E2247"));
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btLp.topMargin = dp(context, 10);
        card.addView(bodyTv, btLp);

        TextView expandToggle = new TextView(context);
        expandToggle.setTextColor(Color.parseColor("#F472B6"));
        expandToggle.setTextSize(12);
        expandToggle.setGravity(Gravity.CENTER);
        expandToggle.setPadding(0, dp(context, 8), 0, dp(context, 4));
        card.addView(expandToggle);

        final boolean[] expanded = {false};
        Runnable refresh = () -> {
            styleTabPill(context, tabLyrics, !showingMeaning[0]);
            if (hasMeaning) styleTabPill(context, tabMeaning, showingMeaning[0]);
            bodyTv.setText(showingMeaning[0] ? data.meaningText : data.lyricsText);
            if (expanded[0] || showingMeaning[0]) {
                bodyTv.setMaxLines(Integer.MAX_VALUE);
                bodyTv.setEllipsize(null);
            } else {
                bodyTv.setMaxLines(10);
                bodyTv.setEllipsize(TextUtils.TruncateAt.END);
            }
            expandToggle.setVisibility(showingMeaning[0] ? View.GONE : View.VISIBLE);
            if (!showingMeaning[0]) {
                expandToggle.setText(expanded[0] ? "Show less ▴" : "Show full lyrics ▾");
            }
        };

        tabLyrics.setOnClickListener(v -> { showingMeaning[0] = false; refresh.run(); });
        tabMeaning.setOnClickListener(v -> { showingMeaning[0] = true; refresh.run(); });
        expandToggle.setOnClickListener(v -> { expanded[0] = !expanded[0]; refresh.run(); });
        refresh.run();

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(context, 10);

        Button playBtn = makeGradientButton(context, "▶ Play");
        playBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            PlaylistPlan.TrackSuggestion ts = new PlaylistPlan.TrackSuggestion(
                    data.title, data.artist, data.title + " " + data.artist, "");
            if (data.videoId != null) ts.setResolvedVideoId(data.videoId);
            actions.onPlaySingleTrack(ts);
        });

        Button copyBtn = makeSecondaryButton(context, "Copy");
        copyBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            String toCopy = showingMeaning[0] && hasMeaning ? data.meaningText : data.lyricsText;
            actions.onCopyText(data.title + " Lyrics", toCopy);
            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show();
        });

        Button similarBtn = makeSecondaryButton(context, "✦ Similar Vibe");
        similarBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            if (!actions.isBusy()) {
                actions.onSendMessage("Create a 12-song playable playlist matching the deep lyrical meaning and emotion of '"
                        + data.title + "' by " + data.artist);
            }
        });

        btnRow.addView(playBtn, weightLp(context, 1f, 0, 5));
        btnRow.addView(copyBtn, weightLp(context, 0.9f, 2, 5));
        btnRow.addView(similarBtn, weightLp(context, 1.4f, 2, 0));
        card.addView(btnRow, aLp);

        return card;
    }

    public static View buildYouTubeMusicCard(
            Context context,
            PlaylistPlan plan,
            Actions actions) {

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg(context, "#161221", 18, "#4C1D95"));
        int pad = dp(context, 14);
        card.setPadding(pad, pad, pad, pad);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(context, 18);
        card.setLayoutParams(cardLp);

        LinearLayout brandRow = new LinearLayout(context);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = new TextView(context);
        badge.setText("▶");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(10);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundedBg(context, "#FF0033", 10, null));
        brandRow.addView(badge, new LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)));

        TextView brandName = new TextView(context);
        brandName.setText("YouTube Music");
        brandName.setTextColor(Color.WHITE);
        brandName.setTextSize(13);
        brandName.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams bnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bnLp.leftMargin = dp(context, 8);
        brandRow.addView(brandName, bnLp);
        card.addView(brandRow);

        View div = new View(context);
        div.setBackgroundColor(Color.parseColor("#33224A"));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 1));
        dLp.topMargin = dp(context, 10);
        dLp.bottomMargin = dp(context, 12);
        card.addView(div, dLp);

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView mainCover = new ImageView(context);
        mainCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mainCover.setBackground(roundedBg(context, "#271F3A", 12, null));
        mainCover.setClipToOutline(true);
        YouTubeMusicResolver.loadThumbnail(findFirstVideoId(plan.getTracks()), bmp -> {
            if (bmp != null) mainCover.setImageBitmap(bmp);
        });
        headerRow.addView(mainCover, new LinearLayout.LayoutParams(dp(context, 72), dp(context, 72)));

        LinearLayout metaCol = new LinearLayout(context);
        metaCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mcLp.leftMargin = dp(context, 14);

        TextView pTitle = new TextView(context);
        pTitle.setText(plan.getTitle());
        pTitle.setTextColor(Color.WHITE);
        pTitle.setTextSize(17);
        pTitle.setTypeface(Typeface.DEFAULT_BOLD);
        pTitle.setMaxLines(2);
        pTitle.setEllipsize(TextUtils.TruncateAt.END);
        metaCol.addView(pTitle);

        TextView pMeta = new TextView(context);
        pMeta.setText("Playlist • " + plan.getTracks().size() + " songs");
        pMeta.setTextColor(Color.parseColor("#D8B4FE"));
        pMeta.setTextSize(13);
        LinearLayout.LayoutParams pmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pmLp.topMargin = dp(context, 4);
        metaCol.addView(pMeta, pmLp);

        headerRow.addView(metaCol, mcLp);
        card.addView(headerRow);

        if (!plan.getDescription().isEmpty()) {
            TextView desc = new TextView(context);
            desc.setText(plan.getDescription());
            desc.setTextColor(Color.parseColor("#E9D5FF"));
            desc.setTextSize(13);
            desc.setMaxLines(2);
            desc.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            descLp.topMargin = dp(context, 12);
            card.addView(desc, descLp);
        }

        LinearLayout tracksContainer = new LinearLayout(context);
        tracksContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tcLp.topMargin = dp(context, 12);
        card.addView(tracksContainer, tcLp);

        renderTrackRows(context, tracksContainer, plan.getTracks(), false, actions);

        if (plan.getTracks().size() > 5) {
            TextView showAllBtn = new TextView(context);
            showAllBtn.setText("Show all " + plan.getTracks().size() + " songs ▾");
            showAllBtn.setTextColor(Color.parseColor("#F472B6"));
            showAllBtn.setTextSize(13);
            showAllBtn.setGravity(Gravity.CENTER);
            showAllBtn.setPadding(0, dp(context, 8), 0, dp(context, 6));
            final boolean[] expanded = {false};
            showAllBtn.setOnClickListener(v -> {
                expanded[0] = !expanded[0];
                renderTrackRows(context, tracksContainer, plan.getTracks(), expanded[0], actions);
                showAllBtn.setText(expanded[0]
                        ? "Show less ▴"
                        : "Show all " + plan.getTracks().size() + " songs ▾");
            });
            card.addView(showAllBtn);
        }

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(context, 10);

        Button playBtn = makeGradientButton(context, "▶  Play Playlist");
        playBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            actions.onPlayPlaylist(plan);
        });

        Button saveBtn = makeSecondaryButton(context, "Save");
        saveBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            actions.onSavePlaylist(plan);
        });

        btnRow.addView(playBtn, weightLp(context, 2f, 0, 8));
        btnRow.addView(saveBtn, weightLp(context, 1f, 0, 0));
        card.addView(btnRow, aLp);

        return card;
    }

    private static void renderTrackRows(
            Context context,
            LinearLayout container,
            List<PlaylistPlan.TrackSuggestion> tracks,
            boolean showAll,
            Actions actions) {
        container.removeAllViews();
        int limit = showAll ? tracks.size() : Math.min(5, tracks.size());
        for (int i = 0; i < limit; i++) {
            PlaylistPlan.TrackSuggestion track = tracks.get(i);

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(context, 4), dp(context, 7), dp(context, 4), dp(context, 7));
            row.setOnClickListener(v -> {
                actions.onHaptic(v);
                Toast.makeText(context, "Playing " + track.getTitle(), Toast.LENGTH_SHORT).show();
                actions.onPlaySingleTrack(track);
            });
            row.setOnLongClickListener(v -> {
                actions.onHaptic(v);
                if (!actions.isBusy()) {
                    actions.onSendMessage("Replace '" + track.getTitle() + "' by " + track.getArtist()
                            + " with another matching song");
                }
                return true;
            });

            ImageView thumb = new ImageView(context);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackground(roundedBg(context, "#271F3A", 8, null));
            thumb.setClipToOutline(true);
            YouTubeMusicResolver.loadThumbnail(track.getResolvedVideoId(), bmp -> {
                if (bmp != null) thumb.setImageBitmap(bmp);
            });
            row.addView(thumb, new LinearLayout.LayoutParams(dp(context, 44), dp(context, 44)));

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tLp.leftMargin = dp(context, 12);

            TextView tTitle = new TextView(context);
            tTitle.setText(track.getTitle());
            tTitle.setTextColor(Color.WHITE);
            tTitle.setTextSize(14);
            tTitle.setMaxLines(1);
            tTitle.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(tTitle);

            TextView tArtist = new TextView(context);
            tArtist.setText("Song • " + track.getArtist());
            tArtist.setTextColor(Color.parseColor("#C4B5FD"));
            tArtist.setTextSize(12);
            tArtist.setMaxLines(1);
            tArtist.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(tArtist);

            row.addView(textCol, tLp);

            TextView playIcon = new TextView(context);
            playIcon.setText("▶");
            playIcon.setTextColor(Color.parseColor("#F472B6"));
            playIcon.setTextSize(12);
            playIcon.setPadding(dp(context, 8), dp(context, 4), dp(context, 4), dp(context, 4));
            row.addView(playIcon);

            container.addView(row);
        }
    }

    private static View makeBadgeRow(Context context, String label) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(context);
        dot.setBackground(roundedBg(context, "#EC4899", 5, null));
        row.addView(dot, new LinearLayout.LayoutParams(dp(context, 9), dp(context, 9)));

        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(Color.parseColor("#D8B4FE"));
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(context, 8);
        row.addView(tv, lp);
        return row;
    }

    private static Button makeGradientButton(Context context, String text) {
        Button b = new Button(context);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        g.setCornerRadius(dp(context, 18));
        b.setBackground(g);
        return b;
    }

    private static Button makeSecondaryButton(Context context, String text) {
        Button b = new Button(context);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setTextColor(Color.WHITE);
        b.setBackground(roundedBg(context, "#261D38", 18, "#6D28D9"));
        return b;
    }

    private static TextView makeTabPill(Context context, String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8));
        return tv;
    }

    private static void styleTabPill(Context context, TextView tv, boolean active) {
        tv.setTextColor(active ? Color.WHITE : Color.parseColor("#C4B5FD"));
        tv.setBackground(roundedBg(context, active ? "#6D28D9" : "#1D162B", 12,
                active ? "#EC4899" : "#3A2C59"));
    }

    private static String findFirstVideoId(List<PlaylistPlan.TrackSuggestion> tracks) {
        for (PlaylistPlan.TrackSuggestion t : tracks) {
            if (t.getResolvedVideoId() != null && !t.getResolvedVideoId().isEmpty()) {
                return t.getResolvedVideoId();
            }
        }
        return null;
    }

    private static LinearLayout.LayoutParams weightLp(Context context, float w, int lDp, int rDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(context, 40), w);
        lp.leftMargin = dp(context, lDp);
        lp.rightMargin = dp(context, rDp);
        return lp;
    }

    private static GradientDrawable roundedBg(Context context, String fillHex, int radiusDp, String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        try {
            gd.setColor(Color.parseColor(fillHex));
        } catch (Exception e) {
            gd.setColor(Color.parseColor("#161221"));
        }
        gd.setCornerRadius(dp(context, radiusDp));
        if (strokeHex != null) {
            gd.setStroke(dp(context, 1), Color.parseColor(strokeHex));
        }
        return gd;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
