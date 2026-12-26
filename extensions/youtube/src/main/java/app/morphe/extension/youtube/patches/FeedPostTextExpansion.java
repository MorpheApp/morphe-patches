/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewConfiguration;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.LithoRelayoutPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;

/** Inline state for the text of community posts in a feed shelf. */
public final class FeedPostTextExpansion {
    private FeedPostTextExpansion() {}

    private static final Map<String, Boolean> EXPANDED = Collections.synchronizedMap(
            new LinkedHashMap<String, Boolean>(256, .75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> entry) {
                    return size() > 1024;
                }
            });

    private static final Map<String, String> ORIGINALS = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(256, .75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, String> entry) {
                    return size() > 1024;
                }
            });

    private static final Map<String, Integer> LIMITS = Collections.synchronizedMap(
            new LinkedHashMap<String, Integer>(256, .75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Integer> entry) {
                    return size() > 1024;
                }
            });
    private static final Map<String, Boolean> PREFIXES = Collections.synchronizedMap(
            new LinkedHashMap<String, Boolean>(256, .75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> entry) {
                    return size() > 2048;
                }
            });
    private static final Map<byte[], Boolean> SCOPES = Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final String FEED_MARKER = "morphe_feed_post_text";

    private static boolean shelf(ProtoNode model) {
        for (ProtoNode frame : ProtoNode.findMessages(model.children, 4, 1, 17)) {
            ProtoNode id = ProtoNode.field(ProtoNode.message(frame.children, 169495254, 48687626), 2);
            if (id != null && "FEcommunity_page".equals(id.decodeText())) return true;
        }
        return false;
    }

    private static String normalize(CharSequence text) {
        return text.toString().replaceAll("\\s+", " ").trim();
    }

    /** Apply the full text when the shelf is configured to show it or the user expanded it. */
    static byte[] prepare(byte[] bytes, boolean alwaysFull) throws IOException {
        if (!new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1).contains("Read more")) return bytes;
        List<ProtoNode> root = ProtoNode.parse(bytes);
        if (root == null) return bytes;
        boolean changed = false;
        for (ProtoNode model : ProtoNode.findMessages(root, 263835042)) {
            if (!shelf(model)) continue;
            for (ProtoNode text : ProtoNode.findMessages(model.children, 4, 1, 2, 3)) {
                ProtoNode label = ProtoNode.field(text.children, 1);
                ProtoNode full = ProtoNode.field(ProtoNode.message(text.children, 7), 1);
                if (label == null || full == null || label.decodeText() == null
                        || !label.decodeText().contains("Read more") || full.decodeText() == null) continue;
                String value = full.decodeText().trim();
                // Short posts already fit the shelf's normal text area.
                if (value.length() <= 80) continue;
                String key = normalize(value);
                ProtoNode limit = ProtoNode.field(ProtoNode.message(text.children, 10), 2);
                int lines = limit != null && limit.getVarint() != null
                        ? Math.max(1, Math.min(10, limit.getVarint().intValue())) : 3;
                synchronized (EXPANDED) {
                    PREFIXES.put(key.substring(0, Math.min(8, key.length())), true);
                    ORIGINALS.put(key, value);
                    LIMITS.putIfAbsent(key, lines);
                    EXPANDED.putIfAbsent(key, false);
                    if (!alwaysFull) continue;
                }
                if (limit != null && limit.getVarint() != null) limit.setVarint(1000);
                ProtoNode flag = ProtoNode.field(text.children, 11);
                if (flag != null && flag.getVarint() != null) flag.setVarint(0);
                label.setText("");
                changed = true;
            }
        }
        if (!changed) return bytes;
        return ProtoNode.concat(ProtoNode.write(root), ProtoNode.encodeString(500000000, FEED_MARKER));
    }

    private static boolean feedHost(View host) {
        View root = RenderNextElementsPatch.getRootView(host);
        byte[] element = RenderNextElementsPatch.getRootViewElement(root);
        if (element != null) {
            Boolean cached = SCOPES.get(element);
            if (cached != null) return cached;
            boolean feed = false;
            String bytes = new String(element, java.nio.charset.StandardCharsets.ISO_8859_1);
            if (bytes.contains(FEED_MARKER)) feed = true;
            else if (bytes.contains("FEcommunity_page")) {
                List<ProtoNode> nodes = ProtoNode.parse(element);
                if (nodes != null) for (ProtoNode model : ProtoNode.findMessages(nodes, 263835042)) {
                    if (shelf(model)) { feed = true; break; }
                }
            }
            SCOPES.put(element, feed);
            if (feed) return true;
        }
        // Litho hosts have no RenderNext element. A shelf is inside a
        // horizontally scrolling container; the community list is vertical.
        for (View view = host; view != null; ) {
            if (view.canScrollHorizontally(-1) || view.canScrollHorizontally(1)) return true;
            ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private static String match(CharSequence shown) {
        if (shown == null || shown.length() < 20 || EXPANDED.isEmpty()) return null;
        String raw = shown.toString().trim();
        if (raw.length() < 8 || !PREFIXES.containsKey(raw.substring(0, 8))) return null;
        String text = normalize(raw);
        int more = text.toLowerCase(java.util.Locale.ROOT).indexOf("read more");
        if (more >= 0) text = text.substring(0, more).trim();
        while (text.endsWith(".") || text.endsWith("&")) text = text.substring(0, text.length() - 1).trim();
        if (text.length() < 20) return null;
        synchronized (EXPANDED) {
            if (EXPANDED.containsKey(text)) return text;
            String result = null;
            for (String key : EXPANDED.keySet()) {
                if (key.startsWith(text) && (result == null || key.length() < result.length())) result = key;
            }
            return result;
        }
    }

    private static volatile boolean hasExpanded;
    private static WeakReference<ViewGroup> active = new WeakReference<>(null);
    private static String activeText;
    private static float downX, downY;
    private static boolean moved, held;
    private static Runnable longPress;

    public static boolean onTouch(ViewGroup host, MotionEvent event) {
        int action = event.getActionMasked();
        if (!Settings.EXPAND_FEED_POST_TEXT.get() || Settings.SHOW_FULL_FEED_POST_TEXT.get()) return false;
        if (action == MotionEvent.ACTION_DOWN) {
            ViewGroup old = active.get();
            if (old != null && longPress != null) old.removeCallbacks(longPress);
            active.clear();
            activeText = null;
            int[] location = new int[2];
            host.getLocationOnScreen(location);
            float x = event.getRawX() - location[0], y = event.getRawY() - location[1];
            for (ElementHostsPatch.DrawnText drawn : ElementHostsPatch.getDrawnTexts(host)) {
                Rect bounds = drawn.bounds();
                if (!bounds.contains((int)x, (int)y)) continue;
                String key = match(drawn.text());
                if (key == null || !feedHost(host)) continue;
                active = new WeakReference<>(host);
                activeText = key;
                downX = event.getRawX(); downY = event.getRawY();
                moved = false; held = false;
                longPress = () -> {
                    if (active.get() != host || moved || activeText == null) return;
                    held = true;
                    String original = ORIGINALS.getOrDefault(key, key);
                    if (Settings.COPY_POST_TEXT.get()) Utils.setClipboard(original);
                    else CopyTextPatch.showSelectTextDialog(host.getContext(), original);
                };
                host.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                return true;
            }
            return false;
        }
        if (active.get() != host || activeText == null) return false;
        if (action == MotionEvent.ACTION_MOVE) {
            float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
            int slop = ViewConfiguration.get(host.getContext()).getScaledTouchSlop();
            if (dx * dx + dy * dy > slop * slop) {
                moved = true;
                if (longPress != null) host.removeCallbacks(longPress);
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (longPress != null) host.removeCallbacks(longPress);
            String key = activeText;
            active.clear();
            activeText = null;
            if (action == MotionEvent.ACTION_UP && !moved && !held) {
                synchronized (EXPANDED) {
                    EXPANDED.put(key, !Boolean.TRUE.equals(EXPANDED.get(key)));
                    hasExpanded = EXPANDED.containsValue(true);
                }
                refresh(host, key);
            }
        }
        return true;
    }

    /** Called when Litho measures text. The same limit is used for the text and its parent. */
    public static int measureLines(CharSequence text, int lines) {
        if (!hasExpanded) return lines;
        String key = match(text);
        if (key == null || !Boolean.TRUE.equals(EXPANDED.get(key))) return lines;
        return 1000;
    }

    public interface MountedHost {
        List<Object> patch_getFeedContents();
    }

    public interface DrawableLayout {
        android.text.Layout patch_getFeedLayout();
        void patch_setFeedLayout(android.text.Layout layout);
    }

    private record OriginalDrawable(android.text.Layout layout, Rect bounds) {}
    private static final Map<android.graphics.drawable.Drawable, OriginalDrawable> SAVED =
            Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static void onTextMounted(android.graphics.drawable.Drawable drawable, CharSequence text) {
        // A mounted drawable can be reused for another post.
        SAVED.remove(drawable);
        if (!hasExpanded) return;
        String key = match(text);
        if (key == null || !Boolean.TRUE.equals(EXPANDED.get(key))) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            if (drawable.getCallback() instanceof ViewGroup host && host.isShown() && feedHost(host)) {
                updateDrawables(host, key);
            }
        });
    }

    private static int updateDrawables(ViewGroup host, String key) {
        int updated = 0;
        if (host instanceof MountedHost mounted) {
            for (Object item : mounted.patch_getFeedContents()) {
                if (item instanceof ViewGroup child && child != host) {
                    updated += updateDrawables(child, key);
                }
                if (!(item instanceof android.graphics.drawable.Drawable drawable)
                        || !(item instanceof DrawableLayout target)) continue;
                android.text.Layout current = target.patch_getFeedLayout();
                if (current == null || !key.equals(match(current.getText()))) continue;
                OriginalDrawable original = SAVED.get(drawable);
                if (!Boolean.TRUE.equals(EXPANDED.get(key))) {
                    if (original != null) {
                        target.patch_setFeedLayout(original.layout());
                        drawable.setBounds(original.bounds());
                        drawable.invalidateSelf();
                        SAVED.remove(drawable);
                        updated++;
                    }
                    continue;
                }
                if (original == null) {
                    original = new OriginalDrawable(current, new Rect(drawable.getBounds()));
                    SAVED.put(drawable, original);
                }
                CharSequence full = original.layout().getText();
                if (full.length() < ORIGINALS.getOrDefault(key, key).length()) full = ORIGINALS.getOrDefault(key, key);
                android.text.Layout base = original.layout();
                android.text.Layout expanded = android.text.StaticLayout.Builder.obtain(
                        full, 0, full.length(), base.getPaint(), Math.max(1, base.getWidth()))
                        .setAlignment(base.getAlignment())
                        .setLineSpacing(base.getSpacingAdd(), base.getSpacingMultiplier())
                        .setIncludePad(base.getTopPadding() != 0 || base.getBottomPadding() != 0)
                        .setMaxLines(1000)
                        .build();
                target.patch_setFeedLayout(expanded);
                Rect bounds = new Rect(original.bounds());
                bounds.bottom = bounds.top + expanded.getHeight();
                drawable.setBounds(bounds);
                drawable.invalidateSelf();
                updated++;
            }
        }
        for (int i = 0; i < host.getChildCount(); i++) {
            View child = host.getChildAt(i);
            if (child instanceof ViewGroup group && !(host instanceof MountedHost)) {
                updated += updateDrawables(group, key);
            }
        }
        return updated;
    }

    private static void refresh(View start, String key) {
        if (start instanceof ViewGroup host) updateDrawables(host, key);
        for (View view = start; view != null; ) {
            if (view instanceof LithoRelayoutPatch.LithoViewInterface litho) {
                litho.patch_forceRelayout();
                var tree = litho.patch_getComponentTree();
                if (tree != null) tree.patch_forceLayoutAsync();
            }
            ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
    }

}
