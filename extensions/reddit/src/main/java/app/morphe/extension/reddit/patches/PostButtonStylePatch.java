/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.graphics.Path;
import android.graphics.RectF;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.WeakIdentityMap;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import kotlin.jvm.functions.Function0;

/**
 * Groups the post action bar buttons into connected pills with optional tonal fills.
 */
@SuppressWarnings("unused")
public final class PostButtonStylePatch {

    public enum PostButtonStyle {
        REDDIT,
        JOINED,
        JOINED_TONAL
    }

    enum Position {
        FULL,
        START,
        MIDDLE,
        END
    }

    /**
     * Added during patching to the state of an action bar button.
     */
    public interface ActionBarAction {
        @Nullable
        Function0<?> patch_getActionClick();
    }

    static final float INNER_DP = 6f;
    static final float GAP_DP = 2f;
    private static final float OUTER_DP = 100f;

    private static final PostButtonStyle STYLE =
            isPatchIncluded() ? Settings.POST_BUTTON_STYLE.get() : PostButtonStyle.REDDIT;
    private static final boolean JOINED = STYLE != PostButtonStyle.REDDIT;
    private static final boolean TONAL = STYLE == PostButtonStyle.JOINED_TONAL;

    private static final WeakIdentityMap<Object, Position> POSITIONS = new WeakIdentityMap<>();
    private static final WeakIdentityMap<Object, Position> MODIFIERS = new WeakIdentityMap<>();
    private static final Position[] FIRST_GROUP_POSITIONS = new Position[3];

    private static Position current = Position.FULL;
    private static boolean currentKnown;
    private static Position drawing = Position.FULL;
    private static boolean drawingTonal;
    private static Position pendingCollapsePosition = Position.FULL;

    @Nullable
    private static Object startShape;
    @Nullable
    private static Object middleShape;
    @Nullable
    private static Object endShape;

    private PostButtonStylePatch() {
    }

    /**
     * @return If this patch was applied during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    static boolean isJoined() {
        return JOINED;
    }

    static boolean isTonal() {
        return TONAL;
    }

    static boolean isPreviewJoined() {
        return isPatchIncluded() && Settings.POST_BUTTON_STYLE.get() != PostButtonStyle.REDDIT;
    }

    static boolean isPreviewTonal() {
        return isPatchIncluded() && Settings.POST_BUTTON_STYLE.get() == PostButtonStyle.JOINED_TONAL;
    }

    static Position getPosition(int index, int count) {
        if (count <= 1) {
            return Position.FULL;
        }
        if (index == 0) {
            return Position.START;
        }
        return index == count - 1 ? Position.END : Position.MIDDLE;
    }

    /**
     * Writes positions for the first group: vote (0), comment (1), collapse (2).
     */
    static void computeFirstGroupPositions(boolean hasVote, boolean hasComment, boolean hasCollapse,
                                           boolean swapped, Position[] out) {
        out[0] = Position.FULL;
        out[1] = Position.FULL;
        out[2] = Position.FULL;

        final int count = (hasVote ? 1 : 0) + (hasComment ? 1 : 0) + (hasCollapse ? 1 : 0);
        if (count <= 1) {
            return;
        }

        int slot = 0;
        if (swapped) {
            if (hasCollapse) out[2] = getPosition(slot++, count);
            if (hasComment) out[1] = getPosition(slot++, count);
            if (hasVote) out[0] = getPosition(slot, count);
        } else {
            if (hasVote) out[0] = getPosition(slot++, count);
            if (hasComment) out[1] = getPosition(slot++, count);
            if (hasCollapse) out[2] = getPosition(slot, count);
        }
    }

    /**
     * Sets the corners that touch another button of the group to {@code innerPx}, and the others to round ends.
     */
    static void setCornerRadii(float[] radii, Position position, float height, float innerPx, boolean rtl) {
        final float outer = height / 2f;
        final float inner = Math.min(outer, innerPx);
        if (rtl) {
            if (position == Position.START) {
                position = Position.END;
            } else if (position == Position.END) {
                position = Position.START;
            }
        }
        final float start = position == Position.START || position == Position.FULL ? outer : inner;
        final float end = position == Position.END || position == Position.FULL ? outer : inner;
        radii[0] = start;
        radii[1] = start;
        radii[2] = end;
        radii[3] = end;
        radii[4] = end;
        radii[5] = end;
        radii[6] = start;
        radii[7] = start;
    }

    /**
     * @param path  Reused for the returned path.
     * @param radii Reused for the corner radii.
     */
    static Path buildButtonPath(Path path, float[] radii, RectF rect,
                                Position position, float innerPx, boolean rtl) {
        setCornerRadii(radii, position, rect.height(), innerPx, rtl);
        path.rewind();
        path.addRoundRect(rect, radii, Path.Direction.CW);
        return path;
    }

    /**
     * Injection point.
     */
    public static void setButtonRow(@Nullable Object vote,
                                    @Nullable Object unusedAppearance,
                                    @Nullable Object comment,
                                    @Nullable Object repost,
                                    @Nullable Object share,
                                    @Nullable Object mod) {
        if (!JOINED) {
            return;
        }
        try {
            final boolean hasVote = vote != null && !isHidden(vote);
            final boolean hasComment = comment != null && !isHidden(comment);
            final boolean hasCollapse = hasComment && showsCollapseButton(comment);
            final boolean swapped = FlipPostActionBarPatch.isPatchIncluded()
                    && Settings.SWAP_POST_VOTE_COMMENT_BUTTONS.get();

            computeFirstGroupPositions(hasVote, hasComment, hasCollapse, swapped, FIRST_GROUP_POSITIONS);
            if (hasVote) POSITIONS.put(vote, FIRST_GROUP_POSITIONS[0]);
            if (hasComment) POSITIONS.put(comment, FIRST_GROUP_POSITIONS[1]);
            pendingCollapsePosition = hasCollapse ? FIRST_GROUP_POSITIONS[2] : Position.FULL;

            final int rightCount = (repost != null ? 1 : 0) + (share != null ? 1 : 0) + (mod != null ? 1 : 0);
            int slot = 0;
            if (repost != null) POSITIONS.put(repost, getPosition(slot++, rightCount));
            if (share != null) POSITIONS.put(share, getPosition(slot++, rightCount));
            if (mod != null) POSITIONS.put(mod, getPosition(slot, rightCount));
        } catch (Exception ex) {
            Logger.printException(() -> "setButtonRow failure", ex);
        }
    }

    private static boolean isHidden(Object state) {
        return HidePostButtonsPatch.isActionBarIncluded() && HidePostButtonsPatch.isHidden(state);
    }

    private static boolean showsCollapseButton(Object comment) {
        return CollapseAllCommentsPatch.isPatchIncluded()
                && CollapseAllCommentsPatch.showCollapseAllButton(
                        ((ActionBarAction) comment).patch_getActionClick());
    }

    static void onCollapseButtonCreated(@Nullable Object action) {
        if (!JOINED || action == null) {
            return;
        }
        try {
            POSITIONS.put(action, pendingCollapsePosition);
            pendingCollapsePosition = Position.FULL;
        } catch (Exception ex) {
            Logger.printException(() -> "onCollapseButtonCreated failure", ex);
        }
    }

    static void copyButton(@Nullable Object original, @Nullable Object copy) {
        if (!JOINED || original == null || copy == null || original == copy) {
            return;
        }
        try {
            Position pos = POSITIONS.get(original);
            if (pos != null) {
                POSITIONS.put(copy, pos);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "copyButton failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void beginButton(@Nullable Object state) {
        if (!JOINED) {
            return;
        }
        try {
            Position pos = state != null ? POSITIONS.get(state) : null;
            currentKnown = pos != null;
            current = pos != null ? pos : Position.FULL;
        } catch (Exception ex) {
            Logger.printException(() -> "beginButton failure", ex);
        }
    }

    static Position getCurrentPosition() {
        return JOINED ? current : Position.FULL;
    }

    static boolean isCurrentKnown() {
        return JOINED && currentKnown;
    }

    /**
     * Injection point.
     */
    public static void setButtonModifier(@Nullable Object modifier) {
        if (!JOINED) {
            return;
        }
        try {
            if (modifier != null && currentKnown) {
                MODIFIERS.put(modifier, current);
            }
            current = Position.FULL;
            currentKnown = false;
        } catch (Exception ex) {
            Logger.printException(() -> "setButtonModifier failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void beginDraw(@Nullable Object modifier) {
        if (!JOINED) {
            return;
        }
        try {
            Position pos = modifier != null ? MODIFIERS.get(modifier) : null;
            drawing = pos != null ? pos : Position.FULL;
            drawingTonal = TONAL && pos != null;
        } catch (Exception ex) {
            Logger.printException(() -> "beginDraw failure", ex);
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Object getShape(@Nullable Object original) {
        if (!JOINED || drawing == Position.FULL) {
            return original;
        }
        try {
            Object cached = shapeFor(drawing);
            return cached != null ? cached : original;
        } catch (Exception ex) {
            Logger.printException(() -> "getShape failure", ex);
            return original;
        }
    }

    /**
     * Injection point.
     */
    public static long getFillColor(long original) {
        if (!drawingTonal || (original >>> 56) != 0L || ThemePatch.isNotSrgb(original)) {
            return original;
        }
        try {
            return ThemePatch.getTonalColor(Utils.isDarkModeEnabled());
        } catch (Exception ex) {
            Logger.printException(() -> "getFillColor failure", ex);
            return original;
        }
    }

    /**
     * Injection point.
     */
    public static long getOutlineColor(long original) {
        return drawingTonal ? 0L : original;
    }

    /**
     * Injection point.
     */
    @Nullable
    public static Object getBorder(@Nullable Object original) {
        return drawingTonal ? null : original;
    }

    /**
     * Injection point.
     */
    public static float getButtonSpacing(float original) {
        return JOINED ? GAP_DP : original;
    }

    @Nullable
    private static Object shapeFor(Position position) {
        return switch (position) {
            case START -> {
                if (startShape == null) {
                    startShape = newShape(OUTER_DP, INNER_DP, INNER_DP, OUTER_DP);
                }
                yield startShape;
            }
            case MIDDLE -> {
                if (middleShape == null) {
                    middleShape = newShape(INNER_DP, INNER_DP, INNER_DP, INNER_DP);
                }
                yield middleShape;
            }
            case END -> {
                if (endShape == null) {
                    endShape = newShape(INNER_DP, OUTER_DP, OUTER_DP, INNER_DP);
                }
                yield endShape;
            }
            case FULL -> null;
        };
    }

    /**
     * @return RoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart).
     */
    @SuppressWarnings("SameReturnValue")
    @Nullable
    private static Object newShape(float topStart, float topEnd, float bottomEnd, float bottomStart) {
        return null; // Modified during patching.
    }
}
