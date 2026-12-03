/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.youtube.settings.preference.captions.CaptionEditorViews.*;

import android.database.DataSetObserver;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.TextView;

@SuppressWarnings("deprecation")
public final class CaptionSettingsRows extends BaseAdapter {
    private final ListAdapter delegate;

    private CaptionSettingsRows(ListAdapter delegate) {
        this.delegate = delegate;
    }

    public static void install(ListView list) {
        ListAdapter original = list.getAdapter();
        if (original == null || original instanceof CaptionSettingsRows) return;
        list.setDivider(null);
        list.setAdapter(new CaptionSettingsRows(original));
    }

    @Override public int getCount() { return delegate.getCount(); }
    @Override public Object getItem(int position) { return delegate.getItem(position); }
    @Override public long getItemId(int position) { return delegate.getItemId(position); }
    @Override public boolean hasStableIds() { return delegate.hasStableIds(); }
    @Override public boolean areAllItemsEnabled() { return delegate.areAllItemsEnabled(); }
    @Override public boolean isEnabled(int position) { return delegate.isEnabled(position); }
    @Override public void registerDataSetObserver(DataSetObserver observer) { delegate.registerDataSetObserver(observer); }
    @Override public void unregisterDataSetObserver(DataSetObserver observer) { delegate.unregisterDataSetObserver(observer); }
    @Override public int getItemViewType(int position) { return delegate.getItemViewType(position); }
    @Override public int getViewTypeCount() { return delegate.getViewTypeCount(); }

    @Override
    public View getView(int position, View recycled, ViewGroup parent) {
        var context = parent.getContext();
        LinearLayout row = recycled instanceof LinearLayout layout ? layout : column(context);
        View old = row.getTag() instanceof View view ? view : null;
        if (old != null && old.getParent() instanceof ViewGroup owner) owner.removeView(old);
        row.removeAllViews();
        View content = delegate.getView(position, old, parent);
        row.setTag(content);
        Object item = getItem(position);
        boolean category = item instanceof PreferenceCategory;
        String key = item instanceof Preference preference ? preference.getKey() : "";
        boolean advanced = "morphe_captions_advanced".equals(key);
        if ((category && position != 0) || advanced) divider(row);
        if (category) {
            TextView title = content.findViewById(android.R.id.title);
            if (title != null) {
                title.setTextSize(13);
                medium(title);
                title.setTextColor(tone(.69f));
            }
        } else {
            content.setMinimumHeight(dp(context, 48));
            TextView title = content.findViewById(android.R.id.title);
            if (title != null) {
                title.setTextSize(16);
                medium(title);
            }
            TextView summary = content.findViewById(android.R.id.summary);
            if (summary != null) {
                summary.setTextSize(13);
                summary.setMaxLines(2);
                summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
                summary.setTextColor(tone(.69f));
            }
        }
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (opensPage(key)) {
            LinearLayout line = new LinearLayout(context);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPaddingRelative(0, 0, dp(context, 16), 0);
            line.addView(content, new LinearLayout.LayoutParams(0, -2, 1));
            ImageView arrow = new ImageView(context);
            var glyph = icon(context, Icon.CHEVRON, tone(.69f), 18);
            glyph.setLayoutDirection(parent.getLayoutDirection());
            arrow.setImageDrawable(glyph);
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            line.addView(arrow, new LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)));
            row.addView(line);
        } else row.addView(content, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private static boolean opensPage(String key) {
        if (key == null) return false;
        return switch (key) {
            case "morphe_caption_cookies", "morphe_auto_captions_style", "morphe_caption_known_audio_languages", "morphe_caption_language_order",
                    "morphe_secondary_caption_language", "morphe_caption_translation_menu",
                    "morphe_caption_appearance_editor", "morphe_captions_advanced" -> true;
            default -> false;
        };
    }
}
