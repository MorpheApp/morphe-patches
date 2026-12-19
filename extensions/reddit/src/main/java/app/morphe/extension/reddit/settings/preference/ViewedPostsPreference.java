/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6493
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.preference.Preference;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.reddit.patches.HideViewedPostsPatch;
import app.morphe.extension.reddit.patches.HideViewedPostsPatch.ViewedPost;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Lists the posts saved by Hide viewed posts, with search, filter chips, open, remove and clear all.
 */
@SuppressWarnings("deprecation")
public final class ViewedPostsPreference extends Preference {

    private enum Filter {
        ALL("morphe_viewed_posts_filter_all"),
        OPENED("morphe_viewed_posts_filter_opened"),
        SEEN("morphe_viewed_posts_filter_seen");

        final String labelKey;

        Filter(String labelKey) {
            this.labelKey = labelKey;
        }
    }

    private boolean loading;

    public ViewedPostsPreference(Context context) {
        super(context);

        setTitle(str("morphe_viewed_posts_title"));
        setSummary(str("morphe_viewed_posts_summary"));
        setOnPreferenceClickListener(preference -> {
            if (loading) return true;
            loading = true;
            Utils.runOnBackgroundThread(() -> {
                List<ViewedPost> posts = HideViewedPostsPatch.getViewedPosts();
                Utils.runOnMainThread(() -> {
                    loading = false;
                    Context ctx = getContext();
                    if (ctx instanceof Activity activity && (activity.isFinishing() || activity.isDestroyed())) {
                        return;
                    }
                    showDialog(ctx, posts);
                });
            });
            return true;
        });
    }

    private static void showDialog(Context context, List<ViewedPost> initialPosts) {
        if (initialPosts.isEmpty()) {
            new CustomDialog.Builder(context)
                    .setTitle(str("morphe_viewed_posts_title"))
                    .setMessage(str("morphe_viewed_posts_empty"))
                    .setOkButton()
                    .show();
            return;
        }

        List<ViewedPost> allPosts = new ArrayList<>(initialPosts);
        List<ViewedPost> filteredPosts = new ArrayList<>(initialPosts);
        Filter[] currentFilter = {Filter.ALL};
        String[] currentQuery = {""};

        TextView emptyView = CustomDialog.createEmptyText(context, str("morphe_viewed_posts_no_match"));
        String emptyMessage = str("morphe_viewed_posts_empty");
        String noMatchMessage = str("morphe_viewed_posts_no_match");
        String openedLabel = str("morphe_viewed_posts_filter_opened");
        String seenLabel = str("morphe_viewed_posts_filter_seen");
        String justNowLabel = str("morphe_viewed_posts_just_now");
        String removeDesc = str("morphe_viewed_posts_remove");
        int borderlessBgRes = ThemeUtils.getThemeResourceId(
                context, android.R.attr.selectableItemBackgroundBorderless);

        BaseAdapter[] adapterRef = new BaseAdapter[1];
        Runnable applyFilter = () -> {
            filteredPosts.clear();
            String query = currentQuery[0];
            Filter filter = currentFilter[0];
            for (ViewedPost post : allPosts) {
                if (filter == Filter.OPENED && !post.opened()) continue;
                if (filter == Filter.SEEN && post.opened()) continue;

                if (query.isEmpty()
                        || post.title().toLowerCase(Locale.ROOT).contains(query)
                        || (post.community() != null
                        && post.community().toLowerCase(Locale.ROOT).contains(query))) {
                    filteredPosts.add(post);
                }
            }
            emptyView.setText(allPosts.isEmpty() ? emptyMessage : noMatchMessage);
            adapterRef[0].notifyDataSetChanged();
        };

        class RowHolder {
            final TextView titleView;
            final TextView secondaryView;
            @Nullable
            ViewedPost post;

            RowHolder(TextView titleView, TextView secondaryView) {
                this.titleView = titleView;
                this.secondaryView = secondaryView;
            }
        }

        BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return filteredPosts.size();
            }

            @Override
            public ViewedPost getItem(int position) {
                return filteredPosts.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, @Nullable View recycled, ViewGroup parent) {
                LinearLayout row;
                RowHolder holder;
                if (recycled instanceof LinearLayout existing && existing.getTag() instanceof RowHolder tag) {
                    row = existing;
                    holder = tag;
                } else {
                    row = new LinearLayout(context);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setMinimumHeight(Dim.dp(52));
                    row.setPaddingRelative(Dim.dp12, Dim.dp8, Dim.dp4, Dim.dp8);

                    LinearLayout textColumn = new LinearLayout(context);
                    textColumn.setOrientation(LinearLayout.VERTICAL);

                    TextView titleView = CustomDialog.createText(context, "", 16);
                    titleView.setMaxLines(2);
                    titleView.setEllipsize(TextUtils.TruncateAt.END);
                    textColumn.addView(titleView);

                    TextView secondaryView = CustomDialog.toSingleLine(
                            CustomDialog.createSecondaryText(context, "", 12));
                    textColumn.addView(secondaryView);

                    row.addView(textColumn, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

                    holder = new RowHolder(titleView, secondaryView);
                    row.setTag(holder);

                    TextView removeButton = CustomDialog.createSecondaryText(context, "×", 18);
                    removeButton.setGravity(Gravity.CENTER);
                    removeButton.setContentDescription(removeDesc);
                    // Non-focusable so ListView keeps item clicks enabled on the row.
                    removeButton.setFocusable(false);
                    removeButton.setFocusableInTouchMode(false);
                    if (borderlessBgRes != 0) {
                        removeButton.setBackgroundResource(borderlessBgRes);
                    }
                    removeButton.setOnClickListener(v -> {
                        ViewedPost target = holder.post;
                        if (target == null) return;
                        HideViewedPostsPatch.removeViewed(target.id());
                        allPosts.remove(target);
                        filteredPosts.remove(target);
                        emptyView.setText(allPosts.isEmpty() ? emptyMessage : noMatchMessage);
                        adapterRef[0].notifyDataSetChanged();
                    });
                    row.addView(removeButton, new LinearLayout.LayoutParams(Dim.dp40, Dim.dp40));
                }

                ViewedPost post = filteredPosts.get(position);
                holder.post = post;
                holder.titleView.setText(post.title());
                holder.secondaryView.setText(formatSecondary(
                        post, openedLabel, seenLabel, justNowLabel));
                return row;
            }
        };
        adapterRef[0] = adapter;

        EditText searchBar = CustomDialog.createSearchBar(context, str("morphe_viewed_posts_search_hint"), text -> {
            currentQuery[0] = text.trim().toLowerCase(Locale.ROOT);
            applyFilter.run();
        });

        ChoiceGroup<Filter> filterGroup = ChoiceGroup.chips(context, filter -> {
            currentFilter[0] = filter;
            applyFilter.run();
        });
        filterGroup.setOptions(List.of(Filter.values()), filter -> str(filter.labelKey));
        filterGroup.setChecked(Filter.ALL);

        ListView listView = createListView(context, adapter, searchBar);
        listView.setEmptyView(emptyView);

        FrameLayout listContainer = new FrameLayout(context);
        listContainer.setBackground(CustomDialog.createCardBackground());
        listContainer.setClipToOutline(true);
        listContainer.addView(listView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        listContainer.addView(emptyView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        // Take initial focus so the search bar does not open the keyboard right away.
        content.setFocusableInTouchMode(true);
        content.requestFocus();

        LinearLayout.LayoutParams marginParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        marginParams.bottomMargin = Dim.dp8;
        content.addView(searchBar, marginParams);
        content.addView(filterGroup.getView(), marginParams);
        content.addView(listContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Dim.pctHeight(55)));

        CustomDialog[] dialogRef = new CustomDialog[1];
        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_viewed_posts_title"))
                .addContent(content, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                .setOkButton()
                .setNeutralButton(str("morphe_viewed_posts_clear"), () ->
                        new CustomDialog.Builder(context)
                                .setTitle(str("morphe_viewed_posts_clear"))
                                .setMessage(str("morphe_viewed_posts_clear_confirm"))
                                .setOkButton(str("morphe_viewed_posts_clear"), () -> {
                                    HideViewedPostsPatch.clearViewed();
                                    if (dialogRef[0] != null) {
                                        dialogRef[0].dismiss();
                                    }
                                })
                                .setCancelButton()
                                .show())
                .keepOpenOnNeutralClick()
                .build();
        dialogRef[0] = dialog;

        listView.setOnItemClickListener((parent, view, position, id) ->
                openPost(context, dialog, filteredPosts.get(position)));

        dialog.show();
    }

    @SuppressLint("ClickableViewAccessibility")
    private static ListView createListView(Context context, BaseAdapter adapter, EditText searchBar) {
        ListView listView = new ListView(context);
        listView.setDividerHeight(0);
        listView.setPadding(0, Dim.dp4, 0, Dim.dp4);
        listView.setClipToPadding(false);
        listView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        listView.setAdapter(adapter);
        listView.setOnTouchListener((view, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                InputMethodManager manager = context.getSystemService(InputMethodManager.class);
                if (manager != null) {
                    manager.hideSoftInputFromWindow(searchBar.getWindowToken(), 0);
                }
                searchBar.clearFocus();
            }
            return false;
        });
        return listView;
    }

    private static String formatSecondary(ViewedPost post, String openedLabel,
                                          String seenLabel, String justNowLabel) {
        long now = System.currentTimeMillis();
        CharSequence timeText = now - post.time() < DateUtils.MINUTE_IN_MILLIS
                ? justNowLabel
                : DateUtils.getRelativeTimeSpanString(post.time(), now, DateUtils.MINUTE_IN_MILLIS,
                        DateUtils.FORMAT_ABBREV_RELATIVE);
        String state = post.opened() ? openedLabel : seenLabel;
        if (post.community() != null && !post.community().isEmpty()) {
            return post.community() + " · " + state + " · " + timeText;
        }
        return state + " · " + timeText;
    }

    private static void openPost(Context context, CustomDialog dialog, ViewedPost post) {
        dialog.dismiss();
        String id = post.id();
        if (id.startsWith("t3_")) {
            id = id.substring(3);
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://www.reddit.com/comments/" + id));
            intent.setPackage(context.getPackageName());
            context.startActivity(intent);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to open post: " + post.id(), ex);
        }
    }
}
