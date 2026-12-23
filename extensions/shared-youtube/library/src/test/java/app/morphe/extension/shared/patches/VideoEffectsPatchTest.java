/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.patches.VideoEffectsPatch.CustomEffect;

public class VideoEffectsPatchTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void effectsAreReadFromText() {
        List<CustomEffect> effects = VideoEffectsPatch.decodeCustomEffects(
                "@ First effect \nvec3 customEffect(vec2 uv) {\n @not a name\n}\n\n@Second\ncode");
        assertEquals(2, effects.size());
        assertEquals("First effect", effects.get(0).name);
        assertEquals("vec3 customEffect(vec2 uv) {\n @not a name\n}", effects.get(0).code);
        assertEquals("Second", effects.get(1).name);
        assertEquals("code", effects.get(1).code);
        assertEquals(List.of(), VideoEffectsPatch.decodeCustomEffects(""));
    }

    @Test
    public void cutOffCodeIsFound() {
        assertFalse(VideoEffectsPatch.isCustomEffectCodeCutOff("vec3 f() { if (a) { } }"));
        assertFalse("Braces in comments", VideoEffectsPatch.isCustomEffectCodeCutOff("f() { // {\n /* { */ }"));
        assertFalse(VideoEffectsPatch.isCustomEffectCodeCutOff("// {"));
        assertTrue(VideoEffectsPatch.isCustomEffectCodeCutOff("vec3 f() { if (a) { }"));
        assertTrue(VideoEffectsPatch.isCustomEffectCodeCutOff("f() { } /* comment"));
    }
}
