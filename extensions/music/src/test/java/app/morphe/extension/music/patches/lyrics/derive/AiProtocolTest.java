/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AiProtocolTest {

    @Test
    public void unknownOrMissingProtocolDefaultsToOpenAiCompatible() {
        assertEquals(AiProtocol.OPENAI_COMPATIBLE, AiProtocol.fromPersisted(null));
        assertEquals(AiProtocol.OPENAI_COMPATIBLE, AiProtocol.fromPersisted(""));
        assertEquals(AiProtocol.OPENAI_COMPATIBLE, AiProtocol.fromPersisted("not-a-protocol"));
    }

    @Test
    public void persistedIdsAreStable() {
        assertEquals(AiProtocol.OPENAI_COMPATIBLE, AiProtocol.fromPersisted("openai_compatible"));
        assertEquals(AiProtocol.GEMINI, AiProtocol.fromPersisted("gemini"));
        assertEquals(AiProtocol.ANTHROPIC, AiProtocol.fromPersisted("anthropic"));
        assertEquals(AiProtocol.ANTHROPIC, AiProtocol.fromPersisted("ANTHROPIC"));
    }

    @Test
    public void nativeProtocolsHideGenericOpenAiExtraFields() {
        assertEquals(true, AiProtocol.OPENAI_COMPATIBLE.supportsExtraHeaders);
        assertEquals(true, AiProtocol.OPENAI_COMPATIBLE.supportsExtraBody);
        assertEquals(false, AiProtocol.GEMINI.supportsExtraHeaders);
        assertEquals(false, AiProtocol.GEMINI.supportsExtraBody);
        assertEquals(false, AiProtocol.ANTHROPIC.supportsExtraHeaders);
        assertEquals(false, AiProtocol.ANTHROPIC.supportsExtraBody);
    }
}
