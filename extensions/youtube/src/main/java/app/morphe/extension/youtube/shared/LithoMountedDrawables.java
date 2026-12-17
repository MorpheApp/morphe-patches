/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6539
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.ElementHostsPatch;

/**
 * Finds the drawables Litho mounts on a host, such as the background and the text of a badge or the pill of a button.
 */
public final class LithoMountedDrawables {
    /** Depth of the fields of a host that are searched for the drawables Litho mounts on it. */
    private static final int MAX_MOUNT_FIELD_DEPTH = 4;
    /** Times the fields of a host are searched, if no drawable is found. */
    private static final int MAX_MOUNT_FIELD_SEARCHES = 5;

    /**
     * Fields from a host to the drawables Litho mounts on it. Litho has no public method for them, and its fields
     * are obfuscated, so they are found by their values. Null until found.
     */
    @Nullable
    private static List<Field[]> mountedDrawablePaths;
    private static int mountFieldSearches;

    private LithoMountedDrawables() {
    }

    /**
     * @return The drawables Litho mounts on the host, in the order they are drawn, see {@link #mountedDrawablePaths}.
     */
    public static List<Drawable> find(ViewGroup host) {
        List<Drawable> drawables = new ArrayList<>();
        try {
            if (mountedDrawablePaths == null) {
                if (mountFieldSearches >= MAX_MOUNT_FIELD_SEARCHES) {
                    return drawables;
                }
                mountFieldSearches++;
                List<Field[]> paths = new ArrayList<>();
                searchMountedDrawables(host, host, new ArrayList<>(), paths,
                        Collections.newSetFromMap(new IdentityHashMap<>()));
                if (paths.isEmpty()) {
                    return drawables;
                }
                mountedDrawablePaths = paths;
            }
            // In the order they are drawn, as a background is drawn below its text.
            for (Field[] path : mountedDrawablePaths) {
                followPath(host, host, path, 0, drawables);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "find failure", ex);
        }
        return drawables;
    }

    /**
     * @return If the fields of a value of the class are searched: classes of the app, not of the platform.
     */
    private static boolean isSearchedClass(Class<?> type) {
        if (type.isPrimitive() || type.isArray() || type.isEnum()) {
            return false;
        }
        String name = type.getName();
        return !name.startsWith("java.") && !name.startsWith("javax.") && !name.startsWith("android.")
                && !name.startsWith("kotlin.") && !View.class.isAssignableFrom(type)
                && !Drawable.class.isAssignableFrom(type) && !CharSequence.class.isAssignableFrom(type);
    }

    /**
     * Calls the action for the value and, if it is an array or a collection, for each of its items.
     */
    private static void forEachItem(@Nullable Object value, Consumer<Object> action) {
        if (value == null) {
            return;
        }
        if (value instanceof Object[] array) {
            for (Object item : array) {
                if (item != null) {
                    action.accept(item);
                }
            }
        } else if (value instanceof Collection<?> collection) {
            for (Object item : collection.toArray()) {
                if (item != null) {
                    action.accept(item);
                }
            }
        } else if (value instanceof Map<?, ?> map) {
            for (Object item : map.values().toArray()) {
                if (item != null) {
                    action.accept(item);
                }
            }
        } else {
            action.accept(value);
        }
    }

    private static void searchMountedDrawables(ViewGroup host, Object value, List<Field> path,
                                               List<Field[]> paths, Set<Object> visited) {
        if (path.size() >= MAX_MOUNT_FIELD_DEPTH || !visited.add(value)) {
            return;
        }
        for (Class<?> type = value.getClass(); type != null
                && (value == host ? ElementHostsPatch.LithoHostInterface.class.isAssignableFrom(type) : isSearchedClass(type));
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                    continue;
                }
                final Object fieldValue;
                try {
                    field.setAccessible(true);
                    fieldValue = field.get(value);
                } catch (Exception ex) {
                    // Some fields cannot be read, such as of a class of the platform. They are not searched.
                    Logger.printDebug(() -> "Field not searched: " + field, ex);
                    continue;
                }
                path.add(field);
                forEachItem(fieldValue, item -> {
                    if (item instanceof Drawable drawable) {
                        if (drawable.getCallback() == host && !containsPath(paths, path)) {
                            paths.add(path.toArray(new Field[0]));
                        }
                    } else if (item != host && isSearchedClass(item.getClass())) {
                        searchMountedDrawables(host, item, path, paths, visited);
                    }
                });
                path.remove(path.size() - 1);
            }
        }
    }

    private static boolean containsItem(List<?> list, Object item) {
        for (Object known : list) {
            if (known == item) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsPath(List<Field[]> paths, List<Field> path) {
        for (Field[] known : paths) {
            if (known.length == path.size()) {
                boolean same = true;
                for (int i = 0; i < known.length && same; i++) {
                    same = known[i].equals(path.get(i));
                }
                if (same) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void followPath(ViewGroup host, Object value, Field[] path, int index, List<Drawable> found) {
        if (index == path.length) {
            if (value instanceof Drawable drawable && drawable.getCallback() == host && !containsItem(found, drawable)) {
                found.add(drawable);
            }
            return;
        }
        Field field = path[index];
        if (!field.getDeclaringClass().isInstance(value)) {
            return;
        }
        final Object fieldValue;
        try {
            fieldValue = field.get(value);
        } catch (Exception ex) {
            Logger.printException(() -> "followPath failure", ex);
            return;
        }
        forEachItem(fieldValue, item -> followPath(host, item, path, index + 1, found));
    }
}
