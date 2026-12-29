/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.SHAPE;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.COMPACT_BELL;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.RATING_SHAPE;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.SUBSCRIBE_SHAPE;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.SINGLE_ROW;
import static app.morphe.extension.youtube.patches.PortraitActionButtonsPatch.SINGLE_ROW_COMPACT;

import android.graphics.Rect;
import android.support.v7.widget.RecyclerView;
import android.view.View;
import android.view.ViewGroup;

import com.google.protobuf.InvalidProtocolBufferException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.LithoHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.shared.PlayerType;

/** Classic rows use template margins instead of VideoActionBarSize. Move only the empty gaps. */
final class ActionButtonSpacing {
    private static final int TAG = ResourceUtils.getIdentifier(ResourceType.ID, "elements_accessibility_view_tag_id");
    private static final int MIN_WIDTH = Dim.dp(24);
    private static final int GAP = Dim.dp(2);
    private static final int MAX_GAP = Dim.dp(32);
    private static final int MAX_HEIGHT = Dim.dp(96);
    private static final int MAX_DEPTH = 4;

    // Main thread only. RenderNext can move a node without laying it out again.
    private static final Map<RecyclerView, Boolean> pending = new WeakHashMap<>();
    private static final Map<View, Float> shifts = new WeakHashMap<>();
    private static final Map<byte[], List<VideoActionBarItem>> rows = new WeakHashMap<>();

    private static void restore(View child) {
        Float shift = shifts.remove(child);
        if (shift != null && child.getTranslationX() == shift) child.setTranslationX(0);
    }

    static void onLayout(ViewGroup host, boolean compact, boolean iconsOnly) throws InvalidProtocolBufferException {
        if (SHAPE != ButtonShape.ORIGINAL || RATING_SHAPE != ControlShape.ORIGINAL || SUBSCRIBE_SHAPE != ControlShape.ORIGINAL) ActionButtonOutline.restore(host);
        boolean adjust = compact || COMPACT_BELL || SHAPE != ButtonShape.ORIGINAL || SINGLE_ROW
                || RATING_SHAPE != ControlShape.ORIGINAL || SUBSCRIBE_SHAPE != ControlShape.ORIGINAL;
        // Litho mounts each action inside a wrapper owned by the RecyclerView.
        // Some app versions use the host itself as the list item.
        View cell = host.getParent() instanceof ViewGroup wrapper && wrapper.getParent() instanceof RecyclerView
                ? wrapper : host;
        if (adjust && cell.getParent() instanceof RecyclerView list && host.getHeight() <= MAX_HEIGHT
                && list.getHeight() <= MAX_HEIGHT && TAG != 0) {
            // Each cell is laid out before the list has positioned all its siblings.
            restore(cell);
            if (pending.put(list, true) == null) {
                list.post(() -> {
                    pending.remove(list);
                    compactList(list, compact || SINGLE_ROW_COMPACT);
                });
            }
            return;
        }
        if (LithoHostsPatch.isLithoHost(host)) {
            if (!adjust || TAG == 0) return;
            restore(host);
            if (host.getChildCount() < 2 || host.getHeight() > MAX_HEIGHT
                    || PlayerType.getCurrent() != PlayerType.WATCH_WHILE_MAXIMIZED) return;
            // A segmented rating control can contain two tagged views. Move the enclosing
            // item as a unit, and include buttons without an id (such as Download) in this row.
            int anchors = 0;
            for (int i = 0; i < host.getChildCount(); i++) {
                if (isVideoButton(host.getChildAt(i), 0)) anchors++;
            }
            if (anchors < 2) return;
            List<View> buttons = new ArrayList<>();
            for (int i = 0; i < host.getChildCount(); i++) {
                View child = host.getChildAt(i);
                if (LithoHostsPatch.isLithoHost(child) && child.getVisibility() == View.VISIBLE
                        && child.getWidth() >= MIN_WIDTH) buttons.add(child);
            }
            if (buttons.size() >= 2) closeGaps(buttons, ViewDirection.isRightToLeft(host), compact);
            return;
        }

        restore(host);
        if (RenderNextElementsPatch.getRootView(host) != host) return;
        byte[] bytes = RenderNextElementsPatch.getRootViewElement(host);
        if (bytes == null || host.getHeight() > MAX_HEIGHT) return;
        List<VideoActionBarItem> actions = rows.get(bytes);
        if (actions == null) {
            if (!FeedVideoCardsPatch.getElementText(bytes).contains("video_action_bar.e")) return;
            var model = Element.parseFrom(bytes).getType().getComponentType().getModel();
            actions = model.hasVideoActionBarModel()
                    ? (model.getVideoActionBarModel().hasVideoActionBarDataHolder()
                        ? model.getVideoActionBarModel().getVideoActionBarDataHolder().getVideoActionBarData()
                        : model.getVideoActionBarModel().getVideoActionBarData()).getActionsList()
                    : model.getLockupModel().getViewModel().getVideoActionBarViewModel().getActionsList();
            rows.put(bytes, actions);
        }
        if (!actions.isEmpty()) updateNodes(host, actions, compact, iconsOnly, 0);
    }

    private static void compactList(RecyclerView list, boolean compact) {
        if (!list.isAttachedToWindow() || list.getHeight() > MAX_HEIGHT || list.getChildCount() < 2) return;
        List<View> cells = new ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++) {
            View cell = list.getChildAt(i);
            restore(cell);
            if (cell.getVisibility() == View.VISIBLE && cell.getWidth() >= MIN_WIDTH) cells.add(cell);
        }
        if (cells.size() < 2 || PlayerType.getCurrent() != PlayerType.WATCH_WHILE_MAXIMIZED) return;
        boolean rtl = ViewDirection.isRightToLeft(list);
        cells.sort(rtl ? Comparator.comparingInt(View::getLeft).reversed() : Comparator.comparingInt(View::getLeft));
        // The rating pair shares a cell. The remaining cells include 8 dp of trailing
        // padding, so comparing their outer bounds alone reports a zero gap.
        int first = -1;
        for (int i = 0; i < cells.size(); i++) {
            if (hasRating(cells.get(i), 0)) {
                first = i;
                break;
            }
        }
        if (first < 0 && (COMPACT_BELL || SHAPE != ButtonShape.ORIGINAL || SINGLE_ROW || SUBSCRIBE_SHAPE != ControlShape.ORIGINAL)) {
            // A hidden rating pair leaves no rating anchor. Start with the first
            // identified action, skipping any channel or subscription cell.
            for (int i = 0; i < cells.size(); i++) {
                if (isVideoButton(cells.get(i), 0)) {
                    first = i;
                    break;
                }
            }
        }
        if (first < 0) return;
        int shift = 0;
        // The Classic channel cell contains both the avatar and native subscription control.
        // Its overlay must move with the cell when the RecyclerView scrolls.
        if (first > 0 && (SINGLE_ROW || COMPACT_BELL || SUBSCRIBE_SHAPE != ControlShape.ORIGINAL)) {
            View channel = cells.get(first - 1);
            if (channel instanceof ViewGroup group) {
                int saved = ChannelSubscriberCount.styleSingleCell(group, SINGLE_ROW_COMPACT);
                if (SINGLE_ROW_COMPACT && saved >= 0) {
                    shift = rtl ? saved : -saved;
                    if (shift != 0) {
                        cells.get(first).setTranslationX(shift);
                        shifts.put(cells.get(first), (float) shift);
                    }
                }
            }
        }
        int previousInset = applyShape(cells.get(first));
        for (int i = first; i + 1 < cells.size(); i++) {
            View cell = cells.get(i);
            View next = cells.get(i + 1);
            if (cell.getTop() != next.getTop() || next.getTranslationX() != 0) break;
            View content = cell;
            for (int depth = 0; depth < 3 && content instanceof ViewGroup group
                    && group.getChildCount() == 1; depth++) {
                View child = group.getChildAt(0);
                if (child.getWidth() < MIN_WIDTH || child.getHeight() < MIN_WIDTH) break;
                content = child;
                if (content.getWidth() < cell.getWidth()) break;
            }
            Rect bounds = new Rect(0, 0, content.getWidth(), content.getHeight());
            if (content != cell) ((ViewGroup) cell).offsetDescendantRectToMyCoords(content, bounds);
            int end = cell.getLeft() + (rtl ? bounds.left : bounds.right);
            if (compact) {
                shift = ActionButtonGeometry.offset(shift, end, rtl ? next.getRight() : next.getLeft(),
                        rtl, GAP, MAX_GAP);
            }
            int inset = applyShape(next);
            shift = ActionButtonGeometry.shapeOffset(shift, previousInset, inset, rtl);
            previousInset = inset;
            if (shift != 0) {
                next.setTranslationX(shift);
                shifts.put(next, (float) shift);
            }
        }
    }

    private static int applyShape(View cell) {
        if (hasRating(cell, 0)) {
            View container = ratingContainer(cell, 0);
            if (container != null) ActionButtonOutline.applyWide(container, RATING_SHAPE, false);
            return 0;
        }
        return ActionButtonOutline.apply(cell, SHAPE);
    }

    /** Use the deepest common ancestor of the two separate rating targets. */
    private static View ratingContainer(View view, int depth) {
        if (!(view instanceof ViewGroup group) || depth > 6) return null;
        View sole = null;
        int branches = 0;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (hasRating(child, 0)) {
                sole = child;
                branches++;
            }
        }
        if (branches >= 2 && view.getHeight() >= MIN_WIDTH && view.getHeight() <= Dim.dp(48)) return view;
        return branches == 1 ? ratingContainer(sole, depth + 1) : null;
    }

    private static boolean hasRating(View view, int depth) {
        if (TAG == 0) return false;
        Object tag = view.getTag(TAG);
        if (tag != null && (tag.toString().startsWith("id.video.like")
                || tag.toString().startsWith("id.video.dislike"))) return true;
        if (depth < 6 && view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasRating(group.getChildAt(i), depth + 1)) return true;
            }
        }
        return false;
    }

    private static boolean isVideoButton(View view, int depth) {
        Object id = view.getTag(TAG);
        if (id != null) {
            String tag = id.toString();
            if (tag.startsWith("id.video.") && !tag.startsWith("id.video.subscribe")) return true;
        }
        if (depth < 2 && view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (isVideoButton(group.getChildAt(i), depth + 1)) return true;
            }
        }
        return false;
    }

    private static void updateNodes(ViewGroup group, List<VideoActionBarItem> actions,
                                    boolean compact, boolean iconsOnly, int depth) {
        List<View> buttons = new ArrayList<>();
        for (int i = 0; i < group.getChildCount(); i++) {
            if (!(group.getChildAt(i) instanceof ViewGroup child)) continue;
            restore(child);
            final int index = ActionButtonGeometry.indexOf(RenderNextElementsPatch.getElementKeyPath(child));
            if (index < 0 || index >= actions.size()) {
                if (depth < MAX_DEPTH) updateNodes(child, actions, compact, iconsOnly, depth + 1);
                continue;
            }
            var item = actions.get(index).getContent();
            if (item.hasSubscribeButton()) continue;
            if (compact || SHAPE != ButtonShape.ORIGINAL || RATING_SHAPE != ControlShape.ORIGINAL) buttons.add(child);
            if (iconsOnly && (item.hasDownloadButton() || item.hasClipButton() || item.hasSaveButton()
                    || item.hasOverflow() || (item.hasButton() && !item.getButton().getIconName().isEmpty()))) {
                hideExternalLabel(child, 0);
            }
        }
        if ((compact || SHAPE != ButtonShape.ORIGINAL || RATING_SHAPE != ControlShape.ORIGINAL) && buttons.isEmpty() && group.getChildCount() == actions.size()
                && actions.size() >= 2 && group.getHeight() <= Dim.dp(64)) {
            // Some versions omit the node key paths. Only accept a complete horizontal
            // row of action cells, never a nested pair of Like and Dislike controls.
            boolean rtl = ViewDirection.isRightToLeft(group);
            for (int i = 0; i < actions.size(); i++) {
                View cell = group.getChildAt(i);
                if (!(cell instanceof ViewGroup) || cell.getWidth() < MIN_WIDTH
                        || cell.getHeight() < MIN_WIDTH || cell.getVisibility() != View.VISIBLE) return;
                if (i > 0) {
                    View previous = group.getChildAt(i - 1);
                    if (rtl ? previous.getLeft() < cell.getRight() : previous.getRight() > cell.getLeft()) return;
                }
                if (!actions.get(i).getContent().hasSubscribeButton()) buttons.add(cell);
            }
        }
        if (buttons.size() >= 2) closeGaps(buttons, ViewDirection.isRightToLeft(group), compact);
    }

    private static void hideExternalLabel(ViewGroup view, int depth) {
        for (var drawn : ElementHostsPatch.getDrawnTexts(view)) {
            var layout = RenderNextElementsPatch.getTextLayout(drawn.unit());
            if (layout != null && layout.getText().length() > 0
                    && drawn.text().codePoints().noneMatch(Character::isDigit)) {
                RenderNextElementsPatch.replaceText(view, drawn.unit(), layout, "", false);
            }
        }
        if (depth < MAX_DEPTH) {
            for (int i = 0; i < view.getChildCount(); i++) {
                if (view.getChildAt(i) instanceof ViewGroup child) hideExternalLabel(child, depth + 1);
            }
        }
    }

    private static void closeGaps(List<View> buttons, boolean rtl, boolean compact) {
        Comparator<View> order = Comparator.comparingInt(View::getLeft);
        buttons.sort(rtl ? order.reversed() : order);
        int offset = 0;
        int previousInset = 0;
        View previous = null;
        for (View button : buttons) {
            restore(button);
            if (button.getTranslationX() != 0 || button.getVisibility() != View.VISIBLE || button.getWidth() <= 0) {
                previous = null;
                offset = 0;
                continue;
            }
            int inset = applyShape(button);
            if (previous != null) {
                if (previous.getBottom() <= button.getTop() || previous.getTop() >= button.getBottom()) return;
                if (compact) {
                    offset = ActionButtonGeometry.offset(offset, rtl ? previous.getLeft() : previous.getRight(),
                            rtl ? button.getRight() : button.getLeft(), rtl, GAP, MAX_GAP);
                }
                offset = ActionButtonGeometry.shapeOffset(offset, previousInset, inset, rtl);
            }
            if (offset != 0) {
                final float shift = offset;
                button.setTranslationX(shift);
                shifts.put(button, shift);
            }
            previousInset = inset;
            previous = button;
        }
    }
}
