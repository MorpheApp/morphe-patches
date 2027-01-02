/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7442
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.PostIds;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import kotlin.jvm.functions.Function0;

/**
 * Clicks the Translate buttons of Reddit when they are drawn. Everything here runs on the main thread.
 */
@SuppressWarnings("unused")
public final class AutoTranslatePatch {

    /**
     * App models and click handlers that have the id of a post or comment.
     */
    public interface Item {
        // Methods are added during patching.
        @Nullable
        String patch_getTranslationId();
    }

    /**
     * Post models with a credit bar that has no Translate button of its own.
     */
    public interface LegacyCreditBar {
        // Methods are added during patching.
        Enum<?> patch_getTranslationState();
    }

    // Names of the app enum values.
    private static final String STATE_TRANSLATE = "ClickableTranslate";
    private static final String STATE_SHOW_ORIGINAL = "ClickableRevert";
    private static final String STATE_TRANSLATED = "Translated";

    private static final long CLICK_INTERVAL_MILLISECONDS = 100;

    private static final Queue queue = new Queue();
    private static boolean queueRunning;

    private AutoTranslatePatch() {
    }

    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static boolean isEnabled(boolean post) {
        return (post ? Settings.AUTO_TRANSLATE_POSTS : Settings.AUTO_TRANSLATE_COMMENTS).get();
    }

    /**
     * Injection point.
     */
    public static String translationHeader(String header) {
        try {
            // The header applies to the whole response, which can have both posts and comments.
            if (Settings.TRANSLATION_LANGUAGE.isAvailable()) {
                return withLanguage(header, Settings.TRANSLATION_LANGUAGE.get());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "translationHeader failure", ex);
        }
        return header;
    }

    /**
     * @return The header to translate to a language, or the same header if translation is turned off in Reddit,
     *         a language is already set, or the language is empty or not valid.
     */
    static String withLanguage(String header, String language) {
        if (!header.equals("enabled") && !header.equals("enabled, initiated")) return header;

        String languageTag = Locale.forLanguageTag(language).toLanguageTag();
        return languageTag.equals("und") ? header : "enabled, seo, " + languageTag;
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Function0<?> post(Enum<?> state, @Nullable Function0<?> click) {
        return bind(click, state.name(), click, true, false);
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Function0<?> postDetail(Item post, Enum<?> state, @Nullable Function0<?> click) {
        return bind(post, state.name(), click, true, true);
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Function0<?> comment(Enum<?> state, @Nullable Function0<?> click) {
        return bind(click, state.name(), click, false, false);
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Function0<?> legacyCreditBar(LegacyCreditBar post, @Nullable Function0<?> click) {
        return bind(click, post.patch_getTranslationState().name(), click, true, false);
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Function0<?> feedCreditBarClick(Item post, @Nullable Function0<?> click) {
        return creditBarClick(post, click, false);
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Function0<?> detailCreditBarClick(Item post, @Nullable Function0<?> click) {
        return creditBarClick(post, click, true);
    }

    /**
     * Adds the id of the post to the click handler, and leaves the rest to {@link #creditBarButton},
     * because a credit bar can also show a static indicator that has no button.
     */
    @Nullable
    private static Function0<?> creditBarClick(Item post, @Nullable Function0<?> click, boolean detail) {
        try {
            if (click == null || !isEnabled(true)) return click;

            String id = post.patch_getTranslationId();
            if (id != null && !id.isEmpty()) {
                return new Click(PostIds.withPrefix(id), click, true, detail, false);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "creditBarClick failure", ex);
        }
        return click;
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Function0<?> creditBarButton(boolean showOriginal, @Nullable Function0<?> click) {
        return bind(click, showOriginal ? STATE_SHOW_ORIGINAL : STATE_TRANSLATE, click, true, false);
    }

    /**
     * Queues the click of a Translate button.
     *
     * @param item Has the id of the post or comment, unless the click handler is already a {@link Click}.
     * @return The click handler for the button to use.
     */
    @Nullable
    private static Function0<?> bind(@Nullable Object item, String state, @Nullable Function0<?> click,
                                     boolean post, boolean detail) {
        try {
            String id = null;
            if (click instanceof Click bound) {
                // Set for the credit bar, or Compose is drawing only the button again.
                click = bound.original;
                id = bound.id;
                detail = bound.detail;
            }
            if (click == null || !isEnabled(post)) return click;

            if (id == null && item instanceof Item model) {
                id = model.patch_getTranslationId();
                if (id != null && !id.isEmpty() && post) id = PostIds.withPrefix(id);
            }
            if (id == null || id.isEmpty()) return click;

            final boolean showOriginal = state.equals(STATE_SHOW_ORIGINAL);
            Click bound = new Click(id, click, post, detail, showOriginal);
            if (state.equals(STATE_TRANSLATE)) {
                queue.add(bound);
                if (!queueRunning && !queue.isEmpty()) {
                    queueRunning = true;
                    Utils.runOnMainThread(AutoTranslatePatch::clickNext);
                }
                return bound;
            }

            queue.remove(bound, showOriginal || state.equals(STATE_TRANSLATED));
            return showOriginal ? bound : click;
        } catch (Exception ex) {
            Logger.printException(() -> "bind failure", ex);
            return click;
        }
    }

    private static void clickNext() {
        if (queue.isEmpty()) {
            queueRunning = false;
            return;
        }

        try {
            Click next = queue.next(SystemClock.uptimeMillis());
            if (next != null && isEnabled(next.post)) next.original.invoke();
        } catch (Exception ex) {
            Logger.printException(() -> "clickNext failure", ex);
        }
        Utils.runOnMainThreadDelayed(AutoTranslatePatch::clickNext, CLICK_INTERVAL_MILLISECONDS);
    }

    /**
     * Click handler of a Translate or Show original button, which remembers what the user picked.
     *
     * @param detail If the button is of the opened post, and not of the post in a feed.
     */
    record Click(String id, Function0<?> original, boolean post, boolean detail, boolean showOriginal)
            implements Function0<Object> {

        /**
         * A feed and the opened post are translated separately.
         */
        String key() {
            return detail ? detailKey(id) : id;
        }

        static String detailKey(String id) {
            return id + "_detail";
        }

        @Override
        public Object invoke() {
            queue.clickedByUser(this, SystemClock.uptimeMillis());
            return original.invoke();
        }
    }

    /**
     * The Translate buttons to click, and what was already clicked.
     */
    static final class Queue {
        /**
         * With fast scrolling only the newest buttons are still on screen.
         */
        static final int MAX_WAITING = 10;
        static final int MAX_ATTEMPTS = 2;
        static final long RETRY_MILLISECONDS = 5000;
        private static final int MAX_REMEMBERED = 2048;

        private record Attempts(int count, long retryTime) {
        }

        private final Map<String, Click> waiting = new LinkedHashMap<>();
        private final Map<String, Attempts> attempts = Utils.createSizeRestrictedMap(MAX_REMEMBERED);
        private final Set<String> keepOriginal
                = Collections.newSetFromMap(Utils.createSizeRestrictedMap(MAX_REMEMBERED));

        boolean isEmpty() {
            return waiting.isEmpty();
        }

        void add(Click click) {
            String key = click.key();
            Attempts previous = attempts.get(key);
            if (keepOriginal.contains(click.id)
                    || (previous != null && previous.count >= MAX_ATTEMPTS)
                    || (!click.detail && waiting.containsKey(Click.detailKey(click.id)))) {
                return;
            }

            // Replaces the button in the feed if the post was opened, and moves a button drawn again to the end.
            waiting.remove(click.id);
            waiting.remove(key);
            waiting.put(key, click);

            if (waiting.size() > MAX_WAITING) {
                Iterator<Click> oldest = waiting.values().iterator();
                while (oldest.hasNext()) {
                    if (!oldest.next().detail) {
                        oldest.remove();
                        break;
                    }
                }
            }
        }

        /**
         * @param translated If the item is translated. Otherwise the button is only hidden, which Reddit
         *                   also does if the translation failed, so the attempts still count.
         */
        void remove(Click click, boolean translated) {
            waiting.remove(click.key());
            if (translated) attempts.remove(click.key());
        }

        void clickedByUser(Click click, long now) {
            waiting.remove(click.id);
            waiting.remove(Click.detailKey(click.id));
            if (click.showOriginal) {
                keepOriginal.add(click.id);
            } else {
                keepOriginal.remove(click.id);
                addAttempt(click, now);
            }
        }

        /**
         * @return The button to click now. The opened post is first, then the oldest button.
         */
        @Nullable
        Click next(long now) {
            Click next = null;
            for (Click click : waiting.values()) {
                Attempts previous = attempts.get(click.key());
                if (previous != null && now < previous.retryTime) continue;

                if (click.detail) {
                    next = click;
                    break;
                }
                if (next == null) next = click;
            }

            if (next != null) {
                waiting.remove(next.key());
                addAttempt(next, now);
            }
            return next;
        }

        private void addAttempt(Click click, long now) {
            Attempts previous = attempts.get(click.key());
            final int count = previous == null ? 1 : previous.count + 1;
            attempts.put(click.key(), new Attempts(count, now + RETRY_MILLISECONDS));
        }
    }
}
