/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4213
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.SpannableStringBuilder;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.preference.captions.CaptionAppearanceEditor;

/**
 * Adds supported Morphe controls to the native captions menu.
 */
@SuppressWarnings("unused")
public final class CaptionMenu {
    private static final String CAPTIONS_SHEET_PATH = "captions_sheet_content.e";

    private static final int BOTTOM_SHEET_STATE_EXPANDED = 3;

    /** Morphe controls of each native caption list. */
    private static final WeakHashMap<ViewGroup, View> menus = new WeakHashMap<>();
    private static WeakReference<Dialog> activeDialog = new WeakReference<>(null);
    private static volatile boolean pendingSheet;
    private static volatile WeakReference<TextView> statusView = new WeakReference<>(null);

    private static final Set<TextView> communityRows = Collections.newSetFromMap(new WeakHashMap<>());

    private static final Set<ListView> directAppearanceRows = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<ViewGroup> styledLists = Collections.newSetFromMap(new WeakHashMap<>());
    private static final WeakHashMap<ViewGroup, Drawable> appearanceArrows = new WeakHashMap<>();
    private static final WeakHashMap<ImageView, Float> hiddenOffMarks = new WeakHashMap<>();

    public interface WatchEntry {
        void patch_refreshCommunityCaptionEntry();
    }

    private static WeakReference<WatchEntry> watchEntry = new WeakReference<>(null);

    public static void bindWatchEntry(WatchEntry entry) {
        watchEntry = new WeakReference<>(entry);
        entry.patch_refreshCommunityCaptionEntry();
    }

    public static boolean nativeCaptionEntryDisabled(boolean nativeAvailable) {
        return !nativeAvailable && !canOpenCommunity();
    }

    /**
     * Injection point.
     * Opens the Morphe caption editor in place of the native captions menu action.
     *
     * @return If the intent was handled and should not be started.
     */
    public static boolean openAppearanceEditor(Context context, @Nullable Intent intent) {
        try {
            if (intent != null && android.provider.Settings.ACTION_CAPTIONING_SETTINGS.equals(intent.getAction())) {
                return CaptionAppearanceEditor.show(context);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "openAppearanceEditor failure", ex);
        }
        return false;
    }

    /** YouTube's caption sheet supplies this explanatory text through Litho. */
    public static CharSequence onCaptionMenuText(@Nullable ContextInterface context, CharSequence text) {
        if (context == null || text == null || !Utils.startsWith(context.patch_getPathBuilder(), CAPTIONS_SHEET_PATH)) {
            return text;
        }
        return switch (text.toString()) {
            case "Change in device settings", "Change in your device settings" ->
                    new SpannableStringBuilder(text).replace(0, text.length(),
                            StringRef.str("morphe_caption_menu_appearance_summary"));
            default -> text;
        };
    }

    private CaptionMenu() {}

    /** Called by the native Watch captions menu action before it requests the track list. */
    public static boolean openCommunityWithoutNativeTracks(boolean nativeAvailable, Context context) {
        if (nativeAvailable || !canOpenCommunity()) return false;
        if (!NekoCapPanel.openCommunity(context)) return false;
        Dialog dialog = activeDialog.get();
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        return true;
    }

    static boolean canOpenCommunity() {
        var session = NekoCapPlayback.session();
        return session != null && (NekoCapPlayback.isActive(session)
                || !NekoCap.tracks(session.video()).isEmpty());
    }

    @Nullable
    public static String communityMenuSummary(@Nullable String nativeSummary) {
        var track = NekoCapPlayback.currentTrack(NekoCapPlayback.session());
        return track == null ? nativeSummary : StringRef.str("morphe_community_captions_active",
                NekoCapPanel.trackLanguage(track));
    }

    static void refreshCommunityRow() {
        Utils.runOnMainThread(() -> {
            WatchEntry entry = watchEntry.get();
            if (entry != null) entry.patch_refreshCommunityCaptionEntry();
            boolean found = canOpenCommunity();
            var track = NekoCapPlayback.currentTrack(NekoCapPlayback.session());
            String title = communityMenuSummary(StringRef.str("morphe_community_captions_provider"));
            for (TextView row : communityRows) {
                row.setText(title);
                updateCommunitySelection(row, track != null);
                row.setVisibility(found ? View.VISIBLE : View.GONE);
            }
            if (track == null) {
                hiddenOffMarks.forEach(ImageView::setAlpha);
                hiddenOffMarks.clear();
            }
        });
    }

    // Reads as the condition it checks, which the callers negate to bail out.
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean hasControls() {
        return CaptionTracks.hasSecondaryLanguage() || NekoCapPlayback.isSupported();
    }

    /**
     * Injection point.
     * Called with the list of the old captions bottom sheet, before its footer is added.
     */
    public static void addToggle(ListView list) {
        if (!hasControls() || menus.containsKey(list)) return;
        if (menuPresentationPatched() && directAppearanceRows.add(list)) {
            // Register before YouTube adds its explanatory footer and binds the native adapter.
            list.addFooterView(createAppearanceRow(list), null, false);
        }
        // Wait for native sheet construction to finish before wrapping its list.
        list.post(() -> {
            try {
                addControlsAboveList(list, () -> dismissListDialog(list));
            } catch (Exception ex) {
                Logger.printException(() -> "addToggle failure", ex);
            }
        });
    }

    /**
     * Injection point.
     * Called for each loaded Litho component.
     */
    public static void onCaptionSheet(CharSequence path, List<Object> ignored) {
        if (!hasControls() || !Utils.startsWith(path, CAPTIONS_SHEET_PATH)) return;

        pendingSheet = true;
        Utils.runOnMainThread(() -> decorate(activeDialog.get()));
    }

    /**
     * Injection point.
     * Called with each created bottom sheet dialog.
     */
    public static void onDialog(@Nullable Dialog dialog) {
        if (dialog == null || !hasControls()) return;
        try {
            activeDialog = new WeakReference<>(dialog);
            Objects.requireNonNull(dialog.getWindow()).getDecorView().getViewTreeObserver()
                    .addOnGlobalLayoutListener(() -> decorate(dialog));
        } catch (Exception ex) {
            Logger.printException(() -> "onDialog failure", ex);
        }
    }

    /**
     * Keeps the adapter and its item indices intact, and adds the toggle as a separate row.
     */
    private static void decorate(@Nullable Dialog dialog) {
        if (!pendingSheet || dialog == null || dialog != activeDialog.get() || !dialog.isShowing()) return;

        try {
            View view = dialog.findViewById(ResourceUtils.getIdentifier(ResourceType.ID, "bottom_sheet_list"));
            if (!(view instanceof ViewGroup list) || list.getParent() == null) return;

            pendingSheet = false;
            if (list instanceof ListView) return;

            if (canOpenCommunity() && nativeButtonReportsUnavailable()
                    && openCommunityWithoutNativeTracks(false, list.getContext())) return;

            addControlsAboveList(list, dialog::dismiss);
        } catch (Exception ex) {
            Logger.printException(() -> "decorate failure", ex);
        }
    }

    private static boolean nativeButtonReportsUnavailable() {
        View player = NekoCapPlayback.currentPlayer();
        if (player == null) return false;

        int buttonId = ResourceUtils.getIdentifier(ResourceType.ID, "player_subtitle_button");
        int labelId = ResourceUtils.getIdentifier(ResourceType.STRING, "accessibility_captions_unavailable");
        if (buttonId == 0 || labelId == 0) return false;

        View button = player.getRootView().findViewById(buttonId);
        return button != null && android.text.TextUtils.equals(button.getContentDescription(),
                button.getResources().getText(labelId));
    }

    private static void addControlsAboveList(ViewGroup list, Runnable dismiss) {
        if (!(list.getParent() instanceof ViewGroup parent)) return;
        View added = menus.get(list);
        if (added != null && added.getParent() == parent) {
            // YouTube can apply its header inset to the list again.
            moveHeaderInset(list, added);
            return;
        }

        // Check before the controls make the sheet taller.
        final boolean expandSheet = !(list instanceof ListView) && captionSheetFullyVisible(list);
        LinearLayout controls = createControls(list.getContext(), dismiss);
        moveHeaderInset(list, controls);
        var controlsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        final int index = parent.indexOfChild(list);
        if (parent instanceof LinearLayout column && column.getOrientation() == LinearLayout.VERTICAL) {
            // Keep the list attached. Moving the list remounts and lays out every Litho
            // caption option again, which stalls the opening animation of the sheet.
            column.addView(controls, index, controlsParams);
        } else {
            ViewGroup.LayoutParams params = list.getLayoutParams();
            LinearLayout wrapper = new LinearLayout(list.getContext());
            wrapper.setOrientation(LinearLayout.VERTICAL);
            parent.removeView(list);
            wrapper.addView(controls, controlsParams);
            wrapper.addView(list, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            parent.addView(wrapper, index, params);
        }
        if (expandSheet && controls.getChildCount() > 0) {
            expandCaptionSheet(list);
        }
        menus.put(list, controls);
        if (menuPresentationPatched() && styledLists.add(list)) {
            list.getViewTreeObserver().addOnGlobalLayoutListener(() -> styleNativeSelection(list));
        }
    }

    private static boolean menuPresentationPatched() { return false; }

    /** Keep the native hit targets and track state. Only adjust their presentation. */
    private static void styleNativeSelection(ViewGroup list) {
        if (!list.isShown()) return;
        boolean communitySelected = NekoCapPlayback.currentTrack(NekoCapPlayback.session()) != null;
        if (list instanceof ListView direct) {
            if (!communitySelected || direct.getFirstVisiblePosition() != 0 || direct.getChildCount() == 0) return;
            View off = direct.getChildAt(0);
            int labelId = ResourceUtils.getIdentifier(ResourceType.ID, "list_item_text");
            int iconId = ResourceUtils.getIdentifier(ResourceType.ID, "list_item_icon_primary");
            int offLabel = ResourceUtils.getIdentifier(ResourceType.STRING, "turn_off_subtitles");
            if (labelId != 0 && iconId != 0 && offLabel != 0
                    && off.findViewById(labelId) instanceof TextView label
                    && android.text.TextUtils.equals(label.getText(), label.getResources().getText(offLabel))
                    && off.findViewById(iconId) instanceof ImageView mark) {
                hideOffMark(mark);
            }
            return;
        }

        // In the native Litho sheet a single mounted group contains Off, tracks and the
        // appearance action. Require its two-icon ending before changing any native glyph.
        if (list.getChildCount() != 1 || !(list.getChildAt(0) instanceof ViewGroup entries)) return;
        ViewGroup first = null;
        ViewGroup last = null;
        for (int i = 0; i < entries.getChildCount(); i++) {
            if (entries.getChildAt(i) instanceof ViewGroup row && row.isClickable()) {
                if (first == null) first = row;
                last = row;
            }
        }
        if (first == null || last == first) return;
        ImageView chevronSlot = null;
        int iconCount = 0;
        boolean rtl = ViewDirection.isRightToLeft(last);
        for (int i = 0; i < last.getChildCount(); i++) {
            if (last.getChildAt(i) instanceof ImageView icon) {
                ++iconCount;
                if ((icon.getLeft() > last.getWidth() / 2) != rtl) chevronSlot = icon;
            }
        }
        if (iconCount != 2 || chevronSlot == null) return;
        showAppearanceChevron(last, chevronSlot);
        if (communitySelected) {
            // Off's checkmark is the only image in the first native option when it is selected.
            for (int i = 0; i < first.getChildCount(); i++) {
                if (first.getChildAt(i) instanceof ImageView mark) hideOffMark(mark);
            }
        }
    }

    private static void showAppearanceChevron(ViewGroup row, ImageView slot) {
        Drawable chevron = appearanceArrows.get(row);
        if (chevron == null) {
            chevron = appearanceChevron(row);
            if (chevron == null) return;
            appearanceArrows.put(row, chevron);
            row.getOverlay().add(chevron);
        }
        // Litho can rebind the original image after layout. Keep its space and draw the
        // replacement in the row's own overlay so rebinding does not restore the outbound arrow.
        if (slot.getAlpha() != 0) slot.setAlpha(0f);
        int size = Dim.dp(18);
        int left = slot.getLeft() + (slot.getWidth() - size) / 2;
        int top = slot.getTop() + (slot.getHeight() - size) / 2;
        chevron.setBounds(left, top, left + size, top + size);
    }

    private static void hideOffMark(ImageView mark) {
        if (hiddenOffMarks.putIfAbsent(mark, mark.getAlpha()) == null) mark.setAlpha(0f);
    }

    @Nullable
    private static View captionSheet(View list) {
        final int sheetId = ResourceUtils.getIdentifier(ResourceType.ID, "design_bottom_sheet");
        return sheetId == 0 ? null : list.getRootView().findViewById(sheetId);
    }

    /**
     * YouTube sets the collapsed height of the sheet once, from its first layout without the
     * controls. A sheet that shows all of its options then cuts off the last ones and is expanded.
     * A taller sheet already scrolls its options and keeps the native height.
     */
    private static boolean captionSheetFullyVisible(View list) {
        View sheet = captionSheet(list);
        return sheet != null && sheet.getParent() instanceof View container
                && container.getHeight() - sheet.getTop() >= sheet.getHeight();
    }

    private static void expandCaptionSheet(View list) {
        View sheet = captionSheet(list);
        if (sheet == null) return;
        sheet.post(() -> {
            if (!sheet.isAttachedToWindow()) return;
            try {
                expandNativeSheet(sheet, BOTTOM_SHEET_STATE_EXPANDED);
            } catch (IllegalArgumentException ex) {
                Logger.printException(() -> "Unable to expand native captions sheet", ex);
            }
        });
    }

    // Body supplied by the stock-version-specific menu patch, which reads the state.
    @SuppressWarnings("SameParameterValue")
    private static void expandNativeSheet(View sheet, int state) {}

    /**
     * The native list reserves space underneath the overlaid header of the sheet.
     */
    private static void moveHeaderInset(View list, View controls) {
        final int inset = list.getPaddingTop();
        if (inset == 0) return;

        controls.setPaddingRelative(0, inset, 0, 0);
        list.setPaddingRelative(list.getPaddingStart(), 0, list.getPaddingEnd(), list.getPaddingBottom());
    }

    private static int switchColor(Context context, String name, int fallback) {
        final int id = ResourceUtils.getIdentifier(ResourceType.COLOR, name);
        return id == 0 ? fallback : context.getColor(id);
    }

    private static GradientDrawable switchShape(float widthDp, float heightDp, ColorStateList colors) {
        GradientDrawable shape = new GradientDrawable();
        shape.setSize(Dim.dp(widthDp), Dim.dp(heightDp));
        shape.setCornerRadius(Dim.dp(heightDp) / 2f);
        shape.setColor(colors);
        return shape;
    }

    private static void dismissListDialog(ListView list) {
        Dialog dialog = activeDialog.get();
        if (dialog != null && dialog.getWindow() != null
                && list.getRootView() == dialog.getWindow().getDecorView()) dialog.dismiss();
    }

    private static LinearLayout createControls(Context context, Runnable closeMenu) {
        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.VERTICAL);
        if (CaptionTracks.hasSecondaryLanguage()) addBilingualControls(controls);
        if (NekoCapPlayback.isSupported()) {
            NekoCap.observe(VideoInformation.getVideoId());
            TextView community = new TextView(context);
            styleMenuLabel(community);
            community.setText(StringRef.str("morphe_community_captions_provider"));
            community.setGravity(Gravity.CENTER_VERTICAL);
            community.setMinHeight(Dim.dp48);
            community.setPaddingRelative(Dim.dp16, 0, Dim.dp20, 0);
            community.setCompoundDrawablePadding(Dim.dp12);
            community.setBackgroundResource(ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground));
            community.setOnClickListener(view -> {
                if (NekoCapPanel.openCommunity(context)) closeMenu.run();
            });
            community.setVisibility(View.GONE);
            communityRows.add(community);
            controls.addView(community);
            refreshCommunityRow();
        }
        return controls;
    }

    private static void updateCommunitySelection(TextView row, boolean selected) {
        if (row.getCompoundDrawablesRelative()[0] != null && row.isSelected() == selected) return;
        row.setSelected(selected);
        row.setCompoundDrawablesRelative(
                menuIcon(row.getContext(), "yt_outline_people_black_24", 24), null,
                selected ? menuIcon(row.getContext(), "quantum_ic_done_white_24", 20) : null, null);
    }

    private static View createAppearanceRow(ListView list) {
        Context context = list.getContext();
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Dim.dp48);
        row.setPaddingRelative(Dim.dp16, Dim.dp8, Dim.dp20, Dim.dp8);
        row.setBackgroundResource(ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground));

        ImageView icon = new ImageView(context);
        icon.setImageDrawable(menuIcon(context, "yt_outline_experimental_font_square_black_24", 24));
        var iconParams = new LinearLayout.LayoutParams(Dim.dp(24), Dim.dp(24));
        iconParams.setMarginEnd(Dim.dp12);
        row.addView(icon, iconParams);

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(context);
        title.setText(StringRef.str("morphe_caption_menu_appearance_title"));
        styleMenuLabel(title);
        labels.addView(title);
        TextView summary = new TextView(context);
        ThemeUtils.setThemeTextStyle(summary, android.R.attr.textAppearanceSmall,
                android.R.attr.textColorSecondary);
        summary.setText(StringRef.str("morphe_caption_menu_appearance_summary"));
        labels.addView(summary);
        row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        ImageView end = new ImageView(context);
        end.setImageDrawable(appearanceChevron(row));
        row.addView(end, new LinearLayout.LayoutParams(Dim.dp(24), Dim.dp(24)));
        row.setContentDescription(title.getText() + ", " + summary.getText());
        labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        row.setOnClickListener(view -> {
            if (CaptionAppearanceEditor.show(context)) dismissListDialog(list);
        });
        return row;
    }

    @Nullable
    private static Drawable appearanceChevron(View view) {
        boolean rtl = ViewDirection.isRightToLeft(view);
        return menuIcon(view.getContext(),
                rtl ? "yt_outline_chevron_left_grey600_24" : "yt_outline_chevron_right_black_24", 18);
    }

    @Nullable
    private static Drawable menuIcon(Context context, String name, int size) {
        int id = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, name);
        Drawable icon = id == 0 ? null : context.getDrawable(id);
        if (icon == null) return null;
        icon = icon.mutate();
        icon.setTint(ThemeUtils.getAppForegroundColor());
        icon.setBounds(0, 0, Dim.dp(size), Dim.dp(size));
        return icon;
    }

    private static void addBilingualControls(LinearLayout controls) {
        Context context = controls.getContext();
        controls.addView(createToggle(context));
        TextView status = new TextView(context);
        ThemeUtils.setThemeTextStyle(status, android.R.attr.textAppearanceSmall,
                android.R.attr.textColorSecondary);
        status.setPaddingRelative(Dim.dp16, 0, Dim.dp20, Dim.dp(8));
        status.setVisibility(View.GONE);
        controls.addView(status);
        status.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View view) {
                statusView = new WeakReference<>(status);
                updateStatus(status);
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View view) {
                if (statusView.get() == status) statusView.clear();
            }
        });
    }

    static void requestStatusRefresh() {
        TextView status = statusView.get();
        if (status != null) status.post(() -> {
            if (statusView.get() == status && status.isAttachedToWindow()) updateStatus(status);
        });
    }

    private static void updateStatus(TextView status) {
        String key = switch (CaptionTracks.secondaryStatus()) {
            case NONE -> null;
            case PREPARING -> "morphe_caption_secondary_status_preparing";
            case UNAVAILABLE -> "morphe_caption_secondary_status_unavailable";
            case TEMPORARY_FAILURE -> "morphe_caption_secondary_status_retry";
        };
        if (key != null) status.setText(StringRef.str(key));
        status.setVisibility(key == null ? View.GONE : View.VISIBLE);
    }

    private static void styleMenuLabel(TextView label) {
        Context context = label.getContext();
        final int textStyle = ResourceUtils.getIdentifier(ResourceType.ATTR, "yt_sys_typography_typestack_body_l_heavy");
        ThemeUtils.setThemeTextStyle(label, textStyle != 0 ? textStyle : android.R.attr.textAppearanceListItem,
                android.R.attr.textColorPrimary);
        if (textStyle == 0) label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    private static Switch createToggle(Context context) {
        Switch toggle = new Switch(context);
        toggle.setText(StringRef.str("morphe_dual_captions_enabled_title"));
        styleMenuLabel(toggle);
        toggle.setPaddingRelative(Dim.dp16, 0, Dim.dp20, 0);
        final int iconId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "quantum_ic_closed_caption_white_24");
        if (iconId != 0) {
            Drawable icon = Objects.requireNonNull(context.getDrawable(iconId)).mutate();
            icon.setTint(ThemeUtils.getAppForegroundColor());
            toggle.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
            toggle.setCompoundDrawablePadding(Dim.dp12);
        }

        applySwitchStyle(toggle, context);
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setMinHeight(Dim.dp48);
        toggle.setChecked(CaptionTracks.dualCaptionEnabled());
        toggle.setOnCheckedChangeListener((button, enabled) -> {
            try {
                CaptionTracks.setDualCaptionsEnabled(enabled);
                requestStatusRefresh();
            } catch (Exception ex) {
                Logger.printException(() -> "setDualCaptionsEnabled failure", ex);
            }
        });
        return toggle;
    }

    /**
     * Uses the size and colors of the native 40x24dp switch glyph, including its transparent margins.
     */
    private static void applySwitchStyle(Switch toggle, Context context) {
        final int light = switchColor(context, "yt_ref_color_constants_baseline_opaque_white1_overlay10", 0xFFE6E6E6);
        final int dark = switchColor(context, "yt_ref_color_constants_baseline_opaque_black3_overlay10", 0xFF272727);
        final int inactive = switchColor(context, "yt_ref_color_constants_default_grey50", 0xFF717171);
        final int[][] states = {{android.R.attr.state_checked}, {}};

        // Switch gives its thumb the full track height. Keep the circle at its own size.
        LayerDrawable thumb = new LayerDrawable(new Drawable[]{switchShape(18, 18, ColorStateList.valueOf(dark))});
        thumb.setLayerSize(0, Dim.dp(18), Dim.dp(18));
        thumb.setLayerGravity(0, Gravity.CENTER);

        // Move the off glyph inward without changing the measured width of the thumb.
        LayerDrawable closedThumb = (LayerDrawable) Objects.requireNonNull(thumb.getConstantState()).newDrawable().mutate();
        final int closedInset = Dim.dp(1.5f);
        closedThumb.setLayerInset(0, closedInset, 0, -closedInset, 0);

        final boolean rtl = ViewDirection.isRightToLeft(context);
        StateListDrawable thumbStates = new StateListDrawable();
        thumbStates.addState(states[0], rtl ? closedThumb : thumb);
        thumbStates.addState(states[1], rtl ? thumb : closedThumb);
        toggle.setThumbDrawable(new InsetDrawable(thumbStates, Dim.dp1, 0, Dim.dp1, 0));
        toggle.setThumbTintList(null);

        GradientDrawable track = switchShape(37, 22, new ColorStateList(states, new int[]{light, inactive}));
        toggle.setTrackDrawable(new InsetDrawable(track, Dim.dp(1.5f), Dim.dp1, Dim.dp(1.5f), Dim.dp1));
        toggle.setTrackTintList(null);

        toggle.setSwitchMinWidth(Dim.dp40);
        toggle.setShowText(false);
    }
}
