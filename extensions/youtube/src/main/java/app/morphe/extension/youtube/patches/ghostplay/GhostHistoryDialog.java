/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5197
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.ThumbnailLoader;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.YouTubeActivityHook;

/**
 * Interactive dialogs for Ghost mode quick controls and on-device ghost history.
 */
public final class GhostHistoryDialog {

    private static final String GHOST_SETTINGS_SCREEN_KEY = "morphe_ghost_play_screen";
    private static final int[] TIMER_PRESET_MINUTES = {15, 30, 60, 120};
    private static final int TIMER_MAX_MINUTES = 720;

    private GhostHistoryDialog() {
    }

    /**
     * Resolves an active Activity context so dialogs display reliably from overlay views.
     */
    @Nullable
    public static Context resolveActivityContext(@Nullable Context raw) {
        Activity activity = Utils.findActivity(raw);
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
            return activity;
        }
        Activity fallback = Utils.getActivity();
        if (fallback != null && !fallback.isFinishing() && !fallback.isDestroyed()) {
            return fallback;
        }
        return raw;
    }

    /**
     * Shows the Ghost mode quick controls dialog (long-press on player or toolbar button).
     */
    public static void showQuickMenu(@Nullable Context rawContext) {
        try {
            Context context = resolveActivityContext(rawContext);
            if (context == null) {
                Logger.printDebug(() -> "showQuickMenu: no valid Activity context");
                return;
            }

            CustomDialog customDialog = new CustomDialog.Builder(context)
                    .setTitle(str("morphe_ghost_play_screen_title"))
                    .setOkButton(str("morphe_settings_close"))
                    .setNeutralButton(str("morphe_all_settings"),
                            () -> YouTubeActivityHook.openSettings(context, GHOST_SETTINGS_SCREEN_KEY))
                    .build();
            Dialog dialog = customDialog.getDialog();

            QuickMenuController controller = new QuickMenuController(context, dialog);
            customDialog.addContent(controller.root);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showQuickMenu failure", ex);
        }
    }

    private static final class QuickMenuController {
        final Context context;
        final Dialog dialog;
        final LinearLayout root;

        final LinearLayout powerCard;
        final FrameLayout powerOrb;
        final ImageView powerGhostIcon;
        final ImageView powerRingIcon;
        final Button powerBadge;

        final LinearLayout saveHistoryCard;
        final ImageView saveHistoryIcon;
        final TextView saveHistoryTitle;
        final TextView saveHistorySub;
        final Button saveHistoryBtn;

        final LinearLayout timerCard;
        final ImageView timerIcon;
        final TextView timerTitle;
        final TextView timerSub;
        final LinearLayout timerActiveActions;
        final LinearLayout timerPickerArea;
        boolean timerPickerOpen = false;

        final LinearLayout channelContent;

        final LinearLayout localHistoryCard;
        final TextView localHistorySub;

        QuickMenuController(Context context, Dialog dialog) {
            this.context = context;
            this.dialog = dialog;

            root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(0, Dim.dp4, 0, Dim.dp4);

            // Power toggle section.
            powerCard = new LinearLayout(context);
            powerCard.setOrientation(LinearLayout.HORIZONTAL);
            powerCard.setGravity(Gravity.CENTER_VERTICAL);
            CustomDialog.styleCard(powerCard);
            LinearLayout.LayoutParams powerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            powerLp.bottomMargin = Dim.dp8;
            powerCard.setLayoutParams(powerLp);

            powerOrb = new FrameLayout(context);
            int orbSize = Dim.dp(50);
            powerOrb.setLayoutParams(new LinearLayout.LayoutParams(orbSize, orbSize));

            powerGhostIcon = new ImageView(context);
            powerGhostIcon.setLayoutParams(new FrameLayout.LayoutParams(Dim.dp(28), Dim.dp(28), Gravity.CENTER));
            powerOrb.addView(powerGhostIcon);

            powerRingIcon = new ImageView(context);
            FrameLayout.LayoutParams rLp = new FrameLayout.LayoutParams(Dim.dp(15), Dim.dp(15), Gravity.BOTTOM | Gravity.END);
            rLp.bottomMargin = Dim.dp(3);
            rLp.rightMargin = Dim.dp(3);
            powerRingIcon.setLayoutParams(rLp);
            setDrawable(powerRingIcon, "morphe_ghost_play_power");
            powerOrb.addView(powerRingIcon);

            powerCard.addView(powerOrb);

            LinearLayout powerTexts = new LinearLayout(context);
            powerTexts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams ptLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            ptLp.leftMargin = Dim.dp12;
            ptLp.rightMargin = Dim.dp8;
            powerTexts.setLayoutParams(ptLp);

            TextView powerTitle = CustomDialog.createBoldText(context, str("morphe_ghost_play_mode_active_title"), 16);
            powerTexts.addView(powerTitle);

            TextView powerHint = CustomDialog.createSecondaryText(
                    context, str("morphe_ghost_play_quick_power_hint"), 12);
            powerTexts.addView(powerHint);

            powerCard.addView(powerTexts);

            powerBadge = CustomDialog.createButton(context, "", null);
            // The whole card toggles.
            powerBadge.setClickable(false);
            powerCard.addView(powerBadge);

            powerCard.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                GhostPlayPatch.toggleSessionGhostMode();
                renderAll(true);
            });
            root.addView(powerCard);

            // Save current ghost video to YouTube watch history section.
            saveHistoryCard = new LinearLayout(context);
            saveHistoryCard.setOrientation(LinearLayout.HORIZONTAL);
            saveHistoryCard.setGravity(Gravity.CENTER_VERTICAL);
            CustomDialog.styleCard(saveHistoryCard);
            LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            saveLp.bottomMargin = Dim.dp8;
            saveHistoryCard.setLayoutParams(saveLp);

            saveHistoryIcon = new ImageView(context);
            saveHistoryIcon.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(22), Dim.dp(22)));
            saveHistoryCard.addView(saveHistoryIcon);

            LinearLayout saveTexts = new LinearLayout(context);
            saveTexts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            stLp.leftMargin = Dim.dp10;
            stLp.rightMargin = Dim.dp8;
            saveTexts.setLayoutParams(stLp);

            saveHistoryTitle = CustomDialog.toSingleLine(CustomDialog.createBoldText(context, "", 14));
            saveTexts.addView(saveHistoryTitle);

            saveHistorySub = CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, "", 12));
            saveTexts.addView(saveHistorySub);
            saveHistoryCard.addView(saveTexts);

            saveHistoryBtn = CustomDialog.createButton(context, "", null);
            saveHistoryBtn.setOnClickListener(this::saveCurrentVideo);
            saveHistoryCard.addView(saveHistoryBtn);
            root.addView(saveHistoryCard);

            // Timer section.
            timerCard = new LinearLayout(context);
            timerCard.setOrientation(LinearLayout.VERTICAL);
            CustomDialog.styleCard(timerCard);
            LinearLayout.LayoutParams timerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            timerLp.bottomMargin = Dim.dp8;
            timerCard.setLayoutParams(timerLp);

            LinearLayout timerHeader = new LinearLayout(context);
            timerHeader.setOrientation(LinearLayout.HORIZONTAL);
            timerHeader.setGravity(Gravity.CENTER_VERTICAL);

            timerIcon = new ImageView(context);
            timerIcon.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(22), Dim.dp(22)));
            setDrawable(timerIcon, "morphe_ghost_play_timer");
            timerIcon.setColorFilter(ThemeUtils.getDialogTextColor());
            timerHeader.addView(timerIcon);

            LinearLayout timerLabels = new LinearLayout(context);
            timerLabels.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlLp.leftMargin = Dim.dp10;
            timerLabels.setLayoutParams(tlLp);

            timerTitle = CustomDialog.createBoldText(context, "", 14);
            timerLabels.addView(timerTitle);

            timerSub = CustomDialog.createSecondaryText(context, "", 12);
            timerLabels.addView(timerSub);

            timerHeader.addView(timerLabels);
            timerHeader.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                timerPickerOpen = !timerPickerOpen;
                GhostTheme.playTimerNudge(timerIcon);
                renderTimer();
            });
            timerCard.addView(timerHeader);

            timerActiveActions = new LinearLayout(context);
            timerCard.addView(timerActiveActions);

            timerPickerArea = new LinearLayout(context);
            timerPickerArea.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tpLp.topMargin = Dim.dp8;
            timerPickerArea.setLayoutParams(tpLp);
            timerCard.addView(timerPickerArea);

            root.addView(timerCard);

            // Auto-ghost channel section.
            LinearLayout channelCard = new LinearLayout(context);
            channelCard.setOrientation(LinearLayout.VERTICAL);
            CustomDialog.styleCard(channelCard);
            channelContent = new LinearLayout(context);
            channelContent.setOrientation(LinearLayout.HORIZONTAL);
            channelContent.setGravity(Gravity.CENTER_VERTICAL);
            channelCard.addView(channelContent);
            root.addView(channelCard);

            // Local Ghost history shortcut section.
            localHistoryCard = new LinearLayout(context);
            localHistoryCard.setOrientation(LinearLayout.HORIZONTAL);
            localHistoryCard.setGravity(Gravity.CENTER_VERTICAL);
            CustomDialog.styleCard(localHistoryCard);
            LinearLayout.LayoutParams lhLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lhLp.topMargin = Dim.dp8;
            localHistoryCard.setLayoutParams(lhLp);

            ImageView historyIcon = new ImageView(context);
            historyIcon.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(20), Dim.dp(20)));
            setDrawable(historyIcon, "morphe_ghost_play_history");
            historyIcon.setColorFilter(ThemeUtils.getDialogTextColor());
            localHistoryCard.addView(historyIcon);

            LinearLayout historyTexts = new LinearLayout(context);
            historyTexts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams htLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            htLp.leftMargin = Dim.dp10;
            htLp.rightMargin = Dim.dp8;
            historyTexts.setLayoutParams(htLp);

            TextView historyTitle = CustomDialog.toSingleLine(CustomDialog.createBoldText(
                    context, str("morphe_ghost_play_history_title"), 14));
            historyTexts.addView(historyTitle);

            localHistorySub = CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, "", 12));
            historyTexts.addView(localHistorySub);
            localHistoryCard.addView(historyTexts);

            ImageView chevron = new ImageView(context);
            chevron.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(16), Dim.dp(16)));
            setDrawable(chevron, "morphe_ghost_play_chevron");
            chevron.setColorFilter(ThemeUtils.getDialogSecondaryTextColor());
            localHistoryCard.addView(chevron);

            localHistoryCard.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                dialog.dismiss();
                showHistoryDialog(context, null);
            });
            root.addView(localHistoryCard);

            renderAll(false);
        }

        private void renderAll(boolean animatePower) {
            renderPower(animatePower);
            renderSaveToHistory();
            renderTimer();
            renderChannel();
            renderLocalHistory();
        }

        private void renderSaveToHistory() {
            if (!GhostPlayPatch.canSaveCurrentVideoToHistory()) {
                saveHistoryCard.setVisibility(View.GONE);
                return;
            }
            saveHistoryCard.setVisibility(View.VISIBLE);

            String videoId = GhostPlayPatch.getCurrentVideoId();
            String videoTitle = VideoInformation.getVideoTitle();
            saveHistorySub.setText(Utils.isNotEmpty(videoTitle) ? videoTitle : videoId);

            final boolean saved = GhostPlayPatch.isVideoSavedToHistory(videoId);
            final boolean saving = !saved && GhostPlayPatch.isSavingToHistory(videoId);
            setDrawable(saveHistoryIcon, saved ? "morphe_ghost_play_saved" : "morphe_ghost_play_save_history");
            saveHistoryIcon.setColorFilter(ThemeUtils.getDialogTextColor());
            saveHistoryTitle.setText(str(saved
                    ? "morphe_ghost_play_quick_saved_history_title"
                    : "morphe_ghost_play_quick_save_history_title"));
            saveHistoryBtn.setEnabled(!saved && !saving);
            saveHistoryBtn.setText(str(saved ? "morphe_ghost_play_quick_saved_btn"
                    : saving ? "morphe_ghost_play_quick_saving_btn"
                    : "morphe_ghost_play_quick_save_btn"));
            CustomDialog.setButtonColors(saveHistoryBtn, !saved && !saving);
        }

        private void saveCurrentVideo(View view) {
            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            GhostPlayPatch.saveCurrentVideoToHistory(() -> {
                if (dialog.isShowing()) {
                    renderSaveToHistory();
                }
            });
            renderSaveToHistory();
        }

        private void renderLocalHistory() {
            int count = GhostHistoryStore.count();
            if (!Settings.GHOST_PLAY_LOCAL_HISTORY.get() && count == 0) {
                localHistoryCard.setVisibility(View.GONE);
                return;
            }
            localHistoryCard.setVisibility(View.VISIBLE);
            if (count == 0) {
                localHistorySub.setText(str("morphe_ghost_play_history_empty"));
            } else {
                localHistorySub.setText(str(
                        GhostPlayPatch.canSaveToYouTubeHistory()
                                ? "morphe_ghost_play_quick_history_sub"
                                : "morphe_ghost_play_quick_history_sub_signed_out",
                        count));
            }
        }

        private void renderPower(boolean animate) {
            boolean active = GhostPlayPatch.isSessionGhostActive();
            long rem = GhostPlayPatch.getTimedGhostRemainingMinutes();

            powerOrb.setBackground(GhostTheme.iconBackground(active));
            CustomDialog.setButtonColors(powerBadge, active);
            if (active) {
                setDrawable(powerGhostIcon, "morphe_ghost_play_button_on");
                powerGhostIcon.clearColorFilter();
                powerRingIcon.setColorFilter(Color.WHITE);
                powerBadge.setText(rem > 0
                        ? str("morphe_ghost_play_toolbar_timed_badge", rem)
                        : str("morphe_ghost_play_state_on"));
            } else {
                setDrawable(powerGhostIcon, "morphe_ghost_play_button_off");
                powerGhostIcon.setColorFilter(ThemeUtils.getDialogSecondaryTextColor());
                powerRingIcon.setColorFilter(ThemeUtils.getDialogSecondaryTextColor());
                powerBadge.setText(str("morphe_ghost_play_state_off"));
            }

            if (animate) {
                GhostTheme.playCuteGhostBounce(powerGhostIcon, active);
                if (GhostTheme.areAnimationsEnabled(context)) {
                    Drawable d = powerGhostIcon.getDrawable();
                    if (d instanceof Animatable anim) {
                        anim.start();
                    }
                }
            }
        }

        private void renderTimer() {
            long rem = GhostPlayPatch.getTimedGhostRemainingMinutes();
            boolean timed = rem > 0L;

            if (timed) {
                timerTitle.setText(str("morphe_ghost_play_quick_timer_running", rem));
                timerSub.setText(str("morphe_ghost_play_quick_timer_running_sub"));
            } else {
                timerTitle.setText(str("morphe_ghost_play_quick_timer_title"));
                timerSub.setText(str("morphe_ghost_play_quick_timer_sub"));
            }

            timerActiveActions.removeAllViews();
            if (timed) {
                timerActiveActions.setVisibility(View.VISIBLE);

                Button changeBtn = CustomDialog.createButton(context,
                        str("morphe_ghost_play_quick_timer_change"), () -> {
                            timerPickerOpen = !timerPickerOpen;
                            renderTimer();
                        });

                Button keepOnBtn = CustomDialog.createAccentButton(context,
                        str("morphe_ghost_play_quick_timer_cancel_keep_on"), null);
                keepOnBtn.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    timerPickerOpen = false;
                    GhostPlayPatch.cancelTimerKeepGhostOn();
                    renderAll(true);
                });

                timerActiveActions.addView(CustomDialog.createButtonRow(context, changeBtn, keepOnBtn));
            } else {
                timerActiveActions.setVisibility(View.GONE);
            }

            timerPickerArea.removeAllViews();
            if (timerPickerOpen) {
                timerPickerArea.setVisibility(View.VISIBLE);

                Button[] presets = new Button[TIMER_PRESET_MINUTES.length];
                for (int i = 0; i < presets.length; i++) {
                    final int mins = TIMER_PRESET_MINUTES[i];
                    presets[i] = CustomDialog.createButton(context,
                            str("morphe_ghost_play_toolbar_timed_badge", mins), () -> applyTimerMinutes(mins));
                }
                timerPickerArea.addView(CustomDialog.createButtonRow(context, presets));

                LinearLayout customRow = new LinearLayout(context);
                customRow.setOrientation(LinearLayout.HORIZONTAL);
                customRow.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                crLp.topMargin = Dim.dp8;
                customRow.setLayoutParams(crLp);

                EditText customInput = CustomDialog.createEditText(context);
                customInput.setHint(str("morphe_ghost_play_timer_custom_hint"));
                customInput.setInputType(InputType.TYPE_CLASS_NUMBER);
                customInput.setSingleLine(true);
                LinearLayout.LayoutParams ciLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                ciLp.rightMargin = Dim.dp8;
                customInput.setLayoutParams(ciLp);

                Button setBtn = CustomDialog.createAccentButton(context, str("morphe_set"), null);
                setBtn.setOnClickListener(v -> {
                    String raw = customInput.getText() == null ? "" : customInput.getText().toString().trim();
                    try {
                        int mins = Integer.parseInt(raw);
                        if (mins >= 1 && mins <= TIMER_MAX_MINUTES) {
                            applyTimerMinutes(mins);
                        } else {
                            Utils.showSnackbarShort(str("morphe_ghost_play_timer_invalid_toast"));
                        }
                    } catch (NumberFormatException ex) {
                        Logger.printDebug(() -> "renderTimer failure", ex);
                        Utils.showSnackbarShort(str("morphe_ghost_play_timer_invalid_toast"));
                    }
                });

                customRow.addView(customInput);
                customRow.addView(setBtn);
                timerPickerArea.addView(customRow);
            } else {
                timerPickerArea.setVisibility(View.GONE);
            }
        }

        private void applyTimerMinutes(int minutes) {
            timerPickerOpen = false;
            GhostPlayPatch.enableTimedGhostMode(minutes);
            GhostTheme.playTimerNudge(timerIcon);
            Utils.showSnackbarShort(str("morphe_ghost_play_timer_set_toast", minutes));
            renderAll(true);
        }

        private void renderChannel() {
            channelContent.removeAllViews();

            String channelName = VideoInformation.getChannelName();
            String channelId = VideoInformation.getChannelId();
            int totalCount = GhostChannelStore.count();

            ImageView chIcon = new ImageView(context);
            chIcon.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(22), Dim.dp(22)));
            setDrawable(chIcon, "morphe_ghost_play_channels");
            boolean listed = Utils.isNotEmpty(channelName) && GhostChannelStore.contains(channelId, channelName);
            chIcon.setColorFilter(ThemeUtils.getDialogTextColor());
            channelContent.addView(chIcon);

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tcLp.leftMargin = Dim.dp10;
            tcLp.rightMargin = Dim.dp8;
            textCol.setLayoutParams(tcLp);

            TextView title = CustomDialog.toSingleLine(CustomDialog.createBoldText(context, "", 14));

            TextView sub = CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, "", 12));

            if (Utils.isNotEmpty(channelName)) {
                title.setText(channelName);
                sub.setText(str(listed
                        ? "morphe_ghost_play_quick_channel_state_on"
                        : "morphe_ghost_play_quick_channel_state_off"));
            } else {
                title.setText(str("morphe_ghost_play_manage_channels_title"));
                sub.setText(str("morphe_ghost_play_quick_channel_count", totalCount));
            }
            textCol.addView(title);
            textCol.addView(sub);
            channelContent.addView(textCol);

            if (Utils.isNotEmpty(channelName)) {
                Button toggleBtn = CustomDialog.createButton(context,
                        str(listed ? "morphe_ghost_play_state_on" : "morphe_ghost_play_state_off"), null);
                CustomDialog.setButtonColors(toggleBtn, listed);
                ((LinearLayout.LayoutParams) toggleBtn.getLayoutParams()).rightMargin = Dim.dp8;
                toggleBtn.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    if (GhostChannelStore.contains(channelId, channelName)) {
                        GhostChannelStore.remove(channelId, channelName);
                        Utils.showSnackbarShort(str("morphe_ghost_play_channel_removed_toast", channelName));
                    } else {
                        GhostChannelStore.ChannelEntry base = new GhostChannelStore.ChannelEntry(
                                channelId != null ? channelId : "",
                                channelName,
                                "", "", "", "", Collections.emptyList(), System.currentTimeMillis()
                        );
                        GhostChannelStore.addOrUpdate(base);
                        GhostPlayPatch.markCurrentVideoIfMatchesChannel();
                        Utils.showSnackbarShort(str("morphe_ghost_play_channel_added_toast", channelName));
                        GhostChannelSearchApi.fetchDetailsAsync(base, updated -> {
                            if (updated != null && GhostChannelStore.contains(updated.channelId(), updated.name())) {
                                GhostChannelStore.addOrUpdate(updated);
                            }
                        });
                    }
                    renderChannel();
                });
                channelContent.addView(toggleBtn);
            }

            channelContent.addView(CustomDialog.createButton(context,
                    str("morphe_ghost_play_quick_channel_manage_btn", totalCount), () -> {
                        dialog.dismiss();
                        GhostChannelManagerDialog.show(context, null);
                    }));
        }
    }

    private static void setDrawable(ImageView iv, String name) {
        int id = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, name);
        if (id != 0) {
            iv.setImageResource(id);
        }
    }

    /**
     * Shows the on-device Ghost mode history dialog using a recycled ListView and live filter.
     */
    public static void showHistoryDialog(@Nullable Context rawContext, @Nullable Runnable onDismiss) {
        try {
            Context context = resolveActivityContext(rawContext);
            if (context == null) return;

            List<GhostHistoryStore.Entry> allEntries = GhostHistoryStore.getAll();
            boolean hasEntries = !allEntries.isEmpty();
            String sizeText = GhostHistoryStore.getFormattedSize();

            CustomDialog.Builder builder = new CustomDialog.Builder(context)
                    .setTitle(str("morphe_ghost_play_history_title"))
                    .setOkButton(str("morphe_settings_close"))
                    .setNeutralButton(hasEntries ? str("morphe_clear_all") : null,
                            hasEntries ? () -> showClearHistoryConfirm(context, onDismiss) : null);
            if (!hasEntries) {
                builder.setMessage(str("morphe_ghost_play_history_empty"));
            }
            CustomDialog customDialog = builder.build();
            Dialog dialog = customDialog.getDialog();
            dialog.setOnDismissListener(d -> {
                ThumbnailLoader.evictAll();
                if (onDismiss != null) onDismiss.run();
            });

            if (hasEntries) {
                LinearLayout container = new LinearLayout(context);
                container.setOrientation(LinearLayout.VERTICAL);

                // Placed directly in the content container instead of Builder.setMessage,
                // which wraps the message in a weighted ScrollView and steals height from the list.
                TextView subtitleView = CustomDialog.createSecondaryText(
                        context, str("morphe_ghost_play_history_subtitle_size", allEntries.size(), sizeText), 14);
                LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                subLp.bottomMargin = Dim.dp8;
                subtitleView.setLayoutParams(subLp);
                container.addView(subtitleView);

                EditText filterInput = CustomDialog.createEditText(context);
                filterInput.setHint(str("morphe_ghost_play_history_search_hint"));
                filterInput.setSingleLine(true);
                LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                fLp.bottomMargin = Dim.dp8;
                filterInput.setLayoutParams(fLp);
                container.addView(filterInput);

                List<GhostHistoryStore.Entry> filtered = new ArrayList<>(allEntries);

                TextView emptyView = CustomDialog.createSecondaryText(
                        context, str("morphe_ghost_play_history_no_match"), 14);
                emptyView.setGravity(Gravity.CENTER);
                emptyView.setPadding(Dim.dp12, Dim.dp20, Dim.dp12, Dim.dp20);
                emptyView.setVisibility(View.GONE);

                HistoryAdapter adapter = new HistoryAdapter(context, filtered,
                        GhostPlayPatch.canSaveToYouTubeHistory());
                ListView listView = new ListView(context);
                listView.setDivider(null);
                listView.setDividerHeight(Dim.dp6);
                listView.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                listView.setAdapter(adapter);
                listView.setOnItemClickListener((parent, view, position, id) -> {
                    if (position < 0 || position >= filtered.size()) return;
                    GhostHistoryStore.Entry entry = filtered.get(position);
                    dialog.dismiss();
                    GhostPlayPatch.playVideoInGhostMode(entry.videoId(), entry.positionMs());
                });
                listView.setOnItemLongClickListener((parent, view, position, id) -> {
                    if (position < 0 || position >= filtered.size()) return false;
                    GhostHistoryStore.Entry entry = filtered.get(position);
                    GhostHistoryStore.remove(entry.videoId());
                    allEntries.removeIf(e -> e.videoId().equals(entry.videoId()));
                    filtered.remove(position);
                    adapter.notifyDataSetChanged();
                    emptyView.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
                    Utils.showSnackbarShort(str("morphe_ghost_play_history_item_removed_toast"));
                    return true;
                });

                FrameLayout listContainer = new FrameLayout(context);
                listContainer.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                listContainer.addView(listView);
                listContainer.addView(emptyView);
                container.addView(listContainer);

                filterInput.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                    @Override
                    public void afterTextChanged(Editable s) {
                        String q = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                        filtered.clear();
                        for (GhostHistoryStore.Entry entry : allEntries) {
                            if (entry.matchesFilter(q)) {
                                filtered.add(entry);
                            }
                        }
                        adapter.notifyDataSetChanged();
                        emptyView.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
                    }
                });

                customDialog.addContent(container, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                customDialog.showFullHeight(true);
            } else {
                dialog.show();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "showHistoryDialog failure", ex);
        }
    }

    private static void showClearHistoryConfirm(Context context, @Nullable Runnable onCleared) {
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_ghost_play_history_clear_confirm_title"))
                .setMessage(str("morphe_ghost_play_history_clear_confirm_message"))
                .setOkButton(str("morphe_clear_all"), () -> {
                    GhostHistoryStore.clear();
                    Utils.showSnackbarShort(str("morphe_ghost_play_history_cleared_toast"));
                    if (onCleared != null) onCleared.run();
                })
                .setCancelButton()
                .show();
    }

    private static final class HistoryAdapter extends BaseAdapter {
        private final Context context;
        private final List<GhostHistoryStore.Entry> items;
        private final boolean canSaveToYouTube;

        HistoryAdapter(Context context, List<GhostHistoryStore.Entry> items, boolean canSaveToYouTube) {
            this.context = context;
            this.items = items;
            this.canSaveToYouTube = canSaveToYouTube;
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public GhostHistoryStore.Entry getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            RowHolder holder;
            View row;
            if (convertView == null) {
                LinearLayout layout = new LinearLayout(context);
                layout.setOrientation(LinearLayout.HORIZONTAL);
                layout.setGravity(Gravity.CENTER_VERTICAL);
                CustomDialog.styleCard(layout);

                // 16:9 thumbnail with rounded clip, duration badge, and bottom progress bar.
                FrameLayout thumbFrame = new FrameLayout(context);
                thumbFrame.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(84), Dim.dp(47)));
                thumbFrame.setBackground(CustomDialog.createRoundedBackground(8, ThemeUtils.getDialogFaintColor()));
                thumbFrame.setClipToOutline(true);

                ImageView placeholder = new ImageView(context);
                placeholder.setLayoutParams(new FrameLayout.LayoutParams(
                        Dim.dp(20), Dim.dp(20), Gravity.CENTER));
                setDrawable(placeholder, "morphe_ghost_play_thumb_placeholder");
                placeholder.setColorFilter(Utils.withAlpha(ThemeUtils.getDialogTextColor(), 0x4D));
                thumbFrame.addView(placeholder);

                ImageView thumbImage = new ImageView(context);
                thumbImage.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                thumbImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumbFrame.addView(thumbImage);

                TextView durationBadge = new TextView(context);
                durationBadge.setTextColor(Color.WHITE);
                durationBadge.setTextSize(9f);
                durationBadge.setTypeface(null, Typeface.BOLD);
                durationBadge.setPadding(Dim.dp4, Dim.dp(1), Dim.dp4, Dim.dp(1));
                durationBadge.setBackground(CustomDialog.createRoundedBackground(3, 0xC8000000));
                FrameLayout.LayoutParams durLp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.END);
                durLp.rightMargin = Dim.dp(3);
                durLp.bottomMargin = Dim.dp(5);
                durationBadge.setLayoutParams(durLp);
                thumbFrame.addView(durationBadge);

                LinearLayout track = new LinearLayout(context);
                track.setOrientation(LinearLayout.HORIZONTAL);
                track.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(3), Gravity.BOTTOM));
                track.setBackgroundColor(0x73000000);

                View fill = new View(context);
                fill.setBackgroundColor(Color.WHITE);
                track.addView(fill);

                View rest = new View(context);
                track.addView(rest);
                thumbFrame.addView(track);

                layout.addView(thumbFrame);

                // Middle text column.
                LinearLayout textCol = new LinearLayout(context);
                textCol.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                textLp.leftMargin = Dim.dp(9);
                textLp.rightMargin = Dim.dp8;
                textCol.setLayoutParams(textLp);

                TextView titleView = CustomDialog.createBoldText(context, "", 14);
                titleView.setMaxLines(2);
                titleView.setEllipsize(TextUtils.TruncateAt.END);
                textCol.addView(titleView);

                TextView metaView = CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, "", 12));
                metaView.setPadding(0, Dim.dp(3), 0, 0);
                textCol.addView(metaView);

                layout.addView(textCol);

                // Right action button: save this video to YouTube watch history.
                ImageView saveBtn = new ImageView(context);
                saveBtn.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp36, Dim.dp36));
                saveBtn.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
                saveBtn.setColorFilter(ThemeUtils.getDialogTextColor());
                saveBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
                saveBtn.setFocusable(false);
                saveBtn.setFocusableInTouchMode(false);
                layout.addView(saveBtn);

                holder = new RowHolder(
                        thumbImage, durationBadge, titleView, metaView, track, fill, rest, saveBtn);
                layout.setTag(holder);
                row = layout;
            } else {
                row = convertView;
                holder = (RowHolder) convertView.getTag();
            }

            GhostHistoryStore.Entry entry = items.get(position);
            // The placeholder under the thumbnail shows until it loads.
            holder.thumbImage.setImageDrawable(null);
            ThumbnailLoader.load(holder.thumbImage, entry.videoId());

            if (entry.durationMs() > 0L) {
                holder.durationBadge.setVisibility(View.VISIBLE);
                holder.durationBadge.setText(formatDuration(entry.durationMs()));
            } else {
                holder.durationBadge.setVisibility(View.GONE);
            }

            holder.titleView.setText(entry.title().isEmpty() ? entry.videoId() : entry.title());

            StringBuilder meta = new StringBuilder();
            if (!entry.channelName().isEmpty()) {
                meta.append(entry.channelName());
            }
            if (entry.positionMs() > 0L) {
                if (Utils.isNotEmpty(meta)) meta.append(" · ");
                meta.append(formatDuration(entry.positionMs()));
            }
            holder.metaView.setText(meta.toString());

            int pct = entry.progressPercent();
            if (pct > 0) {
                holder.track.setVisibility(View.VISIBLE);
                holder.fill.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, pct));
                holder.rest.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, Math.max(0, 100 - pct)));
            } else {
                holder.track.setVisibility(View.GONE);
            }

            if (!canSaveToYouTube) {
                holder.saveBtn.setVisibility(View.GONE);
            } else {
                holder.saveBtn.setVisibility(View.VISIBLE);
                String videoId = entry.videoId();
                boolean saved = entry.savedToYouTube() || GhostPlayPatch.isSavedToHistoryInSession(videoId);
                boolean saving = GhostPlayPatch.isSavingToHistory(videoId);
                if (saved) {
                    setDrawable(holder.saveBtn, "morphe_ghost_play_saved");
                    holder.saveBtn.setBackground(null);
                    holder.saveBtn.setAlpha(1f);
                    holder.saveBtn.setContentDescription(str("morphe_ghost_play_history_saved_cd"));
                    holder.saveBtn.setOnClickListener(null);
                    holder.saveBtn.setClickable(false);
                } else {
                    setDrawable(holder.saveBtn, "morphe_ghost_play_save_history");
                    holder.saveBtn.setBackground(CustomDialog.createRoundedBackground(
                            20, ThemeUtils.getCancelOrNeutralButtonBackgroundColor()));
                    holder.saveBtn.setAlpha(saving ? 0.45f : 1f);
                    holder.saveBtn.setContentDescription(str("morphe_ghost_play_history_save_cd"));
                    holder.saveBtn.setClickable(!saving);
                    holder.saveBtn.setOnClickListener(saving ? null : v -> {
                        v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                        GhostPlayPatch.saveToHistory(videoId, entry.positionMs(), this::notifyDataSetChanged);
                        notifyDataSetChanged();
                    });
                }
            }

            return row;
        }
    }

    private record RowHolder(
            ImageView thumbImage,
            TextView durationBadge,
            TextView titleView,
            TextView metaView,
            LinearLayout track,
            View fill,
            View rest,
            ImageView saveBtn
    ) {}

    static String formatDuration(long millis) {
        long totalSec = Math.max(0L, millis / 1000L);
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%d:%02d", m, s);
    }
}
