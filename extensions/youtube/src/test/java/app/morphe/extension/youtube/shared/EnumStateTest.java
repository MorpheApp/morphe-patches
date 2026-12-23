/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import static org.junit.Assert.assertEquals;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.shared.TestEnvironment;

public class EnumStateTest {

    private enum Color {
        RED,
        BLUE
    }

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void observersAreOnlyCalledForChanges() {
        EnumState<Color> state = new EnumState<>(Color.values(), Color.RED);
        List<Color> changes = new ArrayList<>();
        state.getOnChange().addObserver(changes::add);

        state.setFromString("RED");
        state.setFromString("BLUE");
        state.setFromString("BLUE");
        assertEquals(List.of(Color.BLUE), changes);
        assertEquals(Color.BLUE, state.getCurrent());
    }

    @Test
    public void observerCanRemoveItself() {
        Event<Integer> event = new Event<>();
        List<Integer> values = new ArrayList<>();
        event.addObserver(new Consumer<>() {
            @Override
            public void accept(Integer value) {
                values.add(value);
                event.removeObserver(this);
            }
        });
        event.addObserver(values::add);
        event.invoke(1);
        event.invoke(2);
        assertEquals(List.of(1, 1, 2), values);
    }
}
