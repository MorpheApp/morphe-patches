/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5545
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.LocalQueuePatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Asks how to open a video link of another app, above that app.
 * The video is shown first, as the other app may show only the link.
 */
public class GhostLinkActivity extends Activity {

    /**
     * The intent of the other app that opened the link.
     */
    static final String EXTRA_LINK = "morphe_ghost_link";

    @Nullable
    private SheetBottomDialog.SlideDialog dialog;

    private boolean chosen;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            @SuppressWarnings("deprecation")
            Intent link = getIntent().getParcelableExtra(EXTRA_LINK);
            String url = link == null || link.getData() == null ? null : link.getData().toString();
            String videoId = GhostExternalLinks.parseVideoId(url);
            if (videoId == null) {
                finish();
                return;
            }
            showSheet(link, url, videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "onCreate failure", ex);
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) {
            // This activity can be created again, as on a change of the theme, and must stay then.
            dialog.setOnDismissListener(null);
            dialog.dismissImmediately();
            dialog = null;
        }
        super.onDestroy();
    }

    private void showSheet(Intent link, String url, String videoId) {
        // The window of this activity has the old platform theme, as it must be translucent.
        Context context = new ContextThemeWrapper(this, Utils.isDarkModeEnabled()
                ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        final int foreground = ThemeUtils.getAppForegroundColor();

        LinearLayout root = SheetBottomDialog.createMainLayout(context);
        SheetBottomDialog.setContentPadding(root);

        // Video.
        LinearLayout video = new LinearLayout(context);
        video.setOrientation(LinearLayout.HORIZONTAL);
        video.setGravity(Gravity.CENTER_VERTICAL);
        video.setPadding(0, Dim.dp16, 0, 0);
        root.addView(video);

        ImageView thumbnail = new ImageView(context);
        thumbnail.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(112), Dim.dp(63)));
        thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbnail.setBackground(CustomDialog.createRoundedBackground(8, ThemeUtils.getDialogFaintColor()));
        thumbnail.setClipToOutline(true);
        video.addView(thumbnail);

        FrameLayout details = new FrameLayout(context);
        LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        detailsParams.leftMargin = Dim.dp12;
        details.setLayoutParams(detailsParams);
        video.addView(details);

        LinearLayout placeholder = new LinearLayout(context);
        placeholder.setOrientation(LinearLayout.VERTICAL);
        placeholder.addView(createBar(context, 0.92f, Dim.dp10, 0));
        placeholder.addView(createBar(context, 0.6f, Dim.dp10, Dim.dp6));
        placeholder.addView(createBar(context, 0.38f, Dim.dp8, Dim.dp10));
        details.addView(placeholder);

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setVisibility(View.INVISIBLE);
        details.addView(texts);

        TextView title = new TextView(context);
        title.setTextColor(foreground);
        title.setTextSize(14f);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);

        TextView channel = CustomDialog.createSecondaryText(context, "", 12);
        channel.setSingleLine(true);
        channel.setEllipsize(TextUtils.TruncateAt.END);
        channel.setPadding(0, Dim.dp2, 0, 0);
        texts.addView(channel);

        // Choices.
        Switch remember = CustomDialog.createSwitch(
                context, str("morphe_ghost_play_external_links_remember"), false);
        LinearLayout ghostCard = createChoiceCard(context, true, foreground, v -> choose(link, videoId, true, remember.isChecked()));
        LinearLayout.LayoutParams ghostParams = (LinearLayout.LayoutParams) ghostCard.getLayoutParams();
        ghostParams.topMargin = Dim.dp16;
        root.addView(ghostCard);
        root.addView(createChoiceCard(context, false, foreground,
                v -> choose(link, videoId, false, remember.isChecked())));

        LinearLayout.LayoutParams rememberParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rememberParams.topMargin = Dim.dp8;
        remember.setLayoutParams(rememberParams);
        root.addView(remember);

        dialog = SheetBottomDialog.createSlideDialog(context, root);
        // Closing the sheet without a choice opens nothing.
        dialog.setOnDismissListener(d -> {
            if (!isFinishing()) finish();
        });
        dialog.show();

        loadDetails(videoId, url, thumbnail, placeholder, texts, title, channel);
    }

    /**
     * Gray bar in place of a line of text that is loading.
     */
    private static View createBar(Context context, float widthShare, int height, int topMargin) {
        LinearLayout row = new LinearLayout(context);
        row.setWeightSum(1f);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height);
        rowParams.topMargin = topMargin;
        row.setLayoutParams(rowParams);

        View bar = new View(context);
        bar.setBackground(CustomDialog.createRoundedBackground(4, ThemeUtils.getDialogFaintColor()));
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, height, widthShare));
        row.addView(bar);
        return row;
    }

    /**
     * Card of the Ghost mode quick menu.
     */
    private static LinearLayout createChoiceCard(Context context, boolean ghost, int foreground,
                                                 View.OnClickListener onClick) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        CustomDialog.styleCard(card);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.topMargin = Dim.dp8;
        card.setLayoutParams(cardParams);
        card.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            onClick.onClick(v);
        });

        FrameLayout orb = new FrameLayout(context);
        int orbSize = Dim.dp(44);
        orb.setLayoutParams(new LinearLayout.LayoutParams(orbSize, orbSize));
        orb.setBackground(GhostTheme.iconBackground(ghost));
        ImageView icon = new ImageView(context);
        int iconSize = ghost ? Dim.dp24 : Dim.dp20;
        icon.setLayoutParams(new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
        icon.setImageResource(ResourceUtils.getIdentifier(ResourceType.DRAWABLE,
                ghost ? "morphe_ghost_play_flyout" : "morphe_ghost_play_open_normally"));
        icon.setImageTintList(ColorStateList.valueOf(ghost ? Color.WHITE : foreground));
        orb.addView(icon);
        card.addView(orb);

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsParams.leftMargin = Dim.dp12;
        texts.setLayoutParams(textsParams);

        TextView title = CustomDialog.createBoldText(context, str(ghost
                ? "morphe_ghost_play_external_links_open_ghost"
                : "morphe_ghost_play_external_links_entry_normal"), 16);
        texts.addView(title);

        TextView hint = CustomDialog.createSecondaryText(context, str(ghost
                ? "morphe_ghost_play_external_links_open_ghost_hint"
                : "morphe_ghost_play_external_links_open_normally_hint"), 12);
        texts.addView(hint);

        card.addView(texts);
        return card;
    }

    private void loadDetails(String videoId, String url, ImageView thumbnail, View placeholder,
                             View texts, TextView title, TextView channel) {
        Utils.runOnBackgroundThread(() -> {
            Bitmap bitmap = downloadThumbnail(videoId);
            if (bitmap != null) {
                Utils.runOnMainThread(() -> thumbnail.setImageBitmap(bitmap));
            }
        });
        Utils.runOnBackgroundThread(() -> {
            LocalQueuePatch.VideoDetails details = null;
            try {
                details = LocalQueuePatch.fetchVideoDetails(videoId);
            } catch (IOException ex) {
                Logger.printInfo(() -> "Could not load details of: " + videoId, ex);
            } catch (Exception ex) {
                Logger.printException(() -> "loadDetails failure", ex);
            }
            final LocalQueuePatch.VideoDetails result = details;
            Utils.runOnMainThread(() -> {
                if (result == null || result.title().isEmpty()) {
                    title.setText(url);
                    channel.setText(str("morphe_ghost_play_external_links_no_details"));
                } else {
                    title.setText(result.title());
                    channel.setText(result.author());
                }
                placeholder.setVisibility(View.GONE);
                texts.setVisibility(View.VISIBLE);
            });
        });
    }

    @Nullable
    private static Bitmap downloadThumbnail(String videoId) {
        try {
            HttpURLConnection connection = Requester.openConnection(
                    "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg");
            connection.setConnectTimeout(LocalQueuePatch.CONNECTION_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(LocalQueuePatch.CONNECTION_TIMEOUT_MILLISECONDS);
            try (InputStream stream = connection.getInputStream()) {
                return BitmapFactory.decodeStream(stream);
            } finally {
                connection.disconnect();
            }
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not load thumbnail of: " + videoId, ex);
        } catch (Exception ex) {
            Logger.printException(() -> "downloadThumbnail failure", ex);
        }
        return null;
    }

    private void choose(Intent link, String videoId, boolean ghost, boolean remember) {
        if (chosen) {
            return;
        }
        chosen = true;
        try {
            if (remember) {
                Settings.GHOST_PLAY_EXTERNAL_LINKS.save(ghost
                        ? GhostExternalLinks.Mode.GHOST
                        : GhostExternalLinks.Mode.NORMAL);
                Utils.showToastLong(str("morphe_ghost_play_external_links_remembered_toast"));
            }
            if (ghost) {
                GhostPlayPatch.prepareGhostLaunch(videoId);
            }
            // Without the flags of the other app, as a new task flag would only bring back
            // the task of this activity, which has the same intent. Without the referrer
            // of the other app, so the link now comes from this app and is not asked again.
            Intent intent = new Intent(link).setFlags(0);
            intent.removeExtra(Intent.EXTRA_REFERRER);
            intent.removeExtra(Intent.EXTRA_REFERRER_NAME);
            startActivity(intent);
        } catch (Exception ex) {
            Logger.printException(() -> "choose failure", ex);
        }
        finish();
    }
}
