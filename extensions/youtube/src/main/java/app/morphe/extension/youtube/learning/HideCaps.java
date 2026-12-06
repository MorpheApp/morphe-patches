/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

/**
 * Rolling-window guard that keeps a wrong model from blanking the Home feed.
 * <p>
 * The feed is streamed card by card and has no page boundary, so the caps apply to the last
 * {@link #WINDOW_SIZE} scored cards: hide at most 40% of them, always keep at least 6 of them
 * shown, and stop hiding for the rest of the session if more than half of them were asked to be
 * hidden. All three apply; the strictest wins.
 * <p>
 * The pause counts the cards the model asked to hide, not the cards that were actually hidden.
 * Counting actual hides would make the pause unreachable, because the 40% cap stops them first.
 */
final class HideCaps {

    static final int WINDOW_SIZE = 100;
    static final double MAX_HIDDEN_FRACTION = 0.40;
    static final int MIN_VISIBLE = 6;
    static final double PAUSE_FRACTION = 0.50;

    private final boolean[] requested = new boolean[WINDOW_SIZE];
    private final boolean[] hidden = new boolean[WINDOW_SIZE];
    private int index;
    private int count;
    private int hiddenInWindow;
    private int requestedInWindow;
    private boolean paused;

    /**
     * Records one scored card.
     *
     * @param wanted whether the model wants to hide this card.
     * @return whether the card may be hidden now.
     */
    boolean apply(boolean wanted) {
        if (paused) {
            return false;
        }

        boolean hide = wanted;
        if (hide) {
            final int windowCount = Math.min(WINDOW_SIZE, count + 1);
            final int hiddenCount = hiddenInWindow + 1;
            final int maxHidden = (int) Math.floor(MAX_HIDDEN_FRACTION * windowCount);
            if (hiddenCount > maxHidden || windowCount - hiddenCount < MIN_VISIBLE) {
                hide = false;
            }
        }
        record(wanted, hide);
        return hide;
    }

    /** @return whether hiding stopped for the rest of the session. */
    boolean isPaused() {
        return paused;
    }

    private void record(boolean wanted, boolean hide) {
        if (count == WINDOW_SIZE) {
            // Evict the oldest decision before overwriting it.
            if (hidden[index]) hiddenInWindow--;
            if (requested[index]) requestedInWindow--;
        }
        requested[index] = wanted;
        hidden[index] = hide;
        if (wanted) requestedInWindow++;
        if (hide) hiddenInWindow++;
        index = (index + 1) % WINDOW_SIZE;
        if (count < WINDOW_SIZE) count++;

        if (count == WINDOW_SIZE && requestedInWindow > PAUSE_FRACTION * WINDOW_SIZE) {
            paused = true;
        }
    }
}