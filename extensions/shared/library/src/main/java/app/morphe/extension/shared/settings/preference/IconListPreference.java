/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.app.Dialog;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * A {@link CustomDialogListPreference} that shows a full adaptive-icon preview
 * (background + foreground, rounded) next to each list entry.
 * <p>
 * Icons are resolved by convention:
 * {@code morphe_adaptive_background_{value}} and {@code morphe_adaptive_foreground_{value}}
 * are layered and rendered to a rounded bitmap. Entries with no matching resources
 * use a launcher icon of the app, such as the original icon.
 */
@SuppressWarnings({"unused", "deprecation"})
public class IconListPreference extends CustomDialogListPreference {

    public static final int ID_MORPHE_ITEM_ICON = View.generateViewId();

    static final float ICON_SIZE_DP = 48f;
    static final float ICON_CORNER_RADIUS_FRACTION = 0.22f;

    /**
     * Mipmap resource names of the launcher icons of the app, such as the original unpatched
     * icon, by the lowercase entry value that uses them.
     */
    private static final Map<String, String> appLauncherIconNames = new HashMap<>();

    @Nullable
    private static String originalNotificationIconName;

    /** Called from CustomBrandingPatch.setBranding() at app startup. */
    public static void setAppLauncherIconName(String entryValue, String name) {
        appLauncherIconNames.put(entryValue.toLowerCase(Locale.US), name);
    }

    /** Called from CustomBrandingPatch.setBranding() at app startup. */
    public static void setOriginalNotificationIconName(@Nullable String name) {
        originalNotificationIconName = name;
    }

    @Nullable
    static String getOriginalNotificationIconName() {
        return originalNotificationIconName;
    }

    /**
     * Resolves the launcher icon of the app that an entry uses, such as the original unpatched icon.
     * Uses the resource name injected at app startup; falls back to the current app icon.
     */
    static Drawable resolveAppLauncherIconDrawable(Context context, String suffix) {
        String iconName = appLauncherIconNames.get(suffix);
        if (iconName != null && !iconName.isEmpty()) {
            int resId = ResourceUtils.getIdentifier(ResourceType.MIPMAP, iconName);
            if (resId != 0) {
                Drawable drawable = context.getDrawable(resId);
                if (drawable != null) return drawable;
            }
        }
        return context.getPackageManager().getApplicationIcon(context.getApplicationInfo());
    }

    @Nullable
    private Drawable[] iconDrawables;

    public IconListPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public IconListPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public IconListPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public IconListPreference(Context context) {
        super(context);
    }

    /**
     * @return The size of the icon of a row, a dimension in pixels or
     *         {@link ViewGroup.LayoutParams#WRAP_CONTENT} for the width of the drawable.
     */
    protected int getIconWidth() {
        return Dim.dp48;
    }

    protected int getIconHeight() {
        return Dim.dp48;
    }

    /**
     * @return If a row with an icon shows the icon in place of the name, for an icon that shows
     *         the name itself, such as a logo. A row without an icon still shows its name.
     */
    protected boolean iconReplacesText() {
        return false;
    }

    /**
     * Builds a rounded icon drawable for each entry by combining
     * {@code morphe_adaptive_background_{value}} and {@code morphe_adaptive_foreground_{value}}.
     * Falls back to the app's launcher icon for unrecognized entries (e.g. ORIGINAL).
     */
    protected Drawable[] resolveIconDrawables() {
        CharSequence[] values = getEntryValues();
        if (values == null) return new Drawable[0];

        Context context = getContext();
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int sizePx = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, ICON_SIZE_DP, dm));
        float cornerRadius = sizePx * ICON_CORNER_RADIUS_FRACTION;

        Drawable[] drawables = new Drawable[values.length];
        for (int i = 0; i < values.length; i++) {
            String suffix = values[i].toString().toLowerCase(Locale.US);
            drawables[i] = buildIconDrawable(context, suffix, sizePx, cornerRadius);
        }
        return drawables;
    }

    /**
     * Combines background + foreground for a given style suffix into a single
     * rounded-corner drawable rendered at {@code sizePx}.
     */
    @Nullable
    private static Drawable buildIconDrawable(
            Context context, String suffix, int sizePx, float cornerRadius) {
        try {
            int bgResId = resolveResId("morphe_adaptive_background_" + suffix);
            int fgResId = resolveResId("morphe_adaptive_foreground_" + suffix);

            Drawable bg = bgResId != 0 ? context.getDrawable(bgResId) : null;
            Drawable fg = fgResId != 0 ? context.getDrawable(fgResId) : null;

            // Morphe assets are adaptive icon layers (108dp canvas, 72dp safe zone).
            boolean isAdaptive = (bg != null || fg != null);
            Drawable source;
            if (bg != null && fg != null) {
                source = new LayerDrawable(new Drawable[]{bg, fg});
            } else {
                // No morphe assets (e.g. ORIGINAL) - use the launcher icon of the app.
                source = Objects.requireNonNullElseGet(fg,
                        () -> Objects.requireNonNullElseGet(bg,
                                () -> resolveAppLauncherIconDrawable(context, suffix)));
            }

            return renderToRounded(context.getResources(), source, sizePx, cornerRadius, isAdaptive);
        } catch (Exception ex) {
            Logger.printInfo(() -> "buildIconDrawable failure: " + suffix, ex);
            return null;
        }
    }

    static int resolveResId(String name) {
        int resId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, name);
        if (resId == 0) resId = ResourceUtils.getIdentifier(ResourceType.MIPMAP, name);
        return resId;
    }

    static Drawable renderToRounded(
            Resources res, Drawable source, int sizePx, float cornerRadius, boolean isAdaptive) {
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        Path clip = new Path();
        clip.addRoundRect(0, 0, sizePx, sizePx, cornerRadius, cornerRadius, Path.Direction.CW);
        canvas.clipPath(clip);
        if (isAdaptive) {
            // Adaptive icon layers use a 108dp canvas with a 72dp safe zone.
            // Scale so the safe-zone content fills the full bitmap.
            int scaledSize = Math.round(sizePx * (108f / 72f));
            int offset = (scaledSize - sizePx) / 2;
            source.setBounds(-offset, -offset, sizePx + offset, sizePx + offset);
        } else {
            source.setBounds(0, 0, sizePx, sizePx);
        }
        source.draw(canvas);
        return new BitmapDrawable(res, bmp);
    }

    @Override
    protected void showDialog(Bundle state) {
        if (iconDrawables == null) {
            iconDrawables = resolveIconDrawables();
        }

        // Fall back to parent if no drawables could be resolved.
        boolean hasAnyIcon = false;
        for (Drawable d : iconDrawables) {
            if (d != null) { hasAnyIcon = true; break; }
        }
        if (!hasAnyIcon) {
            super.showDialog(state);
            return;
        }

        Context context = getContext();
        CharSequence[] entriesToShow = getEntriesForDialog();
        CharSequence[] entryValues = getEntryValues();

        ListView listView = new ListView(context);
        listView.setId(android.R.id.list);
        listView.setChoiceMode(ListView.CHOICE_MODE_SINGLE);

        IconListPreferenceAdapter adapter = new IconListPreferenceAdapter(
                context,
                entriesToShow,
                entryValues,
                getValue(),
                iconDrawables
        );
        listView.setAdapter(adapter);

        String currentValue = getValue();
        if (currentValue != null) {
            for (int i = 0, length = entryValues.length; i < length; i++) {
                if (currentValue.equals(entryValues[i].toString())) {
                    listView.setItemChecked(i, true);
                    listView.setSelection(i);
                    break;
                }
            }
        }

        CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(getTitle() != null ? getTitle().toString() : "")
                .setCancelButton(this::clearHighlightedEntriesForDialog)
                .build();

        Dialog dialog = customDialog.getDialog();
        dialog.setOnDismissListener(d -> clearHighlightedEntriesForDialog());

        customDialog.addContent(listView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f));

        listView.setOnItemClickListener((parent, view, position, id) -> {
            String selected = entryValues[position].toString();
            if (callChangeListener(selected)) {
                setValue(selected);
                CharSequence[] originalEntries = getEntries();
                if (originalEntries != null && position < originalEntries.length) {
                    setSummary(originalEntries[position]);
                }
                adapter.selectedValue = selected;
                adapter.notifyDataSetChanged();
            }
            clearHighlightedEntriesForDialog();
            dialog.dismiss();
        });

        dialog.show();
    }

    /**
     * Adapter that renders each list row with a checkmark, an adaptive icon preview,
     * and a text label.
     */
    public class IconListPreferenceAdapter extends ArrayAdapter<CharSequence> {

        private static class ViewHolder {
            ImageView checkIcon;
            View placeholder;
            ImageView itemIcon;
            TextView itemText;
        }

        private final CharSequence[] entryValues;
        private final Drawable[] iconDrawables;
        private String selectedValue;

        public IconListPreferenceAdapter(
                Context context,
                CharSequence[] entries,
                CharSequence[] entryValues,
                String selectedValue,
                Drawable[] iconDrawables) {
            super(context, 0, entries);
            this.entryValues = entryValues;
            this.selectedValue = selectedValue;
            this.iconDrawables = iconDrawables;
        }

        @NonNull
        @Override
        public View getView(int position, View convertView, @NonNull ViewGroup parent) {
            View view = convertView;
            ViewHolder holder;

            if (view == null) {
                // The row of CustomDialogListPreference#createCheckedListItem(Context)
                // with an icon before the text, found with ID_MORPHE_ITEM_ICON.
                Context itemContext = getContext();
                LinearLayout row = createCheckedListItem(itemContext, Dim.dp10, Dim.dp12);

                ImageView itemIcon = new ImageView(itemContext);
                itemIcon.setId(ID_MORPHE_ITEM_ICON);
                itemIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                itemIcon.setAdjustViewBounds(true);
                itemIcon.setVisibility(View.INVISIBLE);
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(getIconWidth(), getIconHeight());
                iconParams.setMarginEnd(Dim.dp(14));
                // Before the text, after the checkmark and its placeholder.
                row.addView(itemIcon, row.getChildCount() - 1, iconParams);
                view = row;
                holder = new ViewHolder();
                holder.placeholder = view.findViewById(CustomDialogListPreference.ID_MORPHE_CHECK_ICON_PLACEHOLDER);
                holder.itemText = view.findViewById(CustomDialogListPreference.ID_MORPHE_ITEM_TEXT);
                holder.checkIcon = view.findViewById(CustomDialogListPreference.ID_MORPHE_CHECK_ICON);
                holder.itemIcon = view.findViewById(ID_MORPHE_ITEM_ICON);
                view.setTag(holder);
            } else {
                holder = (ViewHolder) view.getTag();
            }

            holder.itemText.setText(getItem(position));
            holder.itemText.setTextColor(ThemeUtils.getAppForegroundColor());

            boolean isSelected = entryValues[position].toString().equals(selectedValue);
            holder.checkIcon.setVisibility(isSelected ? View.VISIBLE : View.GONE);
            holder.checkIcon.setColorFilter(ThemeUtils.getAppForegroundColor());
            holder.placeholder.setVisibility(isSelected ? View.GONE : View.VISIBLE);

            if (holder.itemIcon != null) {
                Drawable icon = (iconDrawables != null && position < iconDrawables.length)
                        ? iconDrawables[position] : null;
                if (icon != null) {
                    holder.itemIcon.setImageDrawable(icon);
                    holder.itemIcon.setVisibility(View.VISIBLE);
                } else {
                    // The names of a list of icons line up, a name alone has no gap before it.
                    holder.itemIcon.setVisibility(iconReplacesText() ? View.GONE : View.INVISIBLE);
                }
                final boolean iconOnly = iconReplacesText() && icon != null;
                holder.itemText.setVisibility(iconOnly ? View.GONE : View.VISIBLE);
                holder.itemIcon.setContentDescription(iconOnly ? getItem(position) : null);
            }

            return view;
        }
    }
}
