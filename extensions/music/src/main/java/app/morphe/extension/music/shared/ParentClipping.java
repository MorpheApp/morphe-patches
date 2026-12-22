/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns off the clipping of the parents of a view that draws outside of them.
 * <p>
 * More than one view can turn off the clipping of the same parents. The clipping of a parent
 * is restored only once no view needs it off anymore.
 */
public final class ParentClipping {

    private record ClipState(boolean clipChildren, boolean clipToPadding, boolean clipToOutline) {
    }

    /**
     * Clipping of each parent before it was turned off.
     */
    private static final Map<ViewGroup, ClipState> originalStates = new IdentityHashMap<>();

    /**
     * Parents with clipping turned off, for each owner.
     */
    private static final Map<Object, List<ViewGroup>> ownerParents = new IdentityHashMap<>();

    private ParentClipping() {
    }

    /**
     * Turns off the clipping of the parents of the view, up to and including the last parent,
     * or up to the content view of the window if the last parent is null.
     * If the owner already turned it off, only turns it off again where it was turned on.
     *
     * @param owner Identifies the caller in {@link #restore(Object)}.
     */
    public static void disable(Object owner, View view, @Nullable ViewGroup lastParent) {
        List<ViewGroup> turnedOff = ownerParents.get(owner);
        if (turnedOff != null) {
            // Another patch can turn the clipping on again, such as the rounded artwork
            // of the glass miniplayer when the player opens.
            for (ViewGroup group : turnedOff) {
                if (group.getClipChildren()) group.setClipChildren(false);
                if (group.getClipToPadding()) group.setClipToPadding(false);
                if (group.getClipToOutline()) group.setClipToOutline(false);
            }
            return;
        }

        List<ViewGroup> parents = new ArrayList<>();
        for (ViewParent parent = view.getParent(); parent instanceof ViewGroup group;
             parent = group.getParent()) {
            if (group.getId() == android.R.id.content) break;

            if (!originalStates.containsKey(group)) {
                originalStates.put(group, new ClipState(group.getClipChildren(),
                        group.getClipToPadding(), group.getClipToOutline()));
            }
            group.setClipChildren(false);
            group.setClipToPadding(false);
            // The rounded player card clips to its outline even without clipChildren.
            group.setClipToOutline(false);
            parents.add(group);

            if (group == lastParent) break;
        }
        ownerParents.put(owner, parents);
    }

    /**
     * Restores the clipping that the owner turned off, of the parents no other owner needs.
     */
    public static void restore(Object owner) {
        List<ViewGroup> parents = ownerParents.remove(owner);
        if (parents == null) return;

        for (ViewGroup group : parents) {
            if (isUsedByOtherOwner(group)) continue;

            ClipState state = originalStates.remove(group);
            if (state == null) continue;
            group.setClipChildren(state.clipChildren);
            group.setClipToPadding(state.clipToPadding);
            group.setClipToOutline(state.clipToOutline);
        }
    }

    private static boolean isUsedByOtherOwner(ViewGroup group) {
        for (List<ViewGroup> parents : ownerParents.values()) {
            if (parents.contains(group)) return true;
        }
        return false;
    }
}
