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
import android.graphics.Typeface;
import android.preference.Preference;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsDuetColors;
import app.morphe.extension.music.patches.lyrics.ui.LyricsDuetColors.AgentRole;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Configures multi-agent / duet vocal colors for TTML agents (v1, v2, v3+, v1000/v2000).
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsDuetColorsPreference extends Preference {

    private boolean dialogOpen;

    public LyricsDuetColorsPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize();
    }

    public LyricsDuetColorsPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    public LyricsDuetColorsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public LyricsDuetColorsPreference(Context context) {
        super(context);
        initialize();
    }

    private void initialize() {
        setTitle(str("morphe_music_lyrics_duet_colors_title"));
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            showDuetColorsDialog(getContext());
            return true;
        });
    }

    public void updateSummary() {
        if (!LyricsDuetColors.isEnabled()) {
            setSummary(str("morphe_music_lyrics_duet_colors_summary"));
            return;
        }
        String summary = str("morphe_music_lyrics_duet_on")
                + " · " + LyricsDuetColors.savedHex(AgentRole.VOICE_1)
                + " · " + LyricsDuetColors.savedHex(AgentRole.VOICE_2);
        setSummary(summary);
    }

    private void showDuetColorsDialog(@Nullable Context context) {
        if (dialogOpen || context == null
                || (context instanceof Activity activity
                && (activity.isFinishing() || activity.isDestroyed()))) {
            return;
        }
        dialogOpen = true;
        Context appContext = context.getApplicationContext();

        final boolean[] draftEnabled = {LyricsDuetColors.isEnabled()};
        final AgentRole[] selectedRole = {AgentRole.VOICE_1};
        final Map<AgentRole, String> draftHexes = new EnumMap<>(AgentRole.class);
        for (AgentRole role : AgentRole.values()) {
            draftHexes.put(role, LyricsDuetColors.savedHex(role));
        }

        int fg = ThemeUtils.getDialogTextColor();
        int mutedFg = LyricsAppearanceUi.withAlpha(fg, 0xA8);
        int dialogBg = ThemeUtils.getDialogBackgroundColor();

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        final Runnable[] refreshRef = new Runnable[1];
        Runnable triggerRefresh = () -> {
            if (refreshRef[0] != null) {
                refreshRef[0].run();
            }
        };

        LyricsAppearanceUi.ToggleRow toggleRow = LyricsAppearanceUi.createToggleRow(
                context,
                str("morphe_music_lyrics_duet_colors_toggle_title"),
                str("morphe_music_lyrics_duet_colors_toggle_summary"),
                draftEnabled[0],
                fg,
                mutedFg,
                checked -> {
                    draftEnabled[0] = checked;
                    triggerRefresh.run();
                });
        toggleRow.row().setPadding(0, 0, 0, Dim.dp8);
        container.addView(toggleRow.row());

        PreviewCard preview = createPreviewCard(context, fg, selectedRole, triggerRefresh);
        container.addView(preview.root());

        Map<AgentRole, TextView> roleChips = createRoleSection(
                context, container, fg, selectedRole, triggerRefresh);

        SwatchPalette palette = createColorSection(
                context, container, fg, selectedRole, draftHexes, triggerRefresh);

        Runnable refreshUi = () -> {
            LyricsBackgroundStyle.PreviewBackground previewBg =
                    LyricsBackgroundStyle.resolvePreviewBackground(appContext, false);
            LyricsBackgroundStyle.updateDynamicPreviewView(
                    preview.blurView(), previewBg.useDynamicBlur(), previewBg.animateBlur());
            preview.bgLayer().setBackground(previewBg.drawable());

            int neutralColor = previewBg.lightSolidBackground()
                    ? LyricsBackgroundStyle.DARK_TEXT_COLOR : 0xFFFFFFFF;

            for (AgentRole role : AgentRole.values()) {
                TextView line = preview.lines().get(role);
                if (line != null) {
                    int base = draftEnabled[0]
                            ? LyricsDuetColors.parseHexOrDefault(
                                    draftHexes.get(role), LyricsDuetColors.defaultColor(role))
                            : neutralColor;
                    boolean focused = !draftEnabled[0] || selectedRole[0] == role;
                    line.setTextColor(LyricsAppearanceUi.withAlpha(base, focused ? 0xFF : 0xBA));
                }
                TextView chip = roleChips.get(role);
                if (chip != null) {
                    LyricsAppearanceUi.styleModeChip(chip, selectedRole[0] == role, fg);
                }
            }

            preview.badge().setText(draftEnabled[0]
                    ? str("morphe_music_lyrics_duet_on") + " · " + roleLabel(selectedRole[0])
                    : str("morphe_music_lyrics_duet_off"));

            String activeHex = draftHexes.get(selectedRole[0]);
            boolean matchedPreset = false;
            for (int i = 0; i < LyricsDuetColors.PRESET_HEXES.length; i++) {
                String presetHex = LyricsDuetColors.PRESET_HEXES[i];
                int presetColor = LyricsDuetColors.parseHexOrDefault(presetHex, 0xFFFFFFFF);
                boolean active = presetHex.equalsIgnoreCase(activeHex);
                if (active) {
                    matchedPreset = true;
                }
                LyricsAppearanceUi.styleSwatchHolder(
                        palette.presetSwatches().get(i), presetColor, active, fg, dialogBg);
            }
            int activeColor = LyricsDuetColors.parseHexOrDefault(
                    activeHex, LyricsDuetColors.defaultColor(selectedRole[0]));
            LyricsAppearanceUi.styleSwatchHolder(
                    palette.customSwatch(),
                    matchedPreset ? LyricsAppearanceUi.withAlpha(fg, 0x22) : activeColor,
                    !matchedPreset, fg, dialogBg);
        };
        refreshRef[0] = refreshUi;

        final Runnable photoLoadedListener = () -> {
            if (dialogOpen) {
                refreshUi.run();
            }
        };
        LyricsBackgroundStyle.addPhotoLoadedListener(photoLoadedListener);
        refreshUi.run();

        LyricsAppearanceUi.showSettingsDialog(
                context,
                str("morphe_music_lyrics_duet_colors_title"),
                container,
                () -> {
                    Settings.LYRICS_DUET_COLORS_ENABLED.save(draftEnabled[0]);
                    for (AgentRole role : AgentRole.values()) {
                        LyricsDuetColors.saveHex(role, draftHexes.get(role));
                    }
                    updateSummary();
                },
                () -> {
                    draftEnabled[0] = false;
                    toggleRow.toggle().setChecked(false);
                    for (AgentRole role : AgentRole.values()) {
                        draftHexes.put(role, LyricsDuetColors.defaultHex(role));
                    }
                    LyricsDuetColors.resetAllToDefaults();
                    updateSummary();
                    refreshUi.run();
                },
                () -> {
                    dialogOpen = false;
                    LyricsBackgroundStyle.removePhotoLoadedListener(photoLoadedListener);
                },
                "Could not show duet colors dialog");
    }

    private record PreviewCard(
            FrameLayout root,
            View bgLayer,
            View blurView,
            TextView badge,
            Map<AgentRole, TextView> lines) {}

    private record SwatchPalette(
            LyricsAppearanceUi.SwatchHolder customSwatch,
            List<LyricsAppearanceUi.SwatchHolder> presetSwatches) {}

    private static PreviewCard createPreviewCard(
            Context context,
            int fg,
            AgentRole[] selectedRole,
            Runnable triggerRefresh) {
        // Multi-line preview card showing v1, v2, v3+, and centered v1000 simultaneously.
        FrameLayout previewFrame = LyricsAppearanceUi.createRoundedPreviewFrame(context, 156, Dim.dp12);
        View bgLayer = new View(context);
        previewFrame.addView(bgLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        View blurView = LyricsBackgroundStyle.createDynamicPreviewView(context);
        previewFrame.addView(blurView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout lineStack = new LinearLayout(context);
        lineStack.setOrientation(LinearLayout.VERTICAL);
        lineStack.setGravity(Gravity.CENTER_VERTICAL);
        lineStack.setPadding(Dim.dp16, Dim.dp10, Dim.dp16, Dim.dp10);

        Map<AgentRole, TextView> previewLines = new EnumMap<>(AgentRole.class);
        previewLines.put(AgentRole.VOICE_1, createPreviewLine(
                context, str("morphe_music_lyrics_duet_preview_v1"), Gravity.START));
        previewLines.put(AgentRole.VOICE_2, createPreviewLine(
                context, str("morphe_music_lyrics_duet_preview_v2"), Gravity.END));
        previewLines.put(AgentRole.VOICE_3, createPreviewLine(
                context, str("morphe_music_lyrics_duet_preview_v3"), Gravity.START));
        previewLines.put(AgentRole.GROUP, createPreviewLine(
                context, str("morphe_music_lyrics_duet_preview_group"), Gravity.CENTER_HORIZONTAL));
        for (Map.Entry<AgentRole, TextView> entry : previewLines.entrySet()) {
            TextView tv = entry.getValue();
            bindRoleClick(tv, entry.getKey(), selectedRole, triggerRefresh);
            lineStack.addView(tv);
        }
        previewFrame.addView(lineStack, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        TextView previewBadge = LyricsAppearanceUi.addPreviewBadge(previewFrame);
        LyricsAppearanceUi.addPreviewBorder(previewFrame, fg);
        return new PreviewCard(previewFrame, bgLayer, blurView, previewBadge, previewLines);
    }

    private static Map<AgentRole, TextView> createRoleSection(
            Context context,
            LinearLayout container,
            int fg,
            AgentRole[] selectedRole,
            Runnable triggerRefresh) {
        container.addView(LyricsAppearanceUi.createSectionHeader(
                context, str("morphe_music_lyrics_duet_role_label"), fg));

        Map<AgentRole, TextView> roleChips = new EnumMap<>(AgentRole.class);
        for (AgentRole role : AgentRole.values()) {
            TextView chip = LyricsAppearanceUi.createModeChip(context, roleLabel(role));
            bindRoleClick(chip, role, selectedRole, triggerRefresh);
            roleChips.put(role, chip);
        }

        LinearLayout chipGrid = new LinearLayout(context);
        chipGrid.setOrientation(LinearLayout.VERTICAL);
        chipGrid.addView(createChipRow(
                roleChips.get(AgentRole.VOICE_1), roleChips.get(AgentRole.VOICE_2), Dim.dp8));
        chipGrid.addView(createChipRow(
                roleChips.get(AgentRole.VOICE_3), roleChips.get(AgentRole.GROUP), 0));
        container.addView(chipGrid);
        return roleChips;
    }

    private static SwatchPalette createColorSection(
            Context context,
            LinearLayout container,
            int fg,
            AgentRole[] selectedRole,
            Map<AgentRole, String> draftHexes,
            Runnable triggerRefresh) {
        container.addView(LyricsAppearanceUi.createSectionHeader(
                context, str("morphe_music_lyrics_duet_color_label"), fg));

        LinearLayout swatchRow = LyricsAppearanceUi.createHorizontalSwatchRow(context, container);
        int swatchCellPx = Dim.dp(44);
        LyricsAppearanceUi.SwatchHolder customSwatch = LyricsAppearanceUi.createSwatchCell(
                context, "+", fg, str("morphe_settings_name_custom_item"));
        customSwatch.hitBox().setOnClickListener(v -> {
            AgentRole role = selectedRole[0];
            int currentColor = LyricsDuetColors.parseHexOrDefault(
                    draftHexes.get(role), LyricsDuetColors.defaultColor(role));
            LyricsAppearanceUi.showColorPickerDialog(
                    context,
                    roleLabel(role),
                    currentColor,
                    chosenColor -> {
                        draftHexes.put(role, LyricsDuetColors.formatRgbHex(chosenColor));
                        triggerRefresh.run();
                    });
        });
        swatchRow.addView(customSwatch.hitBox(), new LinearLayout.LayoutParams(swatchCellPx, swatchCellPx));

        List<LyricsAppearanceUi.SwatchHolder> presetSwatches = new ArrayList<>();
        for (int i = 0; i < LyricsDuetColors.PRESET_HEXES.length; i++) {
            String hex = LyricsDuetColors.PRESET_HEXES[i];
            LyricsAppearanceUi.SwatchHolder swatch = LyricsAppearanceUi.createSwatchCell(
                    context, null, fg,
                    str("morphe_music_lyrics_share_color_swatch", i + 1));
            presetSwatches.add(swatch);
            swatch.hitBox().setOnClickListener(v -> {
                draftHexes.put(selectedRole[0], hex);
                triggerRefresh.run();
            });
            swatchRow.addView(swatch.hitBox(), new LinearLayout.LayoutParams(swatchCellPx, swatchCellPx));
        }
        return new SwatchPalette(customSwatch, presetSwatches);
    }

    private static void bindRoleClick(
            View view, AgentRole role, AgentRole[] selectedRole, Runnable triggerRefresh) {
        view.setOnClickListener(v -> {
            selectedRole[0] = role;
            triggerRefresh.run();
        });
    }

    private static TextView createPreviewLine(Context context, String text, int gravity) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(gravity | Gravity.CENTER_VERTICAL);
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setFocusable(true);
        tv.setPadding(0, Dim.dp(3), 0, Dim.dp(3));
        return tv;
    }

    private static LinearLayout createChipRow(TextView left, TextView right, int bottomMarginPx) {
        LinearLayout row = new LinearLayout(left.getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = bottomMarginPx;
        row.setLayoutParams(rowLp);

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        leftLp.setMarginEnd(Dim.dp8);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(left, leftLp);
        row.addView(right, rightLp);
        return row;
    }

    private static String roleLabel(AgentRole role) {
        return switch (role) {
            case VOICE_1 -> str("morphe_music_lyrics_duet_role_v1");
            case VOICE_2 -> str("morphe_music_lyrics_duet_role_v2");
            case VOICE_3 -> str("morphe_music_lyrics_duet_role_v3");
            case GROUP -> str("morphe_music_lyrics_duet_role_group");
        };
    }
}
