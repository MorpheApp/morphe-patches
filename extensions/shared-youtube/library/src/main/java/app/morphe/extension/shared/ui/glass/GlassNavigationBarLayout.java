/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4338
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import android.graphics.Paint;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.ui.Dim;

/**
 * The layout of the glass navigation bar, shared by the apps: which buttons fit in the capsule,
 * how wide they are and how tall the capsule is. Also used by the preview in the settings.
 */
public final class GlassNavigationBarLayout {

    /**
     * The least width of a button, the size of a touch target.
     */
    private static final int MIN_BUTTON_WIDTH = Dim.dp48;

    /**
     * The least room between the content of two buttons. With less room, the buttons that do not fit
     * in the width of the bar are hidden.
     */
    private static final int MIN_BUTTON_SPACING = Dim.dp8;

    /**
     * The least room above and below the content of the buttons in the capsule.
     */
    private static final int MIN_VERTICAL_PADDING = Dim.dp4;

    /**
     * The usual content width (the median) and the content height of the buttons of the last bar, and the height
     * the app gives the bar, so the preview in the settings shows the buttons as they are.
     */
    public static volatile int lastContentWidth;
    public static volatile int lastContentHeight;
    public static volatile int lastBaseHeight;
    /**
     * The width the app gives each button at least, such as on tablets, where the app gives the buttons
     * a minimum width and centers them, instead of sharing the width of the bar between them.
     */
    public static volatile int lastMinButtonWidth;

    /**
     * The buttons of the last bar, also the buttons hidden because they do not fit, so the preview in the settings
     * shows their icons and labels.
     */
    public static volatile List<WeakReference<View>> lastButtons = Collections.emptyList();
    /**
     * The index in {@link #lastButtons} of the button that is kept in the bar, or -1.
     */
    public static volatile int lastKeptButton = -1;

    /**
     * Keeps the buttons of the last bar, if they changed.
     */
    public static void setLastButtons(List<View> buttons, int kept) {
        lastKeptButton = kept;
        List<WeakReference<View>> seenButtons = lastButtons;
        boolean buttonsChanged = seenButtons.size() != buttons.size();
        for (int i = 0, count = buttons.size(); i < count && !buttonsChanged; i++) {
            buttonsChanged = seenButtons.get(i).get() != buttons.get(i);
        }
        if (buttonsChanged) {
            List<WeakReference<View>> references = new ArrayList<>(buttons.size());
            for (View button : buttons) {
                references.add(new WeakReference<>(button));
            }
            lastButtons = references;
        }
    }

    private GlassNavigationBarLayout() {
    }

    /**
     * @param barWidth     The width of the navigation bar.
     * @param widthPercent The most width of the capsule, in percent of the width of the bar.
     * @param margin       The least room between the ends of the capsule and the edges of the screen.
     * @return The most width of the capsule.
     */
    public static int getMaxCapsuleWidth(int barWidth, int widthPercent, int margin) {
        return Math.max(0, (barWidth - 2 * margin) * widthPercent / 100);
    }

    /**
     * The buttons that fit in the capsule and their width.
     *
     * @param barWidth     The width of the navigation bar.
     * @param buttons      The number of buttons.
     * @param selected     The index of the selected button, or -1.
     * @param kept         The index of the button to keep in the bar, or -1. If it does not fit, the buttons give up
     *                     the room between them to show one more button, if their content is still not cut.
     * @param contentWidth The usual width of the content of the buttons (the icon or the label), the median,
     *                     so a long label that the app cuts does not make every button wider.
     * @param appMinWidth  The width the app gives each button at least, see {@link #lastMinButtonWidth}.
     * @param widthPercent The most width of the capsule, in percent of the width of the bar.
     * @param spacing      The room between the content of two buttons.
     * @param margin       The least room between the ends of the capsule and the edges of the screen.
     * @param fullWidth    If the buttons share the most width of the capsule, also if they need less,
     *                     so the capsule is as wide as with many buttons.
     * @return The number of buttons shown, and the width of each button.
     */
    public static int[] getButtonsLayout(int barWidth, int buttons, int selected, int kept, int contentWidth,
                                         int appMinWidth, int widthPercent, int spacing, int margin,
                                         boolean fullWidth) {
        final int maxWidth = getMaxCapsuleWidth(barWidth, widthPercent, margin);
        final int minWidth = Math.max(MIN_BUTTON_WIDTH, appMinWidth);
        final int minButtonWidth = Math.max(minWidth, contentWidth + MIN_BUTTON_SPACING);
        int shown = Math.max(1, Math.min(buttons, maxWidth / minButtonWidth));
        if (kept >= 0 && !isButtonShown(kept, shown, selected, -1)
                && maxWidth / (shown + 1) >= Math.max(minWidth, contentWidth)) {
            shown++;
        }
        // With less room, the buttons share the most width of the capsule, but never less than the app allows.
        final int buttonWidth = fullWidth
                ? maxWidth / shown
                : Math.min(Math.max(minWidth, contentWidth + spacing), maxWidth / shown);
        return new int[]{shown, buttonWidth};
    }

    /**
     * The buttons that do not fit are hidden from the end, but never the selected one. The kept button is only
     * hidden if there is no room besides the selected one.
     *
     * @param shown    The number of buttons shown, see {@link #getButtonsLayout}.
     * @param selected The index of the selected button, or -1.
     * @param kept     The index of the button to keep in the bar, or -1.
     * @return If the button at the index is shown.
     */
    public static boolean isButtonShown(int index, int shown, int selected, int kept) {
        if (index == selected) return true;
        if (index == kept) return shown > 1 || selected < 0;

        // The selected and the kept button take their place before the buttons in front of them.
        int place = index;
        if (selected > index) place++;
        if (kept > index && kept != selected) place++;
        return place < shown;
    }

    /**
     * The height of the capsule.
     *
     * @param baseHeight    The height the app gives the bar, without the room below the buttons.
     * @param contentHeight The height of the content of the buttons, the icon and the label.
     * @param heightPercent The height of the capsule, in percent of the height the app gives the bar,
     *                      or of the height the buttons need if they need more, such as with a larger font.
     */
    public static int getCapsuleHeight(int baseHeight, int contentHeight, int heightPercent) {
        final int minHeight = contentHeight + 2 * MIN_VERTICAL_PADDING;
        return Math.max(minHeight, Math.round(Math.max(baseHeight, minHeight) * heightPercent / 100f));
    }

    /**
     * @return If the navigation bar is the bar along the bottom of the screen,
     *         not a navigation rail along the side.
     */
    public static boolean isHorizontalBottomBar(View navigationBar) {
        final int width = navigationBar.getWidth();
        final int height = navigationBar.getHeight();
        return width > 0 && height > 0 && width > 2 * height;
    }

    /**
     * The content of the buttons of a navigation bar.
     */
    public static final class Buttons {
        /**
         * Every button, also the buttons hidden because they do not fit,
         * so hiding them does not change how many buttons fit.
         */
        public final List<View> views;
        /**
         * The usual content width of the buttons, the median.
         */
        public final int contentWidth;
        /**
         * The width the app gives each button at least. The buttons are never narrower than the app allows,
         * or they are wider than the capsule, which then cuts the first and the last button.
         */
        public final int minWidth;
        /**
         * The top and the bottom of the content of the buttons shown, in the coordinates of the buttons.
         * The bottom is not more than the top if no button is laid out.
         */
        public final int contentTop;
        public final int contentBottom;

        Buttons(List<View> views, int contentWidth, int minWidth, int contentTop, int contentBottom) {
            this.views = views;
            this.contentWidth = contentWidth;
            this.minWidth = minWidth;
            this.contentTop = contentTop;
            this.contentBottom = contentBottom;
        }

        public int contentHeight() {
            return contentBottom - contentTop;
        }

        public boolean isValid() {
            return contentWidth > 0 && contentBottom > contentTop;
        }
    }

    /**
     * The width of a label, with the text and a copy of the paint it was measured with.
     */
    private record LabelWidth(String text, Paint paint, float width) {
    }

    /**
     * The buttons are measured before each frame, but their labels rarely change.
     */
    private static final Map<TextView, LabelWidth> labelWidths = new WeakHashMap<>();

    /**
     * @return The width of the whole label, measured again only if the text or its font changed.
     */
    private static float measureLabel(TextView label) {
        String text = label.getText().toString();
        Paint paint = label.getPaint();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return paint.measureText(text);

        LabelWidth last = labelWidths.get(label);
        if (last == null || !last.text.equals(text) || !last.paint.equalsForTextMeasurement(paint)) {
            last = new LabelWidth(text, new Paint(paint), paint.measureText(text));
            labelWidths.put(label, last);
        }
        return last.width;
    }

    /**
     * Measures the content (the icon and the label) of the buttons. The size of the buttons comes from their
     * content, so it follows the density, the font size and the language.
     *
     * @param tabs        The parent of the buttons.
     * @param iconIds     The ids of the view that holds the icon of a button, the first one or 0 if not known,
     *                    then the ids of the icon of other kinds of buttons, such as buttons without a label.
     * @param labelId     The id of the label of a button, or 0 if not known.
     * @param hidden      The buttons hidden because they do not fit.
     */
    public static Buttons measureButtons(ViewGroup tabs, int[] iconIds, int labelId, Set<View> hidden) {
        final int count = tabs.getChildCount();
        List<View> buttons = new ArrayList<>(count);
        int[] contentWidths = new int[count];
        int contentTop = Integer.MAX_VALUE;
        int contentBottom = 0;
        final boolean idsKnown = iconIds[0] != 0 && labelId != 0;

        for (int i = 0; i < count; i++) {
            View button = tabs.getChildAt(i);
            if (button.getVisibility() == View.GONE && !hidden.contains(button)) continue;
            if (!(button instanceof ViewGroup group)) continue;

            final boolean laidOut = button.getVisibility() == View.VISIBLE;
            int buttonContentWidth = 0;
            // The icon and the label are children of the button, or are inside a layout the button holds.
            List<View> contents = new ArrayList<>(2);
            for (int j = 0, contentCount = group.getChildCount(); j < contentCount; j++) {
                View child = group.getChildAt(j);
                final int id = child.getId();
                boolean isContent = !idsKnown || id == labelId;
                for (int iconId : iconIds) {
                    isContent |= iconId != 0 && id == iconId;
                }
                if (isContent) {
                    contents.add(child);
                }
            }
            if (idsKnown && contents.isEmpty()) {
                View icon = null;
                for (int iconId : iconIds) {
                    if (icon == null && iconId != 0) {
                        icon = group.findViewById(iconId);
                    }
                }
                View label = group.findViewById(labelId);
                if (icon != null) contents.add(icon);
                if (label != null) contents.add(label);
            }

            for (View child : contents) {
                if (!isShownIn(child, button)) continue;

                // The whole label, also if the button is narrower and the label is cut.
                buttonContentWidth = Math.max(buttonContentWidth, child instanceof TextView label
                        ? (int) Math.ceil(measureLabel(label))
                                + label.getPaddingLeft() + label.getPaddingRight()
                        : child.getWidth());
                if (laidOut && child.getHeight() > 0) {
                    final int top = getTopIn(child, button);
                    contentTop = Math.min(contentTop, top);
                    contentBottom = Math.max(contentBottom, top + child.getHeight());
                }
            }
            contentWidths[buttons.size()] = buttonContentWidth;
            buttons.add(button);
        }

        // A long label, which the app cuts, does not make every button wider.
        Arrays.sort(contentWidths, 0, buttons.size());
        final int contentWidth = buttons.isEmpty() ? 0 : contentWidths[buttons.size() / 2];
        int minWidth = 0;
        for (View button : buttons) {
            minWidth = Math.max(minWidth, button.getMinimumWidth());
        }
        return new Buttons(buttons, contentWidth, minWidth, contentTop, contentBottom);
    }

    /**
     * Hides the buttons that do not fit, see {@link #isButtonShown},
     * and shows the buttons again that fit, such as after a rotation.
     *
     * @return If a button was hidden or shown.
     */
    public static boolean fitButtons(List<View> buttons, int shown, int selected, int kept, Set<View> hidden) {
        boolean changed = false;
        for (int i = 0, count = buttons.size(); i < count; i++) {
            View button = buttons.get(i);
            if (isButtonShown(i, shown, selected, kept)) {
                if (hidden.remove(button)) {
                    button.setVisibility(View.VISIBLE);
                    changed = true;
                }
            } else if (hidden.add(button)) {
                button.setVisibility(View.GONE);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Shows the buttons again that were hidden because they did not fit.
     */
    public static void showHiddenButtons(Set<View> hidden) {
        for (View button : hidden) {
            button.setVisibility(View.VISIBLE);
        }
        hidden.clear();
    }

    /**
     * @return If the view and its parents up to the ancestor are visible.
     */
    private static boolean isShownIn(View view, View ancestor) {
        while (view != ancestor) {
            if (view.getVisibility() != View.VISIBLE) return false;
            ViewParent parent = view.getParent();
            if (!(parent instanceof View parentView)) return false;
            view = parentView;
        }
        return true;
    }

    /**
     * @return The top of the view in the coordinates of the ancestor.
     */
    public static int getTopIn(View view, View ancestor) {
        int top = 0;
        while (view != ancestor) {
            top += view.getTop();
            ViewParent parent = view.getParent();
            if (!(parent instanceof View parentView)) break;
            view = parentView;
        }
        return top;
    }

    /**
     * @return The left of the view in the coordinates of the ancestor, with the translation,
     *         or NaN if the view or a parent is not visible.
     */
    public static float getLeftIn(View view, View ancestor) {
        float left = 0;
        while (view != ancestor) {
            left += view.getLeft() + view.getTranslationX();
            ViewParent parent = view.getParent();
            if (!(parent instanceof View parentView) || view.getVisibility() != View.VISIBLE) {
                return Float.NaN;
            }
            view = parentView;
        }
        return left;
    }
}
