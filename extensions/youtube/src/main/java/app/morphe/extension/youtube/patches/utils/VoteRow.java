/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4840
 * https://github.com/MorpheApp/morphe-patches/pull/6374
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Rows of the sheets to vote on submissions, such as DeArrow titles and SponsorBlock segments.
 */
public final class VoteRow {

    private static final int IMAGE_WIDTH = Dim.dp(112);
    private static final int IMAGE_HEIGHT = Dim.dp(63);

    public interface VoteAction {
        void vote(boolean downvote);
    }

    private VoteRow() {
    }

    /**
     * @param image       Image shown at the start of the row, or null for none.
     * @param details     Shown under the text.
     * @param canDownvote If the row has a downvote button, which only submissions of users have.
     * @param upvoted     If the user already upvoted, which fills the icon.
     * @param downvoted   If the user already downvoted, which fills the icon.
     */
    public static LinearLayout create(Context context, @Nullable View image, CharSequence text,
                                      List<? extends CharSequence> details, boolean canDownvote,
                                      boolean upvoted, boolean downvoted, VoteAction voteAction) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Dim.dp8, 0, Dim.dp8);

        if (image != null) {
            LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(IMAGE_WIDTH, IMAGE_HEIGHT);
            imageParams.setMarginEnd(Dim.dp12);
            row.addView(image, imageParams);
        }

        LinearLayout textLayout = new LinearLayout(context);
        textLayout.setOrientation(LinearLayout.VERTICAL);
        row.addView(textLayout, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        textLayout.addView(CustomDialog.createText(context, text, 16));
        if (!details.isEmpty()) {
            // Not joined to a string, which has no text styles.
            SpannableStringBuilder joined = new SpannableStringBuilder();
            for (CharSequence detail : details) {
                if (joined.length() > 0) joined.append(" · ");
                joined.append(detail);
            }
            textLayout.addView(CustomDialog.createSecondaryText(context, joined, 13));
        }

        addButton(row, "thumb_up", str("morphe_vote_upvote"), upvoted, () -> voteAction.vote(false));
        if (canDownvote) {
            addButton(row, "thumb_down", str("morphe_vote_downvote"), downvoted, () -> voteAction.vote(true));
        }
        return row;
    }

    /**
     * Adds a button to the end of a row.
     *
     * @param iconName Name of an icon of the app, such as "thumb_up".
     * @param selected If the filled icon is used, which the app must have.
     */
    public static void addButton(LinearLayout row, String iconName, String label, boolean selected,
                                 Runnable onClick) {
        Context context = row.getContext();
        ImageView button = new ImageView(context);
        button.setImageResource(getIcon(iconName, selected));
        Drawable drawable = button.getDrawable();
        if (drawable != null) {
            drawable.mutate().setTint(ThemeUtils.getDialogTextColor());
        }
        // Screen readers announce the state, which is otherwise only visible in the icon.
        button.setSelected(selected);
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setBackgroundResource(ThemeUtils.getThemeResourceId(context,
                android.R.attr.selectableItemBackgroundBorderless));
        button.setOnClickListener(v -> onClick.run());
        row.addView(button, new LinearLayout.LayoutParams(Dim.dp48, Dim.dp48));
    }

    /**
     * @return The bold icon if the app uses bold icons and has it, otherwise the regular icon.
     */
    private static int getIcon(String name, boolean filled) {
        String prefix = filled ? "yt_fill_" : "yt_outline_";
        if (Utils.appIsUsingBoldIcons()) {
            // The app has some icons only with one of the endings.
            for (String ending : new String[]{"_black_24", "_vd_theme_24"}) {
                final int boldIcon = ResourceUtils.getDrawableIdentifier(prefix + "experimental_" + name + ending);
                if (boldIcon != 0) {
                    return boldIcon;
                }
            }
        }
        return ResourceUtils.getDrawableIdentifier(prefix + name + "_black_24");
    }
}
