/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7442
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.IllformedLocaleException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.PostIds;
import app.morphe.extension.shared.Logger;
import kotlin.jvm.functions.Function0;

public final class AutoTranslatePatch {
    private AutoTranslatePatch() {
    }

    public interface Item {
        String patch_getTranslationId();
    }

    public interface LegacyBar {
        Enum<?> patch_getTranslationState();
    }

    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    public static String translationHeader(String header) {
        try {
            // Reddit applies this header to the entire response, including both posts and comments.
            if (!Settings.TRANSLATION_LANGUAGE.isAvailable()) return header;
            return targetHeader(header, Settings.TRANSLATION_LANGUAGE.get());
        } catch (Exception ex) {
            Logger.printException(() -> "translationHeader failure", ex);
            return header;
        }
    }

    static String targetHeader(String header, String language) {
        if (language.isEmpty() || !("enabled".equals(header) || "enabled, initiated".equals(header))) {
            return header;
        }
        try {
            Locale locale = new Locale.Builder().setLanguageTag(language.trim()).build();
            if (!locale.getLanguage().isEmpty()) return "enabled, seo, " + locale.toLanguageTag();
        } catch (IllformedLocaleException ex) {
            Logger.printDebug(() -> "Invalid translation language");
        }
        return header;
    }

    @Nullable
    public static Function0<?> post(@Nullable Object model, @Nullable Enum<?> state, @Nullable Function0<?> click) {
        return bind(model, state == null ? null : state.name(), click, true, false);
    }

    @Nullable
    public static Function0<?> detail(@Nullable Object model, @Nullable Enum<?> state, @Nullable Function0<?> click) {
        return bind(model, state == null ? null : state.name(), click, true, true);
    }

    private record Credit(@Nullable String id, boolean detail) {}

    // A credit bar can show a static indicator. Remember only the id here, and
    // wait for the actual Translate button before scheduling any work.
    public static void rememberCreditBarId(@Nullable String id, @Nullable Function0<?> click) {
        if (click != null && Settings.AUTO_TRANSLATE_POSTS.get()) Queue.creditBarIds.put(click, new Credit(id, false));
    }

    public static void rememberDetailId(@Nullable String id, @Nullable Function0<?> click) {
        if (click != null && Settings.AUTO_TRANSLATE_POSTS.get()) Queue.creditBarIds.put(click, new Credit(id, true));
    }

    @Nullable
    public static Function0<?> creditBar(boolean showOriginal, @Nullable Function0<?> click) {
        return bind(null, showOriginal ? "ClickableRevert" : "ClickableTranslate", click, true, false);
    }

    @Nullable
    public static Function0<?> comment(@Nullable Object model, @Nullable Enum<?> state, @Nullable Function0<?> click) {
        return bind(model, state == null ? null : state.name(), click, false, false);
    }

    // Compose may pass the previous handler back when restarting a group.
    @Nullable
    private static Function0<?> bind(@Nullable Object model, @Nullable String state, @Nullable Function0<?> click, boolean post, boolean detail) {
        try {
            if (click == null || state == null) return click;
            if (click instanceof Action action) {
                if (model == click) model = action.original;
                click = action.original;
            }
            if (!(post ? Settings.AUTO_TRANSLATE_POSTS.get() : Settings.AUTO_TRANSLATE_COMMENTS.get())) return click;
            String id;
            if (model instanceof Item item) id = item.patch_getTranslationId();
            else if (model == null && post) {
                Credit credit = Queue.creditBarIds.get(click);
                if (credit == null) return click;
                id = credit.id;
                detail = credit.detail;
            } else return click;
            if (id == null || id.isEmpty()) return click;
            String key = post ? PostIds.withPrefix(id) : id;
            final boolean translate = "ClickableTranslate".equals(state);
            final boolean revert = "ClickableRevert".equals(state);
            if (!translate) Queue.requests.cancel(key, detail);
            if (!translate && !revert) return click;

            // Compose checks the handler by identity. Neither side of this cache should retain a screen.
            WeakReference<Action> ref = Queue.handlers.get(click);
            Action action = ref == null ? null : ref.get();
            if (action == null || action.original != click || action.revert != revert
                    || action.post != post || action.detail != detail || !action.key.equals(key)) {
                action = new Action(key, click, post, revert, detail);
                Queue.handlers.put(click, new WeakReference<>(action));
            }
            if (translate) Queue.schedule(action);
            return action;
        } catch (Exception ex) {
            Logger.printException(() -> "bind translation failure", ex);
            return click;
        }
    }

    static final class Action implements Function0<Object> {
        final String key;
        final Function0<?> original;
        final boolean post;
        final boolean revert;
        final boolean detail;

        Action(String key, Function0<?> original, boolean post, boolean revert) {
            this(key, original, post, revert, false);
        }

        Action(String key, Function0<?> original, boolean post, boolean revert, boolean detail) {
            this.detail = detail;
            this.key = key;
            this.original = original;
            this.post = post;
            this.revert = revert;
        }

        @Override
        public Object invoke() {
            Queue.requests.manual(key, revert, SystemClock.uptimeMillis());
            return original.invoke();
        }
    }

    static final class Queue {
        private static final long SPACING_MS = 100;
        static final Map<Function0<?>, Credit> creditBarIds = new WeakHashMap<>();
        static final Map<Function0<?>, WeakReference<Action>> handlers = new WeakHashMap<>();
        static final Requests requests = new Requests();
        private static final Handler main = new Handler(Looper.getMainLooper());
        static boolean scheduled;

        static void schedule(Action action) {
            scheduleRetry(requests.enqueue(action, SystemClock.uptimeMillis()));
            start();
        }

        private static void scheduleRetry(@Nullable Attempt attempt) {
            if (attempt == null) return;
            var activity = new WeakReference<>(RedditActivityHook.getFrontActivity());
            main.postAtTime(() -> {
                if (canRetry(activity.get(), RedditActivityHook.getFrontActivity())) {
                    requests.retry(attempt);
                    start();
                }
            }, attempt.until);
        }

        static boolean canRetry(@Nullable Activity expected, @Nullable Activity front) {
            return expected != null && expected == front && expected.hasWindowFocus();
        }

        private static void start() {
            if (!scheduled && !requests.pending.isEmpty()) {
                scheduled = true;
                main.post(Queue::dispatch);
            }
        }

        static void dispatch() {
            if (requests.pending.isEmpty()) {
                scheduled = false;
                return;
            }
            scheduleRetry(requests.dispatch(SystemClock.uptimeMillis()));
            main.postDelayed(Queue::dispatch, SPACING_MS);
        }
    }

    // A retry must not keep a screen alive or reuse a handler after Show original.
    static final class Attempt {
        final String key;
        final long until;
        final boolean detail;
        final boolean automatic;
        boolean retried;
        boolean failed;
        @Nullable WeakReference<Action> retry;

        Attempt(String key, long until, boolean detail, boolean automatic) {
            this.key = key;
            this.until = until;
            this.detail = detail;
            this.automatic = automatic;
        }

        @Nullable
        Attempt defer(Action action) {
            if (!automatic || retried || detail != action.detail) return null;
            final boolean first = retry == null;
            if (first || retry.get() != action) retry = new WeakReference<>(action);
            return first ? this : null;
        }
    }

    static final class Requests {
        static final long RETRY_MS = 5000;
        static final int MAX_ITEMS = 2048;
        static final int MAX_PENDING = 10;
        @Nullable private String openPost;
        // A flurry of newer buttons means an old retry is unlikely to still be on screen.
        private final Map<String, Boolean> latestButtons = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > MAX_PENDING;
            }
        };
        private final Map<String, Attempt> recent = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Attempt> eldest) {
                return size() > MAX_ITEMS;
            }
        };
        // Rebinding an existing item refreshes its position for eviction while scrolling.
        final Map<String, Action> pending = new LinkedHashMap<>(16, 0.75f, true);

        @Nullable
        Attempt enqueue(Action action, long now) {
            String key = action.key;
            if (action.detail) open(key);
            else latestButtons.put(key, true);
            Attempt last = recent.get(key);
            if (last != null && now < last.until) {
                // Only a new detail screen or a replacement for a failed handler can bypass the cooldown.
                final boolean opened = action.detail && last.automatic && !last.detail;
                final boolean replaced = last.failed && last.detail == action.detail
                        && last.retry != null && last.retry.get() != action;
                if (!opened && !replaced) return last.defer(action);
            }
            Action queued = pending.get(key);
            if (queued != null && queued.detail && !action.detail) return null;
            if (queued == null || queued.detail != action.detail) recent.remove(key);
            put(action);
            return null;
        }

        private void open(String key) {
            if (key.equals(openPost)) return;
            if (openPost != null) {
                Action old = pending.get(openPost);
                if (old != null && old.detail) pending.remove(openPost);
                Attempt last = recent.get(openPost);
                if (last != null && last.detail) recent.remove(openPost);
            }
            openPost = key;
        }

        private void put(Action action) {
            pending.put(action.key, action);
            if (pending.size() > MAX_PENDING) pending.remove(next(false));
        }

        // Keep an opened post ahead of the backlog of feed items and replies.
        private String next(boolean detail) {
            for (Action action : pending.values()) {
                if (action.detail == detail) return action.key;
            }
            return pending.keySet().iterator().next();
        }

        void retry(Attempt attempt) {
            String key = attempt.key;
            if (recent.get(key) != attempt || attempt.retried || attempt.retry == null) return;
            if (attempt.detail ? !key.equals(openPost) : !latestButtons.containsKey(key)) return;
            Action action = attempt.retry.get();
            if (action == null) return;
            attempt.retried = true;
            put(action);
        }

        @Nullable
        Attempt dispatch(long now) {
            String key = next(true);
            Action action = pending.remove(key);
            Attempt last = recent.get(key);
            Attempt attempt = new Attempt(key, now + RETRY_MS, action.detail, true);
            attempt.retried = last != null && last.retried;
            try {
                if (action.post ? Settings.AUTO_TRANSLATE_POSTS.get() : Settings.AUTO_TRANSLATE_COMMENTS.get()) {
                    recent.put(key, attempt);
                    action.original.invoke();
                }
            } catch (Exception ex) {
                attempt.failed = true;
                Logger.printException(() -> "auto-translate failure", ex);
                return attempt.defer(action);
            }
            return null;
        }

        void cancel(String key, boolean detail) {
            if (detail) open(key);
            Attempt last = recent.get(key);
            Action queued = pending.get(key);
            if (!detail && (queued != null ? queued.detail : last != null && last.detail)) return;
            pending.remove(key);
            if (last != null && last.until != Long.MAX_VALUE) recent.remove(key);
        }

        void manual(String key, boolean revert, long now) {
            pending.remove(key);
            recent.put(key, new Attempt(key, revert ? Long.MAX_VALUE : now + RETRY_MS, false, false));
        }
    }
}
