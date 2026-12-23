/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.Map;

import app.morphe.extension.shared.Logger;

/**
 * The current value of an enum with the same names as an enum of the app.
 */
final class EnumState<T extends Enum<T>> {

    private final Class<T> enumClass;
    private final Map<String, T> valuesByName;
    private final Event<T> onChange = new Event<>();

    @Nullable
    private volatile T current; // Read/write from different threads.

    /**
     * @param initial The value until the app sets one, or null for none.
     */
    EnumState(T[] values, @Nullable T initial) {
        enumClass = values[0].getDeclaringClass();
        valuesByName = new HashMap<>(2 * values.length);
        for (T value : values) {
            valuesByName.put(value.name(), value);
        }
        current = initial;
    }

    Event<T> getOnChange() {
        return onChange;
    }

    T getCurrent() {
        return current;
    }

    void setFromString(String enumName) {
        T value = valuesByName.get(enumName);
        if (value == null) {
            Logger.printException(() -> "Unknown " + enumClass.getSimpleName() + " encountered: " + enumName);
        } else if (current != value) {
            Logger.printDebug(() -> enumClass.getSimpleName() + " changed to: " + value);
            current = value;
            onChange.invoke(value);
        }
    }
}
