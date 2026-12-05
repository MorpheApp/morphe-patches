/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.settings.search.BaseSearchResultItem;
import app.morphe.extension.shared.settings.search.SearchResultsAdapter;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

@SuppressWarnings("deprecation")
final class AssistantResultsAdapter extends SearchResultsAdapter {
    private static final String BREADCRUMB_TAG = "morphe_assistant_breadcrumb";

    private static final class RowBinding {
        final View view;
        final int position;

        RowBinding(View view, int position) {
            this.view = view;
            this.position = position;
        }
    }

    private final SettingsAssistantHost host;
    private final Runnable onBeforeRootJump;
    private final List<RowBinding> bindings = new ArrayList<>();
    private ViewGroup rowContainer;

    AssistantResultsAdapter(
            SettingsAssistantHost host,
            List<BaseSearchResultItem> items,
            Runnable onBeforeRootJump) {
        super(host.getActivity(), items, host.getSearchController().getFragment(), host.getSearchController());
        this.host = host;
        this.onBeforeRootJump = onBeforeRootJump;
    }

    View createTrackedRow(int position, ViewGroup container) {
        rowContainer = container;
        View row = getView(position, null, container);
        bindings.add(new RowBinding(row, position));
        return row;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View view = super.getView(position, convertView, parent);
        BaseSearchResultItem item = getItem(position);
        if (item != null) {
            bindBreadcrumb(view, item);
        }
        return view;
    }

    @Override
    public void notifyDataSetChanged() {
        super.notifyDataSetChanged();
        if (rowContainer == null) {
            return;
        }
        for (RowBinding binding : bindings) {
            getView(binding.position, binding.view, rowContainer);
        }
    }

    @Override
    public void navigateAndScrollToPreference(BaseSearchResultItem item) {
        if (item.getNavigationKeys().isEmpty() && onBeforeRootJump != null) {
            onBeforeRootJump.run();
        }
        super.navigateAndScrollToPreference(item);
    }

    private void bindBreadcrumb(View view, BaseSearchResultItem item) {
        TextView titleView = view.findViewById(ID_PREFERENCE_TITLE);
        if (titleView == null || !(titleView.getParent() instanceof ViewGroup textContainer)) {
            return;
        }
        TextView breadcrumb = textContainer.findViewWithTag(BREADCRUMB_TAG);
        String navPath = item.getNavigationPath();
        if (navPath == null || navPath.isEmpty()) {
            if (breadcrumb != null) {
                breadcrumb.setVisibility(View.GONE);
            }
            return;
        }

        Context context = view.getContext();
        if (breadcrumb == null) {
            breadcrumb = new TextView(context);
            breadcrumb.setTag(BREADCRUMB_TAG);
            LinearLayout.LayoutParams bcParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            bcParams.bottomMargin = Dim.dp2;
            breadcrumb.setLayoutParams(bcParams);
            breadcrumb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            breadcrumb.setPaddingRelative(0, Dim.dp4, 0, Dim.dp4);
            breadcrumb.setClickable(true);
            breadcrumb.setFocusable(true);
            int selectableBg = ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground);
            if (selectableBg != 0) {
                breadcrumb.setBackgroundResource(selectableBg);
            }
            textContainer.addView(breadcrumb, 0);
        }

        breadcrumb.setVisibility(View.VISIBLE);
        String displayPath = navPath.replace(" > ", " \u203A ");
        breadcrumb.setText(displayPath + " \u203A");
        int accent = host.getAccentColor();
        if (accent != 0) {
            breadcrumb.setTextColor(accent);
        }
        String cdFormat = str("morphe_settings_assistant_open_setting_cd");
        breadcrumb.setContentDescription(!cdFormat.isEmpty()
                ? String.format(Locale.getDefault(), cdFormat, displayPath)
                : displayPath);
        breadcrumb.setOnClickListener(v -> navigateAndScrollToPreference(item));
    }
}
