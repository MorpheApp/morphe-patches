/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.COUNT_POSITION;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.COMPACT_BELL;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.SHOW_SUBSCRIBERS;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.SUBSCRIBERS_SUFFIX;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.SINGLE_ROW;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.SINGLE_ROW_COMPACT;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.SUBSCRIBE_SHAPE;

import android.graphics.Paint;
import android.graphics.Rect;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.LineHeightSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.LithoHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;
import app.morphe.extension.youtube.patches.ghostplay.GhostChannelSearchApi;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;

/** The name span reserves room beneath the centered native Subscribe button or notification bell. */
final class ChannelSubscriberCount implements LineHeightSpan {
    private static final Pattern SHORT_COUNT = Pattern.compile("\\p{Nd}+[.,\\p{Nd}\\h]*\\p{L}{0,3}");
    private static final int ROW_HEIGHT = Dim.dp(68);
    private static final int END_INSET = Dim.dp(16);
    private static final int COUNT_HEIGHT = Dim.dp(14);
    private static final int CACHE_SIZE = 64;

    // Main thread only. Overlay views reference their host, so the values must be weak too.
    private static final Map<ViewGroup, WeakReference<TextView>> overlays = new WeakHashMap<>();
    private static final Map<String, String> counts = Utils.createSizeRestrictedMap(CACHE_SIZE, true);
    private static final Map<String, List<WeakReference<ViewGroup>>> pending = new HashMap<>();

    private final String channelId;

    private ChannelSubscriberCount(String channelId) {
        this.channelId = channelId;
    }

    static CharSequence markName(CharSequence text) {
        String name = VideoInformation.getChannelName();
        String id = VideoInformation.getChannelId();
        // The verification badge can be an inline attachment after the name.
        if (name.isEmpty() || !text.toString().replace("\uFFFC", "").trim().equals(name)
                || !id.startsWith("UC") || id.length() != 24) {
            return text;
        }
        SpannableString marked = new SpannableString(text);
        for (var old : marked.getSpans(0, marked.length(), ChannelSubscriberCount.class)) {
            marked.removeSpan(old);
        }
        marked.setSpan(new ChannelSubscriberCount(id), 0, marked.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return marked;
    }

    @Override
    public void chooseHeight(CharSequence text, int start, int end, int spanstartv, int lineHeight,
                             Paint.FontMetricsInt metrics) {
        final int extra = ROW_HEIGHT - (metrics.descent - metrics.ascent);
        if (extra <= 0) return;
        metrics.ascent -= extra / 2;
        metrics.descent += extra - extra / 2;
        metrics.top = Math.min(metrics.top, metrics.ascent);
        metrics.bottom = Math.max(metrics.bottom, metrics.descent);
    }

    private record RaisedControl(WeakReference<View> control, float translationX, float translationY) {}

    private static final Map<ViewGroup, RaisedControl> raisedControls = new WeakHashMap<>();
    private static final Map<ViewGroup, WeakReference<View>> clippedHeaders = new WeakHashMap<>();
    private static final Map<ViewGroup, WeakReference<TextView>> nameLabels = new WeakHashMap<>();

    private static final Map<ViewGroup, Boolean> pendingRows = new WeakHashMap<>();
    private static final Pattern ENGLISH_HEADER = Pattern.compile("(.+?)\\s+([0-9][0-9.,]*[KMB]?) subscribers?");

    static void onLayout(ViewGroup host) {
        // ComponentHost.onLayout runs before Litho finishes mounting the child views
        // and their text drawables. Inspect the current children after that traversal.
        if (LithoHostsPatch.isLithoHost(host) && host.getWidth() >= Dim.dp(200)
                && host.getHeight() >= Dim.dp(44) && host.getHeight() <= ROW_HEIGHT * 2) {
            if (pendingRows.put(host, true) == null) {
                host.post(() -> {
                    pendingRows.remove(host);
                    if (!host.isAttachedToWindow()) return;
                    try {
                        updateRow(host);
                        // A component can mount its accessibility text after the first
                        // posted layout. Retry once, only for a plausible channel row.
                        if (!overlays.containsKey(host) && hasChannelHeader(host)) {
                            host.postDelayed(() -> {
                                if (!host.isAttachedToWindow() || overlays.containsKey(host)) return;
                                try {
                                    updateRow(host);
                                } catch (Exception ex) {
                                    Logger.printException(() -> "Deferred portrait channel layout failure", ex);
                                }
                            }, 150);
                        }
                    } catch (Exception ex) {
                        Logger.printException(() -> "Portrait channel layout failure", ex);
                    }
                });
            }
            return;
        }
        updateRow(host);
    }

    private static void updateRow(ViewGroup host) {
        var clipped = clippedHeaders.remove(host);
        View header = clipped == null ? null : clipped.get();
        if (header != null) header.setClipBounds(null);
        var previousName = nameLabels.remove(host);
        TextView name = previousName == null ? null : previousName.get();
        if (name != null) host.getOverlay().remove(name);
        var raised = raisedControls.remove(host);
        View control = raised == null ? null : raised.control().get();
        if (control != null) {
            if (control.getTranslationX() == raised.translationX()) control.setTranslationX(0);
            if (control.getTranslationY() == raised.translationY()) control.setTranslationY(0);
        }
        WeakReference<TextView> previous = overlays.remove(host);
        TextView count = previous == null ? null : previous.get();
        if (count != null && count.getParent() != null) {
            // The text host can be nested inside the row that owns the overlay.
            if (count.getTag() instanceof WeakReference<?> owner && owner.get() instanceof ViewGroup row) {
                row.getOverlay().remove(count);
            }
        }
        if (host.getHeight() > ROW_HEIGHT * 2) return;
        if (LithoHostsPatch.isLithoHost(host) && host.getHeight() >= Dim.dp(44)
                && host.getChildCount() == 2 && host.getWidth() >= Dim.dp(200)
                && moveLithoCount(host)) return;
        View root = RenderNextElementsPatch.getRootView(host);
        if (root != null) {
            if (root != host || host.getHeight() < Dim.dp(54)) return;
            byte[] bytes = RenderNextElementsPatch.getRootViewElement(host);
            if (bytes == null || !FeedVideoCardsPatch.getElementText(bytes).contains("compact_channel_bar.e")) return;
            // RenderNext may draw the native short count beside the name in a separate
            // paint unit. Reuse that localized value instead of fetching a second count.
            if (SHOW_SUBSCRIBERS && COUNT_POSITION == SubscriberCountPosition.UNDER_SUBSCRIBE && moveNativeCount(host, host, 0)) return;
        }
        if (!SHOW_SUBSCRIBERS || COUNT_POSITION != SubscriberCountPosition.UNDER_SUBSCRIBE || host.getHeight() < ROW_HEIGHT) return;
        bindMarkedName(host, host, root == null ? 0 : 6);
    }

    private static boolean hasChannelHeader(ViewGroup row) {
        if (row.getChildCount() != 2) return false;
        for (int i = 0; i < 2; i++) {
            if (row.getChildAt(i) instanceof ViewGroup header && header.isClickable()
                    && findAvatar(header) != null) return true;
        }
        return false;
    }

    /** The live-channel avatar has a small wrapper containing the ring and image. */
    private static View findAvatar(ViewGroup header) {
        View candidate = null;
        for (int i = 0; i < header.getChildCount(); i++) {
            View child = header.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getWidth() == 0 || child.getHeight() == 0) continue;
            if (candidate != null) return null;
            candidate = child;
        }
        if (candidate == null) return null;
        if (candidate.getWidth() < Dim.dp(24) || candidate.getWidth() > Dim.dp(56)) return null;
        if (candidate instanceof ImageView) return candidate;
        if (candidate instanceof ViewGroup group && group.getChildCount() >= 1 && group.getChildCount() <= 2) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (!(group.getChildAt(i) instanceof ImageView)) return null;
            }
            return candidate;
        }
        return null;
    }

    // The end control can be wrapped by an extra host when playback is unavailable
    // or the native subscription component uses a different template.
    private static View findSubscriptionControl(View end) {
        return findSubscriptionControl(end, 0);
    }

    private static View findSubscriptionControl(View candidate, int depth) {
        if (depth > 5 || candidate.getVisibility() != View.VISIBLE || candidate.getWidth() <= 0
                || candidate.getHeight() <= 0) return null;
        if (candidate.isClickable() && isSubscriptionControl(candidate)) return candidate;
        if (candidate instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findSubscriptionControl(group.getChildAt(i), depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean isSubscriptionControl(View control) {
        CharSequence description = channelDescription(control);
        if (description == null) return false;
        String desc = description.toString();
        if (desc.startsWith("Subscribe to ") || desc.contains("Tap to change your notification setting for ")) return true;
        // The native accessibility description also contains the channel name in localized
        // templates; never accept a generic clickable button such as Edit channel.
        String name = VideoInformation.getChannelName();
        return !name.isEmpty() && desc.contains(name) && (CompactBellIcons.isSupported(control)
                || ElementHostsPatch.getTexts(control).stream().anyMatch(text -> text != null && !text.toString().isBlank()));

    }

    private static boolean moveLithoCount(ViewGroup row) {
        // Litho can flatten both strings into immutable text on the avatar host.
        // The original host remains the click and accessibility target.
        boolean rtl = ViewDirection.isRightToLeft(row);
        for (int i = 0; i < 2; i++) {
            if (!(row.getChildAt(i) instanceof ViewGroup header) || !header.isClickable()
                    || header.getClipBounds() != null) continue;
            View avatar = findAvatar(header);
            if (avatar == null) continue;
            View end = row.getChildAt(1 - i);
            if (end.getWidth() == 0 || end.getWidth() >= row.getWidth() / 2 || end.getTranslationY() != 0
                    || end.getVisibility() != View.VISIBLE) continue;
            View nativeControl = findSubscriptionControl(end);
            if (nativeControl == null || nativeControl.getVisibility() != View.VISIBLE
                    || nativeControl.getWidth() == 0 || nativeControl.getHeight() == 0) continue;
            if (rtl ? end.getRight() > header.getLeft() : end.getLeft() < header.getRight()) continue;
            String name = "";
            String value = "";
            for (CharSequence item : ElementHostsPatch.getTexts(header)) {
                if (item == null) continue;
                String text = item.toString().trim();
                if (text.isEmpty()) continue;
                if (name.isEmpty()) name = text;
                else if (SHORT_COUNT.matcher(text).matches()) value = text;
            }
            CharSequence description = header.getContentDescription();
            if (description == null || description.length() == 0 || value.isEmpty()) {
                var node = header.createAccessibilityNodeInfo();
                CharSequence accessible = node.getContentDescription();
                if (accessible != null && accessible.length() > 0) description = accessible;
                node.recycle();
            }
            if (description != null && (value.isEmpty() || name.isEmpty() || !description.toString().contains(name))) {
                var matcher = ENGLISH_HEADER.matcher(description);
                if (matcher.matches()) {
                    name = matcher.group(1);
                    value = matcher.group(2);
                }
            }
            if (name.isEmpty() || (description != null && !description.toString().contains(name))) continue;
            String currentChannel = VideoInformation.getChannelName();
            if (!currentChannel.isEmpty() && !name.replace("\uFFFC", "").trim().equals(currentChannel)
                    && (description == null || !description.toString().contains(currentChannel))) continue;
            styleSubscription(nativeControl);
            if (COMPACT_BELL) CompactBellIcons.applyStandalone(nativeControl);
            if (!SHOW_SUBSCRIBERS) return true;
            if (value.isEmpty()) {
                String id = VideoInformation.getChannelId();
                if (!id.startsWith("UC") || id.length() != 24) continue;
                String cached = counts.get(id);
                if (cached == null) {
                    new ChannelSubscriberCount(id).requestCount(row);
                    continue;
                }
                if (cached.isEmpty()) continue;
                value = cached;
            }
            Rect controlBounds = new Rect(0, 0, nativeControl.getWidth(), nativeControl.getHeight());
            row.offsetDescendantRectToMyCoords(nativeControl, controlBounds);
            TextView sideLabel = COUNT_POSITION != SubscriberCountPosition.UNDER_SUBSCRIBE ? makeLabel(row, value) : null;
            int sideWidth = sideLabel == null ? 0 : sideLabel.getMeasuredWidth() + Dim.dp(6);
            int start = rtl ? end.getRight() : header.getLeft() + avatar.getRight() + Dim.dp(12);
            int stop = rtl ? header.getLeft() + avatar.getLeft() - Dim.dp(12) : end.getLeft();
            if (rtl) start += sideWidth;
            else stop -= sideWidth;
            if (stop - start < Dim.dp(24)) continue;
            TextView title = new TextView(row.getContext());
            title.setText(name);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setTextColor(ThemeUtils.getAppForegroundColor());
            title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
            title.setTextSize(14);
            title.setGravity(Gravity.CENTER_VERTICAL | (rtl ? Gravity.RIGHT : Gravity.LEFT));
            title.measure(View.MeasureSpec.makeMeasureSpec(stop - start, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(row.getHeight(), View.MeasureSpec.EXACTLY));
            title.layout(start, 0, stop, row.getHeight());
            header.setClipBounds(new Rect(rtl ? avatar.getLeft() : 0, 0,
                    rtl ? header.getWidth() : avatar.getRight(), header.getHeight()));
            clippedHeaders.put(row, new WeakReference<>(header));
            row.getOverlay().add(title);
            nameLabels.put(row, new WeakReference<>(title));
            if (sideLabel != null) {
                int left;
                if (COUNT_POSITION == SubscriberCountPosition.BESIDE_CHANNEL_NAME) {
                    int nameWidth = Math.min(stop - start, (int) Math.ceil(title.getPaint().measureText(name)));
                    left = rtl ? stop - nameWidth - Dim.dp(3) - sideLabel.getMeasuredWidth()
                            : start + nameWidth + Dim.dp(3);
                } else {
                    left = rtl ? end.getRight() + Dim.dp(3) : end.getLeft() - sideLabel.getMeasuredWidth() - Dim.dp(3);
                }
                attachLabel(row, row, sideLabel, left, controlBounds.centerY() - COUNT_HEIGHT / 2);
                return true;
            }
            int lift = ActionButtonGeometry.subscriptionControlLift(controlBounds.top, controlBounds.bottom,
                    countBottom(row) - COUNT_HEIGHT, Dim.dp(2));
            TextView label = makeLabel(row, value);
            int halfWidth = (Math.max(label.getMeasuredWidth(), Math.round(nativeControl.getWidth() * nativeControl.getScaleX())) + 1) / 2;
            int center = Math.max(END_INSET + halfWidth,
                    Math.min(row.getWidth() - END_INSET - halfWidth, controlBounds.centerX()));
            int shift = center - controlBounds.centerX();
            end.setTranslationX(shift);
            end.setTranslationY(-lift);
            if (shift != 0 || lift != 0) {
                raisedControls.put(row, new RaisedControl(new WeakReference<>(end), shift, -lift));
            }
            attachLabel(row, row, label, center - label.getMeasuredWidth() / 2, countBottom(row) - COUNT_HEIGHT);
            return true;
        }
        return false;
    }

    private static boolean bindMarkedName(ViewGroup host, View view, int depth) {
        for (CharSequence text : ElementHostsPatch.getTexts(view)) {
            if (!(text instanceof Spanned marked)) continue;
            var names = marked.getSpans(0, marked.length(), ChannelSubscriberCount.class);
            if (names.length == 1 && names[0].channelId.equals(VideoInformation.getChannelId())) {
                names[0].bind(host);
                return true;
            }
        }
        if (depth > 0 && view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (bindMarkedName(host, group.getChildAt(i), depth - 1)) return true;
            }
        }
        return false;
    }

    private static final class HiddenCount extends ForegroundColorSpan {
        HiddenCount() {
            super(android.graphics.Color.TRANSPARENT);
        }
    }

    private static boolean moveNativeCount(ViewGroup row, View view, int depth) {
        for (var drawn : ElementHostsPatch.getDrawnTexts(view)) {
            String value = drawn.text().toString().trim();
            if (value.isEmpty() || !SHORT_COUNT.matcher(value).matches()
                    || value.equals(VideoInformation.getChannelName())) continue;
            var layout = RenderNextElementsPatch.getTextLayout(drawn.unit());
            if (layout == null) continue;
            // Keep the text and its measured width across subsequent layouts.
            CharSequence original = layout.getText();
            if (!(original instanceof Spanned styled)
                    || styled.getSpans(0, styled.length(), HiddenCount.class).length == 0) {
                if (original.length() == 0) continue;
                var hidden = new SpannableString(original);
                hidden.setSpan(new HiddenCount(), 0, hidden.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (!RenderNextElementsPatch.replaceText(view, drawn.unit(), layout, hidden, false)) continue;
            }
            showLabel(row, row, value);
            return true;
        }
        if (depth < 6 && view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (moveNativeCount(row, group.getChildAt(i), depth + 1)) return true;
            }
        }
        return false;
    }

    private void bind(ViewGroup host) {
        String value = counts.get(channelId);
        if (value == null) {
            requestCount(host);
            return;
        }
        if (value.isEmpty()) return;
        ViewGroup row = host;
        while (row.getParent() instanceof ViewGroup parent && ElementHostsPatch.isElementHost(parent)
                && parent.getHeight() <= ROW_HEIGHT * 2) row = parent;
        showLabel(row, host, value);
    }

    private void requestCount(ViewGroup host) {
        List<WeakReference<ViewGroup>> waiting = pending.get(channelId);
        if (waiting == null) {
            waiting = new ArrayList<>();
            pending.put(channelId, waiting);
            Utils.runOnBackgroundThread(this::fetch);
        }
        for (var target : waiting) {
            if (target.get() == host) return;
        }
        waiting.add(new WeakReference<>(host));
    }

    private static int countBottom(ViewGroup row) {
        return Math.min(row.getHeight(), (row.getHeight() + ROW_HEIGHT) / 2);
    }

    private static TextView makeLabel(ViewGroup row, String value) {
        return makeLabel(row, value, row.getWidth() / 2);
    }

    private static TextView makeLabel(ViewGroup row, String value, int maxWidth) {
        TextView label = new TextView(row.getContext());
        String fullCount = str("morphe_action_button_subscribers", value);
        label.setText(SUBSCRIBERS_SUFFIX ? fullCount : value);
        label.setContentDescription(fullCount);
        label.setTextSize(10);
        label.setTextColor(ThemeUtils.getAppForegroundColor());
        label.setSingleLine();
        label.setIncludeFontPadding(false);
        label.setGravity(Gravity.CENTER);
        maxWidth = Math.max(1, maxWidth);
        if (SUBSCRIBERS_SUFFIX) {
            // Keep the full suffix visible even in the narrower subscribed-channel cell.
            float width = label.getPaint().measureText(fullCount);
            if (width > maxWidth) label.setTextSize(Math.max(8f, 10f * maxWidth / width));
            width = label.getPaint().measureText(fullCount);
            if (width > maxWidth) label.setTextScaleX(maxWidth / width);
        }
        label.measure(View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(COUNT_HEIGHT, View.MeasureSpec.EXACTLY));
        return label;
    }

    private static void attachLabel(ViewGroup row, ViewGroup host, TextView label, int left, int top) {
        label.layout(left, top, left + label.getMeasuredWidth(), top + COUNT_HEIGHT);
        label.setTag(new WeakReference<>(row));
        row.getOverlay().add(label);
        overlays.put(host, new WeakReference<>(label));
    }

    private static void showLabel(ViewGroup row, ViewGroup host, String value) {
        TextView label = makeLabel(row, value);
        final int width = label.getMeasuredWidth();
        final boolean rtl = ViewDirection.isRightToLeft(row);
        int center = endControlCenter(row, row, rtl, 0);
        if (center < 0) {
            // Some RenderNext rows paint the control directly, without a clickable child view.
            final int inset = END_INSET + Dim.dp(24);
            center = rtl ? inset : row.getWidth() - inset;
        }
        final int left = Math.max(0, Math.min(row.getWidth() - width, center - width / 2));
        final int bottom = countBottom(row);
        attachLabel(row, host, label, left, bottom - COUNT_HEIGHT);
    }

    private static void styleSubscription(View control) {
        // The subscribed bell uses a subdued fill; Subscribe uses the contrasting foreground.
        boolean filled = ElementHostsPatch.getTexts(control).stream()
                .anyMatch(text -> text != null && !text.toString().isBlank());
        if (!filled && control instanceof ViewGroup group && group.getChildCount() == 1) {
            filled = ElementHostsPatch.getTexts(group.getChildAt(0)).stream()
                    .anyMatch(text -> text != null && !text.toString().isBlank());
        }
        ActionButtonOutline.applyWide(control, SUBSCRIBE_SHAPE, filled);
    }

    private record SingleControl(WeakReference<View> view, float originalX, float originalY,
                                 float originalScaleX, float originalScaleY,
                                 float appliedX, float appliedY, float appliedScaleX, float appliedScaleY) {}
    private static final Map<ViewGroup, SingleControl> singleControls = new WeakHashMap<>();

    private record ChannelCell(ViewGroup header, View avatar, View control) {}

    private static ChannelCell findChannelCell(ViewGroup group, int depth) {
        if (depth > 6) return null;
        List<View> visible = new ArrayList<>(2);
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE && child.getWidth() > 0 && child.getHeight() > 0) visible.add(child);
        }
        if (visible.size() == 2) {
            for (int i = 0; i < 2; i++) {
                if (!(visible.get(i) instanceof ViewGroup header)) continue;
                View avatar = findAvatar(header);
                if (avatar == null) continue;
                View control = findSubscriptionControl(visible.get(1 - i));
                if (control == null || control.getWidth() < Dim.dp(24) || control.getHeight() < Dim.dp(24)
                        || control.getHeight() > Dim.dp(48)) continue;
                String name = VideoInformation.getChannelName();
                CharSequence desc = channelDescription(header);
                CharSequence controlDesc = channelDescription(control);
                // Signed-in Classic One-Row can expose only an unlabelled, non-clickable avatar.
                // The native bell or Subscribe control carries the channel name instead.
                boolean headerMatches = desc != null && (ENGLISH_HEADER.matcher(desc).matches()
                        || (!name.isEmpty() && desc.toString().contains(name)));
                boolean controlMatches = controlDesc != null && ((!name.isEmpty() && controlDesc.toString().contains(name))
                        || controlDesc.toString().contains("Tap to change your notification setting for "));
                if (!(headerMatches && header.isClickable()) && !controlMatches && !isSubscriptionControl(control)) continue;
                return new ChannelCell(header, avatar, control);
            }
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            if (group.getChildAt(i) instanceof ViewGroup child) {
                ChannelCell found = findChannelCell(child, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static CharSequence channelDescription(View view) {
        CharSequence desc = view.getContentDescription();
        if (desc != null && desc.length() > 0) return desc;
        var node = view.createAccessibilityNodeInfo();
        desc = node.getContentDescription();
        node.recycle();
        return desc;
    }

    /**
     * Find the nearest native sibling on the avatar side of the subscription control.
     * Membership (Join) and other channel controls must keep their own space.
     */
    private static int subscriptionBoundary(ViewGroup cell, View control, Rect avatar,
                                            Rect bounds, boolean rtl, int gap) {
        int boundary = rtl ? avatar.left - gap : avatar.right + gap;
        View branch = control;
        while (branch != cell && branch.getParent() instanceof ViewGroup parent) {
            for (int i = 0; i < parent.getChildCount(); i++) {
                View sibling = parent.getChildAt(i);
                if (sibling == branch || sibling.getVisibility() != View.VISIBLE
                        || sibling.getWidth() == 0 || sibling.getHeight() == 0) continue;
                Rect other = new Rect(0, 0, sibling.getWidth(), sibling.getHeight());
                cell.offsetDescendantRectToMyCoords(sibling, other);
                if (other.bottom <= bounds.top || other.top >= bounds.bottom) continue;
                boundary = ActionButtonGeometry.subscriptionBoundary(boundary,
                        bounds.left, bounds.right, other.left, other.right, rtl, gap);
            }
            branch = parent;
        }
        return boundary;
    }

    /** Return the extra horizontal space saved inside the channel cell, or -1 for other cells. */
    static int styleSingleCell(ViewGroup cell, boolean compact) {
        SingleControl old = singleControls.remove(cell);
        View previous = old == null ? null : old.view().get();
        if (previous != null) {
            CompactBellIcons.restore(previous);
            if (previous.getTranslationX() == old.appliedX()) previous.setTranslationX(old.originalX());
            if (previous.getTranslationY() == old.appliedY()) previous.setTranslationY(old.originalY());
            if (previous.getScaleX() == old.appliedScaleX()) previous.setScaleX(old.originalScaleX());
            if (previous.getScaleY() == old.appliedScaleY()) previous.setScaleY(old.originalScaleY());
        }
        var oldLabel = overlays.remove(cell);
        if (oldLabel != null && oldLabel.get() != null) cell.getOverlay().remove(oldLabel.get());
        ChannelCell channel = findChannelCell(cell, 0);
        if (channel == null) return -1;
        View control = channel.control();
        styleSubscription(control);
        if (!SINGLE_ROW && !compact) {
            if (COMPACT_BELL) CompactBellIcons.applyStandalone(control);
            return 0;
        }

        Rect avatar = new Rect(0, 0, channel.avatar().getWidth(), channel.avatar().getHeight());
        cell.offsetDescendantRectToMyCoords(channel.avatar(), avatar);
        Rect bounds = new Rect(0, 0, control.getWidth(), control.getHeight());
        cell.offsetDescendantRectToMyCoords(control, bounds);
        boolean rtl = ViewDirection.isRightToLeft(cell);
        String value = "";
        if (SHOW_SUBSCRIBERS) {
            CharSequence desc = channelDescription(channel.header());
            if (desc != null) {
                var match = ENGLISH_HEADER.matcher(desc);
                if (match.matches()) value = match.group(2);
            }
            if (value.isEmpty()) {
                for (CharSequence text : ElementHostsPatch.getTexts(channel.header())) {
                    if (text != null && SHORT_COUNT.matcher(text.toString().trim()).matches()) {
                        value = text.toString().trim();
                        break;
                    }
                }
            }
            if (value.isEmpty()) {
                String id = VideoInformation.getChannelId();
                if (id.startsWith("UC") && id.length() == 24) {
                    String cached = counts.get(id);
                    if (cached != null) value = cached;
                    else new ChannelSubscriberCount(id).requestCount(cell);
                }
            }
        }

        int gap = Dim.dp(2);
        int midline = avatar.centerY();
        int boundary = subscriptionBoundary(cell, control, avatar, bounds, rtl, gap);
        int labelStart = rtl ? 0 : boundary;
        int labelEnd = rtl ? boundary : cell.getWidth();
        TextView label = value.isEmpty() || labelEnd <= labelStart ? null
                : makeLabel(cell, value, labelEnd - labelStart);
        // Gap between the button and count crosses the avatar's horizontal center.
        float scale = label == null ? 1f : ActionButtonGeometry.singleRowScale(bounds.height(), midline, gap);
        // Keep the full original width for click handling/label legibility.
        float scaleX = label == null ? 1f : Math.max(scale, 0.86f);
        boolean compactBell = COMPACT_BELL && CompactBellIcons.isSupported(control);
        float originalScaleX = control.getScaleX();
        float originalScaleY = control.getScaleY();
        if (compactBell && originalScaleX > 0) {
            scaleX = ActionButtonGeometry.compactBellScaleX(control.getWidth(), control.getHeight(),
                    originalScaleX * scaleX, originalScaleY * scale) / originalScaleX;
        }
        int visibleWidth = Math.round(bounds.width() * scaleX);
        if (label != null) visibleWidth = Math.max(visibleWidth, label.getMeasuredWidth());
        int nativeGap = rtl ? boundary - bounds.right : bounds.left - boundary;
        int reduction = compact ? Math.max(0, nativeGap) : 0;
        int inward = compact ? Math.max(0, (bounds.width() - visibleWidth) / 2) : 0;
        int labelWidth = label == null ? 0 : label.getMeasuredWidth();
        // Keep both the control and the entire count clear of native sibling controls.
        // If native bounds cannot accommodate the requested layout, leave them intact.
        if (visibleWidth > labelEnd - labelStart) {
            if (compactBell) CompactBellIcons.applyStandalone(control);
            return 0;
        }
        int center = ActionButtonGeometry.subscriptionCenter(bounds.centerX(),
                reduction + inward, visibleWidth, labelStart, labelEnd, rtl);
        float dx = center - bounds.centerX();
        float dy = label == null ? 0 : midline - gap / 2f - bounds.height() * scale / 2f - bounds.centerY();
        float ox = control.getTranslationX(), oy = control.getTranslationY();
        float sx = control.getScaleX(), sy = control.getScaleY();
        control.setTranslationX(ox + dx);
        control.setTranslationY(oy + dy);
        control.setScaleX(sx * scaleX);
        control.setScaleY(sy * scale);
        if (compactBell) CompactBellIcons.apply(control, sx * scaleX, sy * scale);
        singleControls.put(cell, new SingleControl(new WeakReference<>(control), ox, oy, sx, sy,
                ox + dx, oy + dy, sx * scaleX, sy * scale));
        int trailingGap = Math.round(rtl ? bounds.centerX() + dx - visibleWidth / 2f
                : cell.getWidth() - bounds.centerX() - dx - visibleWidth / 2f);
        if (label != null) {
            int left = Math.max(labelStart, Math.min(labelEnd - label.getMeasuredWidth(),
                    Math.round(bounds.centerX() + dx) - label.getMeasuredWidth() / 2));
            int top = Math.min(cell.getHeight() - COUNT_HEIGHT, midline + gap / 2);
            attachLabel(cell, cell, label, left, Math.max(0, top));
            trailingGap = Math.min(trailingGap, rtl ? left : cell.getWidth() - left - labelWidth);
        }
        return compact ? Math.max(0, trailingGap - gap) : 0;
    }

    /** The last control can change width when Subscribe turns into the bell or the language changes. */
    private static int endControlCenter(ViewGroup row, ViewGroup parent, boolean rtl, int depth) {
        if (depth > 4) return -1;
        int best = -1;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getWidth() == 0) continue;
            final int center;
            if (child.isClickable() && child.getWidth() < row.getWidth() / 2) {
                Rect bounds = new Rect(0, 0, child.getWidth(), child.getHeight());
                row.offsetDescendantRectToMyCoords(child, bounds);
                center = bounds.centerX();
            } else if (child instanceof ViewGroup group) {
                center = endControlCenter(row, group, rtl, depth + 1);
            } else {
                continue;
            }
            if (center < 0 || (rtl ? center >= row.getWidth() / 2 : center <= row.getWidth() / 2)) continue;
            if (best < 0 || (rtl ? center < best : center > best)) best = center;
        }
        return best;
    }

    private void fetch() {
        String value = "";
        try {
            value = GhostChannelSearchApi.fetchSubscriberCount(channelId);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Subscriber count unavailable", ex);
        }
        String result = value;
        Utils.runOnMainThread(() -> {
            counts.put(channelId, result);
            var waiting = pending.remove(channelId);
            if (waiting == null || result.isEmpty()) return;
            try {
                // Re-read the span. YouTube can recycle the host while the request is in flight.
                for (var target : waiting) {
                    ViewGroup host = target.get();
                    if (host != null && host.isAttachedToWindow()) {
                        if (SINGLE_ROW && channelId.equals(VideoInformation.getChannelId())) {
                            // Let the list recompute the control and following action offsets together.
                            host.requestLayout();
                        } else if (!SINGLE_ROW) onLayout(host);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Subscriber count display failure", ex);
            }
        });
    }
}
