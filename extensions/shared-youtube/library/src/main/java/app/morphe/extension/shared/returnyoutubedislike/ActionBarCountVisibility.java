/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7436
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.returnyoutubedislike;

/** Independent visibility of the two counts, not the voting buttons. */
final class ActionBarCountVisibility {
    private ActionBarCountVisibility() {}

    static boolean isHidden(boolean isLike, boolean hideLikes, boolean hideDislikes) {
        return isLike ? hideLikes : hideDislikes;
    }

    /**
     * Compact/minimal bar counts sit below the icon and stock shows none there,
     * so hiding restored dislikes hides the compact like count too. Counts
     * beside the icon belong to one/two-row bars, which keep their likes.
     */
    static boolean isCompactCountHidden(boolean hideDislikes, boolean besideIcon) {
        return hideDislikes && !besideIcon;
    }
}
