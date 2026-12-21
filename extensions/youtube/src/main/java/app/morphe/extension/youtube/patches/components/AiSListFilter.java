/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1972
 * https://github.com/MorpheApp/morphe-patches/pull/2763
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import android.net.Uri;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.ByteTrieSearch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.TrieSearch;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.BufferHideStatsTracker;
import app.morphe.extension.shared.patches.components.BufferPhraseFilter;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.LongSetting;
import app.morphe.extension.youtube.patches.utils.requests.AiSListRequester;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings({"unused", "unchecked"})
public final class AiSListFilter extends BufferPhraseFilter {

    /** Shared static reference so the UI can query without holding a filter instance. */
    private static final BufferHideStatsTracker sharedTracker =
            new BufferHideStatsTracker(Settings.AISLIST_HIDES_24H);

    private volatile ByteTrieSearch blocklistSearch;
    private volatile ByteTrieSearch warnlistSearch;
    private volatile String lastBlocklistParsed;
    private volatile String lastWarnlistParsed;

    private final AtomicLong lastRefreshCheckMs = new AtomicLong(0);
    private final AtomicBoolean reparseScheduled = new AtomicBoolean();

    /**
     * @return If the start and end indexes are not surrounded by other handle characters.
     *         YouTube handles can contain letters, numbers, underscores, hyphens, dots, and middle dots.
     */
    private static boolean keywordMatchIsWholeHandle(byte[] text, int keywordStartIndex, int keywordLength) {
        // No need to check before the mathc because handles starts with @ which is always the start.
        final Integer codePointAfter = getUtf8CodePointAt(text, keywordStartIndex + keywordLength);
        if (codePointAfter == null || !isHandleCharacter(codePointAfter)) {
            return true;
        }
        // The handle can also be a whole string of the proto of the element, such as the path /@handle
        // of the channel of a Home video, which the tag of the next field follows. The tag can be a letter
        // or a digit, so the string is found from the length before it. The length of a handle that is not
        // URL encoded is one byte below the ASCII letters, which the search changes to lower case.
        final int stringStart = keywordStartIndex > 0 && text[keywordStartIndex - 1] == '/'
                ? keywordStartIndex - 1
                : keywordStartIndex;
        final int stringLength = keywordStartIndex + keywordLength - stringStart;
        return stringStart > 0 && stringLength < 'A' && text[stringStart - 1] == stringLength;
    }

    /**
     * @return A copy of the bytes with the ASCII upper case letters in lower case.
     *         Handles are matched without case, as YouTube resolves them that way and the list
     *         does not always have the case the channel shows, such as @thecatfamilyworld
     *         for @TheCatFamilyWorld.
     */
    private static byte[] toLowerCaseAscii(byte[] bytes) {
        byte[] lowerCase = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            final byte b = bytes[i];
            lowerCase[i] = b >= 'A' && b <= 'Z'
                    ? (byte) (b + ('a' - 'A'))
                    : b;
        }
        return lowerCase;
    }

    private static boolean isHandleCharacter(int codePoint) {
        // A URL encoded character, such as of a handle that only starts with a handle of the list.
        return codePoint == '%' ||
                Character.isLetter(codePoint) ||
                Character.isDigit(codePoint) ||
                codePoint == '_' ||
                codePoint == '-' ||
                codePoint == '.' ||
                codePoint == '·';
    }


    public AiSListFilter() {
        super();
        reparseIfNeeded();
    }

    @Override
    protected void reparseIfNeeded() {
        // Skip network fetch and buffer parse while every scope toggle is off.
        if (!Settings.HIDE_AISLIST_BLOCKLIST_HOME.get()
                && !Settings.HIDE_AISLIST_BLOCKLIST_SEARCH.get()
                && !Settings.HIDE_AISLIST_WARNLIST_HOME.get()
                && !Settings.HIDE_AISLIST_WARNLIST_SEARCH.get()) {
            return;
        }

        final long now = System.currentTimeMillis();
        final long lastCheck = lastRefreshCheckMs.get();
        if (now - lastCheck > AiSListRequester.REFRESH_CHECK_INTERVAL_MS
                && lastRefreshCheckMs.compareAndSet(lastCheck, now)) {
            Utils.runOnBackgroundThread(AiSListRequester::fetchAndStore);
        }

        AiSListRequester.Lists lists = AiSListRequester.getLists();
        //noinspection StringEquality
        final boolean blocklistChanged = lists.blocklist != lastBlocklistParsed;
        //noinspection StringEquality
        final boolean warnlistChanged = lists.warnlist != lastWarnlistParsed;
        if (!blocklistChanged && !warnlistChanged) {
            return;
        }

        // Parsing the blocklist takes a few hundred milliseconds. The lists in use stay valid
        // until a new version is parsed, so the main thread waits only for the first version.
        if (Utils.isCurrentlyOnMainThread() && lastBlocklistParsed != null && lastWarnlistParsed != null) {
            if (reparseScheduled.compareAndSet(false, true)) {
                Utils.runOnBackgroundThread(() -> {
                    try {
                        reparseIfNeeded();
                    } finally {
                        reparseScheduled.set(false);
                    }
                });
            }
            return;
        }

        if (blocklistChanged) {
            parseBlocklist(lists.blocklist);
        }
        if (warnlistChanged) {
            parseWarnlist(lists.warnlist);
        }
    }

    /** The list a channel is on. */
    public enum ListedIn {
        BLOCKLIST,
        WARNLIST
    }

    /**
     * @return The list the handle is on, or null if it is on neither.
     *         The cached text is scanned directly because the search tries are only
     *         built while a scope toggle is on. Must be called off the main thread.
     */
    @Nullable
    public static ListedIn listContainingHandle(String handle) {
        AiSListRequester.Lists lists = AiSListRequester.getLists();
        if (containsHandle(lists.blocklist, handle)) {
            return ListedIn.BLOCKLIST;
        }
        if (containsHandle(lists.warnlist, handle)) {
            return ListedIn.WARNLIST;
        }
        return null;
    }

    private static boolean containsHandle(String list, String handle) {
        final int handleLength = handle.length();
        final int listLength = list.length();

        int lineStart = 0;
        while (lineStart < listLength) {
            int lineEnd = list.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = listLength;
            }

            int end = lineEnd;
            while (end > lineStart && Character.isWhitespace(list.charAt(end - 1))) {
                end--;
            }

            // Handles are compared without case because YouTube resolves them that way.
            if (end - lineStart == handleLength
                    && list.regionMatches(true, lineStart, handle, 0, handleLength)) {
                return true;
            }

            lineStart = lineEnd + 1;
        }

        return false;
    }

    private synchronized void parseBlocklist(String raw) {
        //noinspection StringEquality
        if (raw == lastBlocklistParsed) return;
        blocklistSearch = parseList(raw, "blocklist");
        lastBlocklistParsed = raw;
    }

    private synchronized void parseWarnlist(String raw) {
        //noinspection StringEquality
        if (raw == lastWarnlistParsed) return;
        warnlistSearch = parseList(raw, "warnlist");
        lastWarnlistParsed = raw;
    }

    @Nullable
    private static ByteTrieSearch parseList(String raw, String tag) {
        if (raw == null || raw.isBlank()) return null;

        ByteTrieSearch search = new ByteTrieSearch();
        int count = 0;
        for (String line : raw.split("\n")) {
            line = line.stripTrailing();
            if (line.isEmpty() || line.charAt(0) == '!') continue;
            // Only @handles are matched. UC channel IDs are dropped because they also
            // appear in unrelated URLs in the buffer (thumbnails, related-video endpoints)
            // and cannot be reliably distinguished without a URL-prefix match.
            if (line.charAt(0) != '@') continue;

            final String handle = line;
            TrieSearch.TriePatternMatchedCallback<byte[]> callback =
                    (textSearched, startIndex, matchLength, callbackParam) -> {
                        // Don't block on partial match so blocklist value of @alex does not filter @alex.notspam
                        if (!keywordMatchIsWholeHandle(textSearched, startIndex, matchLength)) {
                            return false;
                        }
                        ((MutableReference<String>) callbackParam).value = handle;
                        return true;
                    };
            search.addPattern(toLowerCaseAscii(handle.getBytes(StandardCharsets.UTF_8)), callback);

            // The buffer has the characters of a handle that are not ASCII URL encoded, such as
            // %C3%B3 for an o with an accent, but the list has some of them as they are.
            String encodedHandle = Uri.encode(handle, "@");
            if (!encodedHandle.equals(handle) && handle.indexOf('%') < 0) {
                search.addPattern(toLowerCaseAscii(encodedHandle.getBytes(StandardCharsets.US_ASCII)), callback);
            }
            count++;
        }

        final int total = count;
        Logger.printDebug(() -> "AiSList " + tag + ": parsed: " + total
                + " handles: " + search.getEstimatedMemorySize() + " KB");
        return count == 0 ? null : search;
    }

    @Override
    protected boolean isActiveForFeedContext(ContextInterface contextInterface) {
        // Any feed-scope toggle enables the base's guard; matchBuffer performs the per-list check.
        return blocklistActiveForFeedContext(contextInterface) || warnlistActiveForFeedContext(contextInterface);
    }

    private static boolean blocklistActiveForFeedContext(ContextInterface contextInterface) {
        return activeFor(Settings.HIDE_AISLIST_BLOCKLIST_HOME, Settings.HIDE_AISLIST_BLOCKLIST_SEARCH, contextInterface);
    }

    private static boolean warnlistActiveForFeedContext(ContextInterface contextInterface) {
        return activeFor(Settings.HIDE_AISLIST_WARNLIST_HOME, Settings.HIDE_AISLIST_WARNLIST_SEARCH, contextInterface);
    }

    private static boolean activeFor(BooleanSetting homeSetting, BooleanSetting searchSetting,
                                     ContextInterface contextInterface) {
        // Player fullscreen: treat under-video results as home.
        if (PlayerType.getCurrent().isMaximizedOrFullscreen()) {
            return homeSetting.get();
        }
        if (NavigationBar.isSearchBarActive()) {
            return searchSetting.get();
        }
        NavigationBar.NavigationButton nav = NavigationBar.NavigationButton.getSelectedNavigationButton(contextInterface);
        // Unknown tab defaults to home; other tabs (Subscriptions, Library, Notifications) are skipped.
        if (nav == null || nav == NavigationBar.NavigationButton.HOME) return homeSetting.get();
        return false;
    }

    @Override
    @Nullable
    protected String matchBuffer(byte[] buffer, CharSequence path, StringFilterGroup matchedGroup,
                                 ContextInterface contextInterface) {
        ByteTrieSearch bl = blocklistSearch;
        final boolean blActive = bl != null && blocklistActiveForFeedContext(contextInterface);
        ByteTrieSearch wl = warnlistSearch;
        final boolean wlActive = wl != null && warnlistActiveForFeedContext(contextInterface);
        if (!blActive && !wlActive) {
            return null;
        }

        // The handles of the lists are in lower case.
        byte[] lowerCaseBuffer = toLowerCaseAscii(buffer);

        if (blActive) {
            MutableReference<String> ref = new MutableReference<>();
            if (bl.matches(lowerCaseBuffer, ref)) {
                recordHide(matchedGroup, buffer, contextInterface);
                return ref.value;
            }
        }

        if (wlActive) {
            MutableReference<String> ref = new MutableReference<>();
            if (wl.matches(lowerCaseBuffer, ref)) {
                recordHide(matchedGroup, buffer, contextInterface);
                return ref.value;
            }
        }

        return null;
    }

    private void recordHide(StringFilterGroup matchedGroup, byte[] buffer, ContextInterface contextInterface) {
        Source source = detectSource(matchedGroup, contextInterface);
        String videoId = extractVideoIdFromBuffer(buffer);
        // If ID extraction fails the hide still happens; only stats are skipped
        // to avoid double-counting the same card as it re-enters the viewport.
        if (videoId == null) return;

        if (sharedTracker.recordHide(videoId, source, System.currentTimeMillis())) {
            LongSetting counter = allTimeCounterFor(source);
            if (counter != null) counter.save(counter.get() + 1);
        }
    }

    private Source detectSource(StringFilterGroup matchedGroup, ContextInterface contextInterface) {
        // Player fullscreen: treat under-video results as home (mirrors activeFor).
        if (PlayerType.getCurrent().isMaximizedOrFullscreen()) return Source.HOME;
        if (NavigationBar.isSearchBarActive()) return Source.SEARCH;
        NavigationBar.NavigationButton nav = NavigationBar.NavigationButton.getSelectedNavigationButton(contextInterface);
        return nav == NavigationBar.NavigationButton.SUBSCRIPTIONS ? Source.SUBSCRIPTIONS : Source.HOME;
    }

    @Nullable
    private static LongSetting allTimeCounterFor(Source source) {
        return switch (source) {
            case HOME -> Settings.AISLIST_HIDE_COUNT_HOME;
            case SEARCH -> Settings.AISLIST_HIDE_COUNT_SEARCH;
            // Subscription feed and comments are not filtered by AiSList, so no counter exists.
            case SUBSCRIPTIONS, COMMENTS -> null;
        };
    }

    /** Returns the total 24h hide count across all sources. */
    public static int hidesInLast24Hours() {
        return sharedTracker.totalSize(System.currentTimeMillis());
    }

    /** Returns the 24h hide count for a given source. */
    public static int hidesInLast24Hours(Source source) {
        return sharedTracker.sourceSize(source, System.currentTimeMillis());
    }

    /** Clears the 24h tracker. Called from the reset dialogs. */
    public static void resetHidesTracker() {
        sharedTracker.reset();
    }

    @Override
    protected void onHideConfirmed(String matched) {
        // Stats already recorded inside matchBuffer where the buffer and matched group are available.
    }
}
