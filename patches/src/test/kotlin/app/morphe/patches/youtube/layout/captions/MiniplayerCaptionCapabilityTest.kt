/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patches.youtube.misc.playservice.is_20_29_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_41_or_greater
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MiniplayerCaptionCapabilityTest {
    @Test
    fun `caption attachment follows the resolved overlay visibility capability`(@TempDir workspace: File) {
        val apk = System.getProperty("captionsApk")
        assumeTrue(!apk.isNullOrBlank())
        val fixture = patch {
            dependsOn(captionsPatch)
            execute {
                val legacy = PlayerTypeOverlayVisibilityFingerprint.matchAllOrNull().orEmpty()
                assertEquals(if (is_21_41_or_greater) 0 else 1, legacy.size)
                val states = if (is_20_29_or_greater) PlayerOverlayVisibilityFingerprint.matchAll() else emptyList()
                for (match in legacy + states) {
                    val code = match.method.implementation!!.instructions.toList()
                    val original = match.instructionMatches.last { it.instruction.opcode == Opcode.INVOKE_INTERFACE }.methodReference
                    val native = code.indexOfFirst { it.getReference<MethodReference>()?.toString() == original.toString() }
                    val hook = (native + 2 until code.size).first {
                        val target = code[it].getReference<MethodReference>()
                        target?.name == "overlayVisible" && target.definingClass.endsWith("/CaptionsInPipPatch;")
                    }
                    assertTrue(native >= 0 && hook - native in 2..7)
                    val decision = code[hook] as FiveRegisterInstruction
                    assertEquals(3, decision.registerCount)
                    assertEquals((code[native + 1] as OneRegisterInstruction).registerA, decision.registerE)
                    assertEquals(Opcode.MOVE_RESULT, code[hook + 1].opcode)
                    if (match in states) {
                        val ctor = code[native - 1] as FiveRegisterInstruction
                        assertEquals(ctor.registerD, decision.registerD)
                        val guards = code.subList(native + 2, hook).filter { it.opcode == Opcode.IF_NEZ }
                        assertEquals(listOf(ctor.registerG, ctor.registerE, ctor.registerF),
                            guards.map { (it as OneRegisterInstruction).registerA })
                        // A host can allow captions even with PiP active. Check that the
                        // PiP branch still applies the upstream veto with the original flag.
                        val pip = code.drop(hook + 1).first {
                            it.getReference<MethodReference>()?.name == "hideInPipState"
                        } as FiveRegisterInstruction
                        assertEquals(ctor.registerG, pip.registerD)
                        assertNotEquals(ctor.registerG, decision.registerE)
                    } else {
                        assertEquals((code[native] as FiveRegisterInstruction).registerD, decision.registerD)
                    }
                }
                if (is_21_41_or_greater) verifyCommonPredicate()
            }
        }
        Patcher(PatcherConfig(File(apk), workspace, validate = true)).use { patcher ->
            patcher += setOf(fixture)
            runBlocking {
                patcher().collect { result -> assertNull(result.exception, result.exception?.stackTraceToString()) }
            }
        }
    }

    // The common predicate allows MINIMIZED. Caption-specific wrappers may subsequently reject it.
    private fun verifyCommonPredicate() {
        val layout = "Lcom/google/android/apps/youtube/app/common/player/overlay/YouTubePlayerOverlaysLayout;"
        val state = PlayerOverlayStateToStringFingerprint.originalClassDef
        val gate = PlayerOverlayVisibilityFingerprint.matchAll().single { it.originalMethod.definingClass == layout }
        val overlayType = gate.instructionMatches[1].methodReference.definingClass
        val base = classDefBy(overlayType).interfaces.single()
        val caption = CaptionsOverlayNameFingerprint.originalClassDef
        fun implements(type: String, target: String): Boolean {
            if (type == target) return true
            if (type.startsWith("Landroid/") || type == "Ljava/lang/Object;") return false
            val owner = classDefBy(type)
            return owner.interfaces.any { implements(it, target) } || owner.superclass?.let { implements(it, target) } == true
        }
        assertTrue(implements(caption.type, base))
        assertFalse(implements(caption.type, overlayType), "The view is wrapped before the visibility decision")
        val defaults = Fingerprint(returnType = "Z", parameters = listOf(state.type), filters = listOf(
            methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf(state.type), returnType = "Z"),
        )).matchAll().filter { match ->
            overlayType in match.originalClassDef.interfaces && match.originalClassDef.methods.any {
                it.name == "<init>" && it.parameterTypes == listOf(base)
            }
        }
        val adapter = defaults.single()
        val registration = Fingerprint(definingClass = layout, returnType = "V",
            parameters = listOf(base, "Landroid/view/View;"), filters = listOf(
                opcode(Opcode.INSTANCE_OF),
                methodCall(name = "<init>", parameters = listOf(base)),
                methodCall(smali = "Ljava/util/List;->add(Ljava/lang/Object;)Z"),
            ))
        val registered = registration.instructionMatches
        assertEquals(overlayType, registered[0].instruction
            .getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()!!.type)
        val wrapper = registered[1].methodReference.definingClass
        val defaultConstructor = Fingerprint(definingClass = wrapper, name = "<init>",
            parameters = listOf(base), filters = listOf(methodCall(
                definingClass = adapter.classDef.type, name = "<init>", parameters = listOf(base),
            )))
        assertEquals(1, defaultConstructor.matchAll().size)
        val forward = Fingerprint(definingClass = wrapper, returnType = "Z", parameters = listOf(state.type),
            filters = listOf(fieldAccess(opcode = Opcode.IGET_OBJECT, type = overlayType),
                methodCall(reference = gate.instructionMatches[1].methodReference)))
        val receiver = forward.instructionMatches[0].getInstruction<TwoRegisterInstruction>()
        val invoke = forward.instructionMatches[1].getInstruction<FiveRegisterInstruction>()
        assertEquals(receiver.registerA, invoke.registerC)
        assertEquals(forward.method.p0Register + 1, invoke.registerD)
        val call = adapter.instructionMatches.single().methodReference
        val policy = classDefBy(call.definingClass).methods.single {
            it.name == call.name && it.parameterTypes == call.parameterTypes && it.returnType == call.returnType
        }
        val constructor = state.methods.single { it.name == "<init>" && it.parameterTypes.size == 4 }
        val fields = constructor.implementation!!.instructions.mapNotNull {
            val store = it as? TwoRegisterInstruction ?: return@mapNotNull null
            if (it.opcode !in setOf(Opcode.IPUT_OBJECT, Opcode.IPUT_BOOLEAN) || store.registerB != constructor.p0Register) return@mapNotNull null
            store.registerA - constructor.p0Register - 1 to it.getReference<FieldReference>()!!
        }.toMap()
        assertEquals(setOf(0, 1, 2, 3), fields.keys)
        val labels = PlayerOverlayStateToStringFingerprint.instructionMatches.first().instruction
            .getReference<com.android.tools.smali.dexlib2.iface.reference.StringReference>()!!.string.split(';')
        val enum = fields.getValue(labels.indexOf("watchDynamicLayoutState")).type
        fun enumField(name: String): FieldReference = Fingerprint(definingClass = enum, name = "<clinit>", filters = listOf(
            string(name),
            methodCall(name = "<init>", parameters = listOf("Ljava/lang/String;", "I"), location = MatchAfterWithin(4)),
            fieldAccess(opcode = Opcode.SPUT_OBJECT, type = enum, location = MatchAfterImmediately()),
        )).instructionMatches.last().fieldReference
        fun evaluate(name: String, inline: Boolean = false, pip: Boolean = false): Boolean {
            val values = fields.mapValues { (index, _) ->
                when (labels[index]) {
                    "watchDynamicLayoutState" -> enumField(name)
                    "isInlineActive" -> if (inline) 1 else 0
                    "isPipActive" -> if (pip) 1 else 0
                    "isVrActive" -> 0
                    else -> error("Unknown native state field")
                }
            }.mapKeys { (index, _) -> fields.getValue(index).toString() }
            return evaluateNativePolicy(policy, values)
        }
        for (name in listOf("MINIMIZED", "MAXIMIZED", "FULLSCREEN")) assertTrue(evaluate(name), name)
        for (name in listOf("DISMISSED", "HIDDEN")) assertFalse(evaluate(name), name)
        assertFalse(evaluate("MINIMIZED", inline = true))
        assertFalse(evaluate("MINIMIZED", pip = true))
        // Both actual attachment paths must call this native gate before removing/adding a View.
        for ((result, params, addParams) in listOf(
            Triple("V", listOf(overlayType, "Landroid/view/View;"), listOf("Landroid/view/View;", "Landroid/view/ViewGroup\$LayoutParams;")),
            Triple("I", listOf(overlayType, "Landroid/view/View;", "Landroid/view/View;", "I"), listOf("Landroid/view/View;", "I", "Landroid/view/ViewGroup\$LayoutParams;")),
        )) {
            val attach = Fingerprint(definingClass = layout, returnType = result, parameters = params, filters = listOf(
                methodCall(reference = gate.originalMethod),
                methodCall(name = "removeView", parameters = listOf("Landroid/view/View;")),
                methodCall(name = "addView", parameters = addParams),
            ))
            assertEquals(1, attach.matchAll().size)
        }
    }

    // Execute only the small, side-effect-free native predicate. Unknown instructions fail the test.
    private fun evaluateNativePolicy(method: Method, fields: Map<String, Any>): Boolean {
        assertTrue(AccessFlags.STATIC.isSet(method.accessFlags))
        val code = method.implementation!!.instructions.toList()
        val registers = mutableMapOf<Int, Any>(method.implementation!!.registerCount - 1 to fields)
        var address = 0
        val addresses = code.map { address.also { _ -> address += it.codeUnits } }
        var pc = 0
        repeat(code.size * 2) {
            val instruction = code[pc]
            fun jump(): Int = addresses.indexOf(addresses[pc] + (instruction as OffsetInstruction).codeOffset).also { assertTrue(it >= 0) }
            when (instruction.opcode) {
                Opcode.IGET_OBJECT, Opcode.IGET_BOOLEAN -> {
                    val read = instruction as TwoRegisterInstruction
                    assertEquals(fields, registers[read.registerB])
                    registers[read.registerA] = fields.getValue(instruction.getReference<FieldReference>().toString())
                }
                Opcode.SGET_OBJECT -> registers[(instruction as OneRegisterInstruction).registerA] = instruction.getReference<FieldReference>()!!
                Opcode.IF_EQ -> {
                    val test = instruction as TwoRegisterInstruction
                    if (registers[test.registerA] == registers[test.registerB]) { pc = jump(); return@repeat }
                }
                Opcode.IF_NEZ -> if (registers[(instruction as OneRegisterInstruction).registerA] != 0) { pc = jump(); return@repeat }
                Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32 -> { pc = jump(); return@repeat }
                Opcode.CONST_4 -> registers[(instruction as OneRegisterInstruction).registerA] = (instruction as NarrowLiteralInstruction).narrowLiteral
                Opcode.RETURN -> return registers[(instruction as OneRegisterInstruction).registerA] == 1
                else -> error("Unsupported native policy instruction: ${instruction.opcode}")
            }
            pc++
        }
        error("Native visibility predicate did not return")
    }
}
