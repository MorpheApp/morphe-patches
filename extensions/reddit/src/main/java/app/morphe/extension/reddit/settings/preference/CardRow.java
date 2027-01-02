/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.ui.Dim;

/**
 * Horizontal row of preview cards with a header, keeping the selected card in view.
 */
final class CardRow extends LinearLayout {

    static final int CARD_WIDTH_DP = 84;
    static final int THUMBNAIL_HEIGHT_DP = 108;
    static final float OUTER_CORNER_DP = 14f;
    static final float SELECTED_BORDER_DP = 3f;
    static final float DEFAULT_BORDER_DP = 1f;

    private final TextView hint;
    private final HorizontalScrollView scrollView;
    private final LinearLayout row;
    private final int cardWidth = Dim.dp(CARD_WIDTH_DP);
    private final int thumbHeight = Dim.dp(THUMBNAIL_HEIGHT_DP);

    @Nullable
    private View lastSelected;
    @Nullable
    private View pendingReveal;

    CardRow(Context context, CharSequence titleText, CharSequence hintText) {
        super(context);
        setOrientation(VERTICAL);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPaddingRelative(Dim.dp16, 0, Dim.dp16, Dim.dp8);

        TextView title = new TextView(context);
        title.setText(titleText);
        title.setTextSize(13);
        title.setTypeface(ThemePreviewPreference.MEDIUM_TYPEFACE);
        title.setTextColor(RedditSettingsStyle.getSettingsTextColor());
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams titleParams = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.setMarginEnd(Dim.dp8);
        header.addView(title, titleParams);

        hint = new TextView(context);
        hint.setText(hintText);
        hint.setTextSize(12);
        hint.setTextColor(RedditSettingsStyle.getSettingsSecondaryTextColor());
        hint.setGravity(Gravity.END);
        hint.setSingleLine(true);
        hint.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(hint, new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addView(header, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scrollView = new HorizontalScrollView(context);
        scrollView.setHorizontalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        row = new LinearLayout(context);
        row.setOrientation(HORIZONTAL);
        row.setPaddingRelative(Dim.dp16, Dim.dp4, Dim.dp16, Dim.dp4);
        row.setClipToPadding(false);

        scrollView.addView(row, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(scrollView, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    void setHint(CharSequence text) {
        hint.setText(text);
    }

    TextView createLabel(Context context, CharSequence text) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextSize(12);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        return label;
    }

    LinearLayout addCard(View thumbnail, TextView label) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setClickable(true);
        card.setFocusable(true);

        card.addView(thumbnail, new LayoutParams(cardWidth, thumbHeight));

        LayoutParams labelParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = Dim.dp4;
        card.addView(label, labelParams);

        LayoutParams cardParams = new LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (row.getChildCount() > 0) {
            cardParams.setMarginStart(Dim.dp8);
        }
        row.addView(card, cardParams);
        return card;
    }

    void setSelected(@Nullable View card) {
        if (card == lastSelected) {
            return;
        }
        lastSelected = card;
        if (card == null) {
            pendingReveal = null;
            return;
        }
        if (isLaidOut() && scrollView.getWidth() > 0) {
            pendingReveal = null;
            reveal(card, true);
        } else {
            pendingReveal = card;
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        View card = pendingReveal;
        if (card != null && scrollView.getWidth() > 0) {
            pendingReveal = null;
            reveal(card, false);
        }
    }

    private void reveal(View card, boolean smooth) {
        final int scrollX = scrollView.getScrollX();
        final int visibleWidth = scrollView.getWidth();
        final int left = card.getLeft();
        final int right = card.getRight();
        if (left >= scrollX && right <= scrollX + visibleWidth) {
            return;
        }
        final int maxScroll = Math.max(0, row.getWidth() - visibleWidth);
        final int targetX = Math.max(0, Math.min(maxScroll,
                left + card.getWidth() / 2 - visibleWidth / 2));
        if (smooth) {
            scrollView.smoothScrollTo(targetX, 0);
        } else {
            scrollView.scrollTo(targetX, 0);
        }
    }
}
