/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.youtube.patches;

final class FeedMenuStatus {
    private FeedMenuStatus() {}

    static boolean isLoading(String id, String label, String placeholder) {
        if (!id.startsWith("native:")) return false;
        // Some popup menus supply only the text, others provide the offline enum.
        if (id.equals("native:OFFLINE_PLACEHOLDER") || id.equals("native:OFFLINE_LOADING")) return true;
        String text = label.trim();
        return text.equals(placeholder)
                || text.equalsIgnoreCase("Loading downloads state…")
                || text.equalsIgnoreCase("Loading downloads state...");
    }
}
