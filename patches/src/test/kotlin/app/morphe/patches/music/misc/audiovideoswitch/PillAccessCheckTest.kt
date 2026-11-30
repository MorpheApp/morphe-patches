/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PillAccessCheckTest {
    @Test
    fun `resolve private check with false branch taken`() {
        val gate = method("check", "Z", AccessFlags.PRIVATE, "const/4 v0, 0x0\nreturn v0")
        val switch = method("switch", "V", AccessFlags.PUBLIC, """
            invoke-direct {p0}, $OWNER->check()Z
            move-result v0
            const/4 v1, 0x1
            if-eqz v0, :denied
            $UPDATE_MODE
            return-void
            :denied
            $READ_PROMOTION
            return-void
        """)

        assertEquals(PillAccessCheck(gate, "invoke-direct"), resolvePillAccessCheck(switch, listOf(gate), MODE))
    }

    @Test
    fun `resolve virtual range with moved receiver and predicate and true branch taken`() {
        val gate = method("check", "Z", AccessFlags.PUBLIC, "const/4 v0, 0x0\nreturn v0")
        val switch = method("switch", "V", AccessFlags.PUBLIC, """
            move-object/from16 v1, p0
            nop
            invoke-virtual/range {v1 .. v1}, $OWNER->check()Z
            move-result v0
            move v1, v0
            const/4 v0, 0x0
            if-nez v1, :allowed
            $READ_PROMOTION
            return-void
            :allowed
            $UPDATE_MODE
            return-void
        """, registers = 20)

        assertEquals(PillAccessCheck(gate, "invoke-virtual"), resolvePillAccessCheck(switch, listOf(gate), MODE))
    }

    @Test
    fun `follow the native access check after Crossfade can return early`() {
        val gate = method("check", "Z", AccessFlags.PRIVATE, "const/4 v0, 0x0\nreturn v0")
        val switch = method("switch", "V", AccessFlags.PUBLIC, """
            invoke-static {p0}, Lapp/morphe/extension/music/patches/CrossfadePatch;->shouldBlockVideoToggle(Ljava/lang/Object;)Z
            move-result v0
            if-eqz v0, :native
            return-void
            :native
            nop
            invoke-direct {p0}, $OWNER->check()Z
            move-result v0
            if-eqz v0, :denied
            $UPDATE_MODE
            return-void
            :denied
            $READ_PROMOTION
            return-void
        """)

        assertEquals(PillAccessCheck(gate, "invoke-direct"), resolvePillAccessCheck(switch, listOf(gate), MODE))
    }

    @Test
    fun `reject an unrecognized operation before the native access check`() {
        val gate = method("check", "Z", AccessFlags.PRIVATE, "const/4 v0, 0x0\nreturn v0")
        val switch = method("switch", "V", AccessFlags.PUBLIC, """
            invoke-static {p0}, Lfixture/OtherPatch;->changeState(Ljava/lang/Object;)V
            invoke-direct {p0}, $OWNER->check()Z
            move-result v0
            if-eqz v0, :denied
            $UPDATE_MODE
            return-void
            :denied
            $READ_PROMOTION
            return-void
        """)

        assertFailsWith<IllegalStateException> { resolvePillAccessCheck(switch, listOf(gate), MODE) }
    }

    @Test
    fun `reject a Boolean whose branch does not authorize the native mode change`() {
        val gate = method("check", "Z", AccessFlags.PRIVATE, "const/4 v0, 0x0\nreturn v0")
        val switch = method("switch", "V", AccessFlags.PUBLIC, """
            invoke-direct {p0}, $OWNER->check()Z
            move-result v0
            if-eqz v0, :allowed
            $READ_PROMOTION
            return-void
            :allowed
            $UPDATE_MODE
            return-void
        """)

        assertFailsWith<IllegalStateException> { resolvePillAccessCheck(switch, listOf(gate), MODE) }
    }

    private fun method(name: String, type: String, flag: AccessFlags, code: String, registers: Int = 3) =
        ImmutableMethod(
            OWNER, name, emptyList(), type, flag.value, emptySet(), emptySet(),
            MutableMethodImplementation(registers),
        ).toMutable().apply { addInstructions(0, code) }

    companion object {
        private const val OWNER = "Lfixture/Dispatcher;"
        private const val MODE = "Lfixture/ContentMode;"
        private const val UPDATE_MODE = "invoke-virtual {v0, v1}, Lfixture/Player;->setMode($MODE)V"
        private val READ_PROMOTION = """
            invoke-virtual/range {p0 .. p0}, $OWNER->offer()Ljava/util/Optional;
            move-result-object v0
            invoke-virtual {v0}, Ljava/util/Optional;->get()Ljava/lang/Object;
        """.trimIndent()
    }
}
