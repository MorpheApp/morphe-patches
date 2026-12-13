/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsDuetColors;
import app.morphe.extension.music.patches.lyrics.ui.LyricsDuetColors.DuetSlot;
import app.morphe.extension.music.settings.MusicActivityHook;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.shared.ui.SheetBottomDialog.SlideDialog;

public final class LyricsDuetPaletteSheet {

    private LyricsDuetPaletteSheet() {
    }

    public static void show(Context context, @Nullable Lyrics lyrics, @Nullable Runnable onChanged) {
        if (context instanceof Activity activity
                && (activity.isFinishing() || activity.isDestroyed())) {
            return;
        }
        List<DuetSlot> slots = LyricsDuetColors.slotsFor(lyrics);
        if (slots.isEmpty()) {
            return;
        }
        Map<String, String> agentNames = lyrics == null ? null : lyrics.agentNames();

        LinearLayout sheet = SheetBottomDialog.createMainLayout(context);
        sheet.setPadding(Dim.dp(20), 0, Dim.dp(20), Dim.dp(16));
        sheet.addView(SheetBottomDialog.createTitle(context,
                str("morphe_music_lyrics_duet_colors_title")));
        SlideDialog dialog = SheetBottomDialog.createSlideDialog(context, sheet);

        TagStrip tagStrip = createTagStrip(context, slots, agentNames, onChanged);
        TextView tagHint = CustomDialog.createSecondaryText(
                context, str("morphe_music_lyrics_duet_colors_hint"), 14);
        tagHint.setPadding(0, Dim.dp12, 0, 0);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(tagStrip.root());
        content.addView(tagHint);

        Button reset = pillButton(
                context, str("morphe_settings_reset"),
                ThemeUtils.getOkButtonTextColor(), ThemeUtils.getOkButtonBackgroundColor(), () -> {
                    LyricsDuetColors.resetAllToDefaults();
                    tagStrip.refresh().run();
                    if (onChanged != null) {
                        onChanged.run();
                    }
                });
        Button openTextSize = pillButton(
                context, str("morphe_music_lyrics_text_size_title"),
                ThemeUtils.getCancelOrNeutralButtonTextColor(),
                ThemeUtils.getCancelOrNeutralButtonBackgroundColor(), () -> {
                    dialog.dismissImmediately();
                    MusicActivityHook.openSettings(context, "morphe_music_lyrics_text_size");
                });
        ScrollView scroll = SheetBottomDialog.createCappedScrollView(context, 70);
        scroll.addView(content);
        sheet.addView(scroll);
        LinearLayout actions = new LinearLayout(context);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(0, Dim.dp(48), 1);
        openParams.setMarginEnd(Dim.dp(8));
        actions.addView(openTextSize, openParams);
        actions.addView(reset, new LinearLayout.LayoutParams(0, Dim.dp(48), 1));
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = Dim.dp(12);
        sheet.addView(actions, actionsParams);

        try {
            dialog.show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printDebug(() -> "Could not show duet palette dialog", ex);
        }
    }

    private record TagStrip(HorizontalScrollView root, Runnable refresh) {}

    private static TagStrip createTagStrip(
            Context context,
            List<DuetSlot> slots,
            @Nullable Map<String, String> agentNames,
            @Nullable Runnable onChanged) {
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        row.setPadding(Dim.dp2, Dim.dp2, Dim.dp4, Dim.dp2);
        scroll.addView(row);

        Map<String, TextView> tagViews = new HashMap<>();
        int[] presetSlots = LyricsAppearanceUi.buildTextColorSlots(
                LyricsBackgroundStyle.textColorPresetCount());

        Runnable refresh = () -> {
            for (String agentId : tagViews.keySet()) {
                TextView tag = tagViews.get(agentId);
                if (tag == null) {
                    continue;
                }
                int color = resolvedColor(agentId);
                tag.setTextColor(color | 0xFF000000);
                GradientDrawable background = new GradientDrawable();
                background.setShape(GradientDrawable.RECTANGLE);
                background.setCornerRadius(Dim.dp(999));
                background.setColor(Utils.withAlpha(color, 0x1F));
                background.setStroke(Dim.dp(1), Utils.withAlpha(color, 0x80));
                tag.setBackground(background);
            }
        };

        for (DuetSlot slot : slots) {
            String agentId = slot.key();
            String label = labelForAgent(agentId, slots, agentNames);
            TextView tag = new TextView(context);
            tag.setText(label);
            tag.setAllCaps(true);
            tag.setLetterSpacing(0.08f);
            tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tag.setTypeface(null, Typeface.BOLD);
            tag.setGravity(Gravity.CENTER);
            tag.setSingleLine(true);
            tag.setEllipsize(TextUtils.TruncateAt.END);
            tag.setIncludeFontPadding(false);
            tag.setFocusable(true);
            tag.setMinHeight(Dim.dp(48));
            tag.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Dim.dp8;
            row.addView(tag, params);
            tagViews.put(agentId, tag);

            final String clickedAgent = agentId;
            tag.setOnClickListener(v -> cyclePreset(clickedAgent, presetSlots, refresh, onChanged));
            tag.setOnLongClickListener(v -> {
                openCustomPicker(context, clickedAgent, label, refresh, onChanged);
                return true;
            });
        }
        refresh.run();
        return new TagStrip(scroll, refresh);
    }

    private static void cyclePreset(
            String agentId,
            int[] presetSlots,
            Runnable refresh,
            @Nullable Runnable onChanged) {
        if (presetSlots.length == 0) {
            return;
        }
        int current = resolvedColor(agentId) & 0x00FFFFFF;
        int nextIndex = -1;
        for (int i = 0; i < presetSlots.length; i++) {
            int preset = LyricsBackgroundStyle.resolveTextColor(
                    presetSlots[i], null, false) & 0x00FFFFFF;
            if (preset == current) {
                nextIndex = (i + 1) % presetSlots.length;
                break;
            }
        }
        if (nextIndex < 0) {
            nextIndex = 0;
        }
        int nextSlot = presetSlots[nextIndex];
        int nextColor = LyricsBackgroundStyle.resolveTextColor(nextSlot, null, false);
        if (LyricsDuetColors.AGENT_V1.equalsIgnoreCase(agentId.trim())) {
            LyricsBackgroundStyle.saveSurfaceTextColor(
                    false, nextSlot, LyricsBackgroundStyle.savedCustomTextColor(false));
        } else {
            LyricsDuetColors.saveHex(agentId, LyricsDuetColors.formatRgbHex(nextColor));
        }
        refresh.run();
        if (onChanged != null) {
            onChanged.run();
        }
    }

    private static void openCustomPicker(
            Context context,
            String agentId,
            String label,
            Runnable refresh,
            @Nullable Runnable onChanged) {
        LyricsAppearanceUi.showColorPickerDialog(
                context,
                label,
                resolvedColor(agentId),
                chosenColor -> {
                    String hex = LyricsDuetColors.formatRgbHex(chosenColor);
                    if (LyricsDuetColors.AGENT_V1.equalsIgnoreCase(agentId.trim())) {
                        LyricsBackgroundStyle.saveSurfaceTextColor(false, -1, hex);
                    } else {
                        LyricsDuetColors.saveHex(agentId, hex);
                    }
                    refresh.run();
                    if (onChanged != null) {
                        onChanged.run();
                    }
                });
    }

    private static int resolvedColor(String agentId) {
        if (LyricsDuetColors.AGENT_V1.equalsIgnoreCase(agentId.trim())) {
            return LyricsDuetColors.normalLineTextColor();
        }
        return LyricsDuetColors.parseHexOrDefault(
                LyricsDuetColors.savedHex(agentId), LyricsDuetColors.defaultColor(agentId));
    }

    private static String labelForAgent(
            @Nullable String agentId,
            List<DuetSlot> slots,
            @Nullable Map<String, String> agentNames) {
        String trimmed = agentId == null ? "" : agentId.trim();
        if (!trimmed.isEmpty() && agentNames != null) {
            String name = agentNames.get(trimmed);
            if (name == null) {
                for (Map.Entry<String, String> entry : agentNames.entrySet()) {
                    if (entry.getKey() != null && entry.getKey().trim().equalsIgnoreCase(trimmed)) {
                        name = entry.getValue();
                        break;
                    }
                }
            }
            if (name != null && !name.trim().isEmpty()) {
                return name.trim();
            }
        }
        int ordinal = 1;
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).key().equalsIgnoreCase(trimmed)) {
                ordinal = i + 1;
                break;
            }
        }
        return fallbackVName(trimmed, ordinal);
    }

    private static String fallbackVName(String agentId, int ordinal) {
        int end = agentId.length();
        while (end > 0 && Character.isDigit(agentId.charAt(end - 1))) {
            end--;
        }
        if (end < agentId.length()) {
            try {
                int number = Integer.parseInt(agentId.substring(end));
                if (number > 0) {
                    return "v" + number;
                }
            } catch (NumberFormatException ex) {
                Logger.printDebug(() -> "fallbackVName failure: " + ex);
            }
        }
        return "v" + Math.max(1, ordinal);
    }

    /** A 48dp pill action button styled like the playback speed sheet actions. */
    private static Button pillButton(Context context, String label, int textColor,
                                     int background, Runnable action) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(textColor);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPaddingRelative(Dim.dp(8), 0, Dim.dp(8), 0);
        button.setStateListAnimator(null);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(Dim.dp(24));
        shape.setColor(background);
        int ripple = (textColor & 0x00FFFFFF) | 0x29000000;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape, null));
        button.setOnClickListener(view -> action.run());
        return button;
    }
}
