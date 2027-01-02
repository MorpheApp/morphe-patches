package app.morphe.extension.youtube.shared;

import app.morphe.extension.shared.Logger;

/**
 * Shorts player state.
 */
public final class ShortsPlayerState {

    private static volatile boolean open;

    /**
     * If another page is already shown in place of the Shorts player, see {@link #isClosing()}.
     */
    private static volatile boolean closing;

    /**
     * Shorts player state change listener.
     */
    private static final Event<Boolean> onChange = new Event<>();

    public static void setOpen(boolean isOpen) {
        if (open != isOpen) {
            open = isOpen;
            closing = false;
            Logger.printDebug(() -> "ShortsPlayerState open changed to: " + isOpen);
            onChange.invoke(isOpen);
        }
    }

    /**
     * Must be called on the main thread.
     *
     * @param isClosing If the open Shorts player stopped, or false if a Shorts player is shown.
     */
    public static void setClosing(boolean isClosing) {
        if (open && closing != isClosing) {
            closing = isClosing;
            Logger.printDebug(() -> "ShortsPlayerState closing changed to: " + isClosing);
        }
    }

    public static Event<Boolean> getOnChange() {
        return onChange;
    }

    /**
     * If the Shorts player is currently open.
     */
    public static boolean isOpen() {
        return open;
    }

    /**
     * The view of the Shorts player is detached only after the animation between the pages, and the Shorts player
     * is open until then, also while the other page is already seen.
     *
     * @return If the Shorts player is still open, but it stopped because another page is shown in its place.
     */
    public static boolean isClosing() {
        return closing;
    }
}
