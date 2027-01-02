/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6842
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.view.View;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.LithoRelayoutPatch.RelayoutSpan;

/**
 * Updates the texts that RenderNext draws, which are laid out in its native code.
 * RenderNext does not lay out a text again when only the text hook would change it. If the span gives
 * an updated text, an outdated text is measured again, so its element fits the updated text.
 * If the size did not change, the updated text is drawn in the bounds that RenderNext laid out.
 * A text can also be drawn with a placeholder until it is updated, such as a loading text,
 * in the bounds laid out for the text.
 * <p>
 * The relayouts are requested and scheduled by {@link LithoRelayoutPatch}, for the texts of both engines.
 */
@SuppressWarnings("unused")
public final class RenderNextRelayoutPatch {

    /**
     * Called with the view that draws a text after the text is measured again, which can move the text
     * without a layout of the view.
     */
    private static final List<Consumer<View>> textRelayoutListeners = new CopyOnWriteArrayList<>();

    public static void addTextRelayoutListener(Consumer<View> listener) {
        textRelayoutListeners.add(listener);
    }

    /**
     * Injection point.
     * <p>
     * Called when RenderNext sets the layout of a text, on its layout thread or on the main thread.
     *
     * @return A layout of the placeholder of the text, see {@link RelayoutSpan#getPlaceholderText()},
     *         or the same layout if the text has no placeholder.
     */
    public static Layout onRenderNextTextLayoutSet(Layout layout) {
        try {
            // A layout copied from another text can already be a placeholder.
            if (layout == null || !(layout.getText() instanceof Spanned spanned)
                    || RenderNextElementsPatch.isPlaceholderLayout(layout)) {
                return layout;
            }
            RelayoutSpan[] spans = spanned.getSpans(0, spanned.length(), RelayoutSpan.class);
            for (RelayoutSpan span : spans) {
                CharSequence placeholder = span.getPlaceholderText();
                if (placeholder == null) {
                    continue;
                }
                // The placeholder has the spans of the text, so it's updated as the text.
                SpannableString placeholderText = new SpannableString(placeholder);
                for (RelayoutSpan textSpan : spans) {
                    placeholderText.setSpan(textSpan, 0, placeholderText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                // The text can be outdated before its layout is set, such as a title fetched meanwhile.
                Utils.runOnMainThread(() -> {
                    if (Boolean.TRUE.equals(LithoRelayoutPatch.isOutdated(placeholderText, null))) {
                        LithoRelayoutPatch.scheduleRelayout();
                    }
                });
                return RenderNextElementsPatch.createPlaceholderLayout(layout, placeholderText);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onRenderNextTextLayoutSet failure", ex);
        }
        return layout;
    }

    /**
     * Injection point.
     * <p>
     * Called on the main thread when a RenderNext text paint unit is drawn. An element can be laid out
     * before it's shown, such as the next elements of a list, and the text of its placeholder fetched
     * before its paint units are drawn by a view, so the relayout requested then did not find it.
     */
    public static void onRenderNextTextDrawn(Object unit) {
        try {
            LithoRelayoutPatch.notifyLithoViewMeasuredListener();
            if (LithoRelayoutPatch.isRelayoutScheduled()) {
                return;
            }
            Layout layout = RenderNextElementsPatch.getTextLayout(unit);
            if (layout != null && RenderNextElementsPatch.isPlaceholderLayout(layout)
                    && Boolean.TRUE.equals(LithoRelayoutPatch.isOutdated(layout.getText(), null))) {
                LithoRelayoutPatch.scheduleRelayout();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onRenderNextTextDrawn failure", ex);
        }
    }

    /**
     * Draws the updated texts of the outdated texts that RenderNext laid out, see {@link RelayoutSpan#getUpdatedText(Spanned)}.
     */
    static void updateRenderNextTexts() {
        RenderNextElementsPatch.forEachRenderNextDrawnText((view, text) -> {
            Object unit = text.unit();
            Layout layout = RenderNextElementsPatch.getTextLayout(unit);
            if (layout == null || !(layout.getText() instanceof Spanned spanned)) {
                return;
            }
            for (RelayoutSpan span : spanned.getSpans(0, spanned.length(), RelayoutSpan.class)) {
                if (span.isOutdated() && span.canRelayoutHost(view)) {
                    CharSequence updatedText = span.getUpdatedText(spanned);
                    if (updatedText != null) {
                        RenderNextElementsPatch.relayoutText(view, unit);
                        final boolean replaced = RenderNextElementsPatch.replaceText(view, unit, layout, updatedText,
                                span.allowsEllipsizedReplacement());
                        Logger.printDebug(() -> (replaced ? "Updated RenderNext text: " : "RenderNext text does not fit: ")
                                + updatedText);
                        for (Consumer<View> listener : textRelayoutListeners) {
                            listener.accept(view);
                        }
                    } else if (RenderNextElementsPatch.restorePlaceholderText(view, unit, layout)) {
                        Logger.printDebug(() -> "Restored RenderNext text: " + RenderNextElementsPatch.getTextLayout(unit).getText());
                    }
                    break;
                }
            }
        });
    }
}
