/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.dex.SdkDexVerifier
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.youtube.layout.player.fullscreen.YouTubePlayerViewOnLayoutFingerprint
import app.morphe.patches.youtube.layout.player.fullscreen.fullscreenVideoScalePatch
import app.morphe.patches.youtube.misc.playservice.is_21_10_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_46_or_greater
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CaptionViewportPatchTest {
    @Test
    fun `captions preserve parser and extension DEX contracts`(@TempDir workspace: File) {
        val apkPath = System.getProperty("captionsApk")
        assumeTrue(!apkPath.isNullOrBlank()) { "Pass -PcaptionsApk=/absolute/path/to/stock-youtube.apk" }
        val sdk = File(requireNotNull(System.getenv("ANDROID_HOME")) { "Set ANDROID_HOME for DEX validation" })
        val fixture = patch {
            dependsOn(captionsPatch)
            // The YouTube extension references the optional assistant extension.
            extendWith("extensions/assistant.mpe")
            execute {
                val extension = "Lapp/morphe/extension/youtube/patches/captions/"
                if (is_21_23_or_greater) {
                    // A single literal can feed two independent flag reads in the text builder.
                    val storage = if (is_21_46_or_greater) LazyCaptionTextFlagFingerprint else LinkedCaptionTextFlagFingerprint
                    val flag = if (is_21_46_or_greater) LAZY_CAPTION_TEXT_FLAG else LINKED_CAPTION_TEXT_FLAG
                    val code = storage.method.implementation!!.instructions.toList()
                    val literal = code.indexOfFirst { (it as? WideLiteralInstruction)?.wideLiteral == flag }
                    assertTrue(literal >= 0)
                    val reads = code.indices.drop(literal + 1).takeWhile {
                        code[it].opcode != Opcode.CONST_WIDE_32 && code[it].opcode != Opcode.INVOKE_DIRECT &&
                            code[it].opcode != Opcode.INVOKE_DIRECT_RANGE
                    }.filter {
                        code[it].opcode == Opcode.MOVE_RESULT &&
                            ((code[it - 1] as? ReferenceInstruction)?.reference as? MethodReference)?.name != "useLazyCaptionText"
                    }
                    assertTrue(reads.isNotEmpty(), "Missing caption storage read")
                    for (read in reads) {
                        val hook = code[read + 1] as ReferenceInstruction
                        assertEquals("useLazyCaptionText", (hook.reference as MethodReference).name)
                        val original = (code[read] as OneRegisterInstruction).registerA
                        assertEquals(listOf(original), hook.registersUsed.toList())
                        assertEquals(Opcode.MOVE_RESULT, code[read + 2].opcode)
                        assertEquals(original, (code[read + 2] as OneRegisterInstruction).registerA)
                    }
                }
                if (is_21_15_or_greater) {
                    val retry = Fingerprint(filters = listOf(methodCall(
                        name = "restoreAfterLayoutMismatch", definingClass = "${extension}StableCaptionBlocks;",
                    ))).method
                    assertEquals("onMeasure", retry.name)
                    // Disabled: the stock body runs exactly once and returns before any Morphe layout work.
                    fun checkBypass(method: com.android.tools.smali.dexlib2.iface.Method, nativeBody: String) {
                        val code = method.implementation!!.instructions.take(4)
                        assertEquals(CAPTIONS_ACTIVE, (code[0] as ReferenceInstruction).reference.toString())
                        assertEquals(Opcode.IF_NEZ, code[1].opcode)
                        assertEquals(nativeBody, ((code[2] as ReferenceInstruction).reference as MethodReference).name)
                        assertEquals(Opcode.RETURN_VOID, code[3].opcode)
                    }
                    checkBypass(retry, "patch_measureNativeCaption")
                    val nativeMeasurements = retry.implementation!!.instructions.drop(4).mapNotNull {
                        (it as? ReferenceInstruction)?.reference as? MethodReference
                    }.filter { it.name == "patch_measureNativeCaption" }
                    assertEquals(4, nativeMeasurements.size)
                    val measureCalls = retry.implementation!!.instructions.drop(4).mapNotNull {
                        ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name
                    }
                    assertTrue(measureCalls.indexOf("prepare") in 0 until measureCalls.indexOf("patch_measureNativeCaption"))
                    assertTrue(measureCalls.indexOf("reflow") in measureCalls.indexOf("patch_measureNativeCaption") + 1
                            until measureCalls.indexOf("restoreAfterLayoutMismatch"))
                    assertTrue(nativeMeasurements.all { it == nativeMeasurements.first() })
                    assertEquals(1, retry.implementation!!.instructions.count {
                        val call = (it as? ReferenceInstruction)?.reference as? MethodReference
                        call?.name == "retryPublisherWidth" && call.definingClass == "${extension}CaptionViewportPatch;"
                    })
                    assertEquals(listOf("I", "I"), nativeMeasurements.first().parameterTypes.map(CharSequence::toString))
                    val alternate = Fingerprint(filters = listOf(methodCall(
                        name = "restoreMultiRowAfterMismatch", definingClass = "${extension}NativeCaptionDirection;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }.single().method
                    assertEquals("onMeasure", alternate.name)
                    checkBypass(alternate, "patch_measureNativeDirection")
                    val alternateCalls = alternate.implementation!!.instructions.drop(4).mapNotNull {
                        (it as? ReferenceInstruction)?.reference as? MethodReference
                    }
                    val alternateBodies = alternateCalls.filter { it.name == "patch_measureNativeDirection" }
                    assertEquals(2, alternateBodies.size)
                    assertEquals(alternateBodies.first(), alternateBodies.last())
                    assertEquals(1, alternateCalls.count { it.name == "prepareMultiRow" })
                    assertEquals(1, alternateCalls.count { it.name == "restoreMultiRowAfterMismatch" })
                    // The initial style and Android's live style-change callback both enter this adapter.
                    val baseStyle = "${extension}CaptionBaseStyle;"
                    val baseAdapters = Fingerprint(filters = listOf(methodCall(
                        name = "foregroundColor", definingClass = baseStyle,
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    assertTrue(baseAdapters.isNotEmpty(), "Native style adapter must use Morphe defaults")
                    for (adapter in baseAdapters) {
                        assertEquals("<init>", adapter.method.name)
                        val references = adapter.method.implementation!!.instructions.mapNotNull {
                            (it as? ReferenceInstruction)?.reference
                        }
                        val inputs = references.filterIsInstance<MethodReference>()
                            .filter { it.definingClass == baseStyle }
                        assertTrue(inputs.all { it.parameterTypes.singleOrNull()?.toString() == PLATFORM_CAPTION_STYLE },
                            "The adapter must pass the original Android caption style to the extension")
                        val defaults = inputs.map { it.name }.toSet()
                        assertTrue(defaults.containsAll(setOf("foregroundColor", "backgroundColor", "windowColor",
                            "edgeColor", "edgeType")))
                        assertTrue(references.none {
                            it.toString().startsWith("Landroid/view/accessibility/CaptioningManager\$CaptionStyle;->")
                        }, "All caption style fields must follow the same preference")
                    }
                    for (name in listOf("typeface", "fontScale")) {
                        val readers = Fingerprint(filters = listOf(methodCall(name = name, definingClass = baseStyle)))
                            .matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                        assertTrue(readers.isNotEmpty(), "Missing independent caption default: $name")
                        val inputs = readers.flatMap { reader ->
                            reader.method.implementation!!.instructions.mapNotNull {
                                val method = (it as? ReferenceInstruction)?.reference as? MethodReference
                                if (method?.definingClass == baseStyle && method.name == name)
                                    method.parameterTypes.single().toString() else null
                            }
                        }.toSet()
                        if (name == "fontScale") {
                            assertTrue(readers.any { it.method.name == "onFontScaleChanged" })
                            assertEquals(setOf("Landroid/view/accessibility/CaptioningManager;", "F"), inputs)
                        } else assertEquals(setOf(PLATFORM_CAPTION_STYLE), inputs)
                    }
                    val widthHooks = Fingerprint(filters = listOf(methodCall(
                        name = "desiredWidth", definingClass = "${extension}NativeCaptionDirection;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    assertEquals(1, widthHooks.size, "Only the native row width method is adapted")
                    val nativePlacement = Fingerprint(filters = listOf(methodCall(
                        name = "useWebPublisherPlacement", definingClass = "${extension}CaptionPosition;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }.single().method
                    val positionCalls = nativePlacement.implementation!!.instructions.mapNotNull {
                        (it as? ReferenceInstruction)?.reference as? MethodReference
                    }.filter { it.definingClass == "${extension}CaptionViewportPolicy;" }
                    assertEquals(2, positionCalls.count { it.name == "publisherWebInset" })
                    assertEquals(2, positionCalls.count { it.name == "publisherWebSafeSize" })
                    val policyHooks = Fingerprint(filters = listOf(methodCall(
                        name = "isParsingProtectedTrack", definingClass = "${extension}PublisherCaptionPolicy;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    assertEquals(1, policyHooks.size, "Only native cue settings capture publisher ownership")
                    val sizeHooks = Fingerprint(filters = listOf(methodCall(
                        name = "scaleFontSize", definingClass = "${extension}CaptionViewportPatch;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    assertEquals(2, sizeHooks.size, "Regular and overriding window setters")
                    for (hook in sizeHooks) {
                        val sizeCall = hook.method.implementation!!.instructions.mapNotNull {
                            (it as? ReferenceInstruction)?.reference as? MethodReference
                        }.single { it.name == "scaleFontSize" && it.definingClass == "${extension}CaptionViewportPatch;" }
                        assertEquals(listOf("Landroid/view/View;", "F"), sizeCall.parameterTypes.map(CharSequence::toString))
                    }
                    val contours = Fingerprint(filters = listOf(methodCall(
                        name = "roundedLine", definingClass = "${extension}NativeCaptionFormatting;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    assertEquals(listOf("onLayout"), contours.map { it.method.name })
                    val fontHooks = Fingerprint(filters = listOf(methodCall(
                        name = "publisherFontSize", definingClass = "${extension}CaptionViewportPatch;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    assertEquals(1, fontHooks.size, "Publisher font must be corrected before the native setter")
                    assertEquals(nativePlacement.definingClass, fontHooks.single().method.definingClass)
                    println("Minimal presenter font hook on ${packageMetadata.versionName}: ${fontHooks.size}")
                    val reservationGetters = listOf("patch_getCaptionLeftReservation", "patch_getCaptionRightReservation").map { name ->
                        Fingerprint(definingClass = nativePlacement.definingClass, name = name,
                            returnType = "I", parameters = emptyList()).matchAllOrNull().orEmpty().size
                    }
                    assertEquals(listOf(1, 1), reservationGetters, "Recognized native left/right reservations")
                    println("Native reservation getters on ${packageMetadata.versionName}: ${reservationGetters.sum()}")

                    // A flag getter may be outside the presenter. Both behaviors must be protected.
                    fun hostCalls(owner: String, name: String) = Fingerprint(filters = listOf(methodCall(
                        name = name, definingClass = "${extension}$owner;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    val basePresenter = hostCalls("StableCaptionBlocks", "centerBlocks").single().method
                    for ((guard, target) in listOf(
                        "preservePublisherAnchor" to nativePlacement,
                        "preserveSinglePublisherPlacement" to basePresenter,
                    )) {
                        val override = hostCalls("CaptionPosition", guard).single().method
                        val body = override.implementation!!.instructions
                        assertEquals(guard, ((body[0] as ReferenceInstruction).reference as MethodReference).name)
                        assertEquals(Opcode.IF_EQZ, body[2].opcode)
                        assertEquals(Opcode.INVOKE_SUPER_RANGE, body[3].opcode)
                        val call = (body[3] as ReferenceInstruction).reference as MethodReference
                        assertEquals(target.toString(), call.toString())
                        assertEquals(override.name, call.name)
                        assertEquals(override.parameterTypes.map(CharSequence::toString),
                            call.parameterTypes.map(CharSequence::toString))
                        assertEquals(Opcode.RETURN_VOID, body[4].opcode)
                    }
                    val contour = hostCalls("NativeCaptionFormatting", "roundedLine").single().method
                    assertEquals(CaptionRowLayoutFingerprint.classDef.type, contour.definingClass)
                    assertEquals("onLayout", contour.name)
                    val windows = hostCalls("CaptionViewportPatch", "scaleFontSize")
                    assertEquals(2, windows.map { it.method.definingClass }.distinct().size,
                        "The regular and alternate windows must both resolve the user scale")
                    val worker = hostCalls("StableCaptionBlocks", "preview").single().method
                    assertEquals("run", worker.name)
                    val sampler = CaptionSamplerFingerprint.method
                    val calls = worker.implementation!!.instructions.mapNotNull {
                        (it as? ReferenceInstruction)?.reference as? MethodReference
                    }
                    assertEquals(1, calls.count { it.toString() == sampler.toString() },
                        "The range sampler must retain committed playback behavior")
                    assertEquals(if (is_21_30_or_greater) 1 else 0,
                        hostCalls("AutoCaptionsPatch", "ignoreMuteSelection").size)
                    val history = hostCalls("NativeCaptionFormatting", "appendStyledCaption")
                    assertEquals(if (is_21_46_or_greater) 1 else 0, history.size)
                    if (is_21_46_or_greater) {
                        val append = history.single().method
                        assertEquals(LazyCaptionTextFlagFingerprint.classDef.type, append.definingClass)
                        assertEquals(2, append.implementation!!.instructions.count {
                            ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == "appendStyledCaption"
                        }, "Both equal-time and advancing-time appends must preserve styling")
                    }
                    val replacement = Fingerprint(
                        definingClass = "${extension}StableCaptionBlocks;",
                        name = "replace",
                    ).method
                    assertTrue(replacement.implementation!!.instructions.none {
                        val call = (it as? ReferenceInstruction)?.reference as? MethodReference
                        call?.name == "isEmpty" && call.definingClass in setOf(
                            "Landroid/text/SpannableStringBuilder;", "Ljava/lang/CharSequence;",
                        )
                    }, "Translated text replacement must work on Android 13")
                }
                val menuInstalled = Fingerprint(
                    definingClass = "${extension}CaptionMenu;", name = "menuPresentationPatched",
                ).method.implementation!!.instructions.first() as WideLiteralInstruction
                val hasMenu = menuInstalled.wideLiteral != 0L
                assertEquals(is_21_15_or_greater, hasMenu, "Watch community menu")
                for (name in listOf("bindWatchEntry", "openCommunityWithoutNativeTracks", "onDialog", "addToggle")) {
                    val calls = Fingerprint(filters = listOf(methodCall(
                        name = name, definingClass = "${extension}CaptionMenu;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    if (hasMenu && name == "addToggle") {
                        assertTrue(calls.size in 1..2, "Expected a direct list for the editor footer")
                    } else {
                        assertEquals(if (hasMenu) 1 else 0, calls.size,
                            "Watch hooks must be installed as one capability: $name")
                    }
                    if (hasMenu && name == "bindWatchEntry") {
                        val site = calls.single()
                        val call = site.instructionMatches.single()
                        val instructions = site.method.implementation!!.instructions
                        assertEquals("Z", call.methodReference.returnType)
                        assertEquals(Opcode.MOVE_RESULT, instructions[call.index + 1].opcode)
                        assertEquals(Opcode.IF_EQZ, instructions[call.index + 2].opcode,
                            "Disabled community captions must leave the native update reachable")
                    }
                }
                println("Watch menu capability on ${packageMetadata.versionName}: $hasMenu")
                val sheetBind = Fingerprint(filters = listOf(methodCall(name = "onSheetRows",
                    definingClass = "${extension}CaptionMenu;"))).matchAllOrNull().orEmpty()
                    .filterNot { it.classDef.type.startsWith(extension) }
                val sheetRead = Fingerprint(name = "patch_captionSheetRenderer", returnType = "[B")
                    .matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                assertEquals(if (is_21_15_or_greater) 1 else 0, sheetBind.size, "Captions sheet binder")
                assertEquals(sheetBind.size, sheetRead.size, "Each binder needs its own row reader")
                if (is_21_15_or_greater) {
                    val binder = sheetBind.single().method
                    assertEquals(listOf("Ljava/util/List;", "Landroid/support/v7/widget/RecyclerView;"),
                        binder.parameterTypes.take(2).map(CharSequence::toString))
                    val first = binder.implementation!!.instructions.first() as
                        com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
                    assertEquals(2, first.registerCount)
                    assertEquals(binder.implementation!!.registerCount -
                            com.android.tools.smali.dexlib2.util.MethodUtil.getParameterRegisterCount(binder),
                        first.startRegister)
                }
                val legacy = "${extension}LegacyCaptionPen;"
                val restores = Fingerprint(filters = listOf(methodCall(name = "restore", definingClass = legacy)))
                    .matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                val appearance = Fingerprint(
                    definingClass = "${extension}CaptionAppearanceStyle;",
                    name = "isPatchIncluded",
                ).method.implementation!!.instructions.first() as WideLiteralInstruction
                val publisherCapability = appearance.wideLiteral == 1L
                println("Publisher caption capability on ${packageMetadata.versionName}: $publisherCapability")
                val sizeHooks = Fingerprint(filters = listOf(methodCall(name = "applyPublisherSize",
                    definingClass = "${extension}NativeCaptionFormatting;"))).matchAllOrNull().orEmpty()
                    .filterNot { it.classDef.type.startsWith(extension) }
                assertEquals(if (publisherCapability) 1 else 0, sizeHooks.size)
                for (hook in sizeHooks) {
                    val instructions = hook.method.implementation!!.instructions.toList()
                    val index = instructions.indexOfFirst {
                        ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == "applyPublisherSize"
                    }
                    val size = instructions[index] as com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
                    val script = instructions[index + 1] as com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
                    val pen = instructions[index + 2] as com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
                    assertEquals("applyScriptOffset", ((script as ReferenceInstruction).reference as MethodReference).name)
                    assertEquals("applyPen", ((pen as ReferenceInstruction).reference as MethodReference).name)
                    assertEquals(size.registerC, script.registerC)
                    assertEquals(size.registerC, pen.registerC)
                    assertEquals(size.registerD, pen.registerD)
                    val offset = instructions[index - 1] as com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
                    assertEquals(size.registerD, offset.registerB, "Use the pen owning the native script offset")
                    assertEquals(script.registerD, offset.registerA)
                    assertTrue(instructions.take(index).any {
                        val ref = (it as? ReferenceInstruction)?.reference as? MethodReference
                        ref?.definingClass == "Landroid/text/style/RelativeSizeSpan;" && ref.name == "<init>"
                    }, "Replace the already-created Rich size span before applying the script offset")
                }
                println("Web publisher size hook on ${packageMetadata.versionName}: ${sizeHooks.size}")
                assertEquals(is_21_15_or_greater, publisherCapability, "Publisher appearance")
                val edgeHooks = Fingerprint(filters = listOf(methodCall(name = "readPublisherEdgeColor",
                    definingClass = "${extension}NativeCaptionFormatting;"))).matchAllOrNull().orEmpty()
                    .filterNot { it.classDef.type.startsWith(extension) }
                assertEquals(if (publisherCapability) 1 else 0, edgeHooks.size,
                    "Resolved edge colors must be assigned in the native pen parser")
                println("Publisher edge color hook on ${packageMetadata.versionName}: ${edgeHooks.size}")
                val outlines = Fingerprint(filters = listOf(methodCall(name = "drawCaptionLayout",
                    definingClass = "${extension}CaptionAppearanceStyle;"))).matchAllOrNull().orEmpty()
                    .filterNot { it.classDef.type.startsWith(extension) }
                assertEquals(if (publisherCapability) 1 else 0,
                    outlines.size)
                run {
                    val selector = "${extension}DarkTextCaptionPair;"
                    val enabled = (Fingerprint(definingClass = selector, name = "isPatchIncluded")
                        .method.implementation!!.instructions.first() as WideLiteralInstruction).wideLiteral != 0L
                    assertEquals(is_21_15_or_greater, enabled, "Transparent caption pairs")
                    println("Transparent caption capability on ${packageMetadata.versionName}: $enabled")
                    if (is_21_15_or_greater) {
                        val sampler = mutableClassDefBy(CaptionSamplerFingerprint.originalClassDef.type)
                            .methods.single { it.name == "patch_getOriginalCaptions" }
                        val count = sampler.implementation!!.instructions.count {
                            val ref = (it as? ReferenceInstruction)?.reference as? MethodReference
                            ref?.definingClass == selector && ref.name == "sampleText"
                        }
                        assertEquals(if (enabled) 2 else 0, count, "Visible and reserved text must use the same compatibility selection")
                    } else {
                        assertTrue(!enabled, "Legacy hosts keep the stock sampler")
                        assertTrue(Fingerprint(name = "patch_getOriginalCaptions")
                            .matchAllOrNull().orEmpty().none { !it.classDef.type.startsWith(extension) })
                    }
                    val bind = Fingerprint(filters = listOf(methodCall(name = "bind", definingClass = selector)))
                        .matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    assertEquals(if (enabled) 1 else 0, bind.size, "Attach source evidence to the native history once")
                }
                if (publisherCapability) {
                    val penSize = Fingerprint(
                        name = "patch_getCaptionSize",
                        returnType = "I",
                        parameters = emptyList(),
                    ).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    assertEquals(1, penSize.size, "Legacy must receive the stock sz pen field")
                    val publisherCue = Fingerprint(name = "patch_hasPublisherPlacement",
                        returnType = "Z", parameters = emptyList()).matchAllOrNull().orEmpty()
                        .filterNot { it.classDef.type.startsWith(extension) }
                    assertEquals(1, publisherCue.size, "Publisher placement must reach the native cue")
                    val hook = restores.single()
                    val call = hook.instructionMatches.single().methodReference
                    assertEquals(listOf("Ljava/lang/CharSequence;"), call.parameterTypes.map(CharSequence::toString))
                    assertEquals("Ljava/lang/CharSequence;", call.returnType)
                    val cue = CaptionCueToStringFingerprint
                    val nativeCue = mutableClassDefBy(cue.originalClassDef.type)
                    val sameRowPlacement = nativeCue.methods.single { it.name == "patch_hasSameWindowRowPlacement" }
                    assertEquals(listOf("Ljava/lang/Object;"),
                        sameRowPlacement.parameterTypes.map(CharSequence::toString))
                    assertEquals("Z", sameRowPlacement.returnType)
                    val fields = sameRowPlacement.implementation!!.instructions.mapNotNull {
                        (it as? ReferenceInstruction)?.reference
                    }.map(Any::toString)
                    val placement = CaptionSettingsPlacementFingerprint.instructionMatches.take(5).map {
                        it.fieldReference.toString()
                    }
                    assertEquals(2, fields.count { it == placement[0] })
                    assertEquals(2, fields.count { it == placement[4] })
                    assertTrue(fields.none { it in placement.subList(1, 4) },
                        "Row reuse must ignore outer coordinates and visibility")
                    listOf("patch_getOriginalCaptionVisible", "patch_getOriginalCaptionFull")
                        .forEachIndexed { index, getter ->
                            val method = nativeCue.methods.single { it.name == getter }
                            val read = method.implementation!!.instructions.first() as ReferenceInstruction
                            assertEquals(cue.instructionMatches[index + 2].fieldReference.toString(),
                                read.reference.toString())
                        }
                    val reuse = Fingerprint(filters = listOf(methodCall(name = "canReuseCue",
                        definingClass = "${extension}NativeCaptionFormatting;"))).matchAllOrNull().orEmpty()
                    assertEquals(2, reuse.size, "Both native presenters must check the bound cue")
                } else {
                    assertTrue(restores.isEmpty(), "The stock legacy parser must remain in place")
                }
            }
        }
        Patcher(PatcherConfig(File(apkPath), workspace, verifier = SdkDexVerifier(sdk), validate = true)).use { patcher ->
            patcher += setOf(fixture)
            runBlocking {
                patcher().collect { result ->
                    assertNull(result.exception, result.exception?.stackTraceToString())
                }
            }
            patcher.get()
        }
    }

    @Test
    fun `watch layouts publish video geometry and preserve the native font floor`(@TempDir workspace: File) {
        val apkPath = System.getProperty("captionsApk")
        assumeTrue(!apkPath.isNullOrBlank()) {
            "Pass -PcaptionsApk=/absolute/path/to/stock-youtube.apk"
        }
        val fixture = patch {
            dependsOn(captionViewportPatch, fullscreenVideoScalePatch)
            execute {
                if (is_21_10_or_greater) {
                    val fontMethod = CaptionFontSizeFingerprint.method.implementation!!.instructions.toList()
                    val minimumIndex = fontMethod.indexOfFirst {
                        (it as? WideLiteralInstruction)?.wideLiteral == 13.0f.toRawBits().toLong()
                    }
                    assertTrue(minimumIndex >= 0)
                    assertEquals(Opcode.CMPG_FLOAT, fontMethod[minimumIndex + 1].opcode)
                } else {
                    val height = Fingerprint(filters = listOf(methodCall(name = "normalizeHeight",
                        definingClass = "Lapp/morphe/extension/youtube/patches/captions/CaptionViewportPatch;")))
                    assertTrue(height.matchAllOrNull().orEmpty().all { it.classDef.type.startsWith("Lapp/morphe/") })
                }

                val fingerprint = YouTubePlayerViewOnLayoutFingerprint
                fingerprint.clearMatch()
                val instructions = fingerprint.method.implementation!!.instructions.toList()
                val exits = instructions.indices.filter { instructions[it].opcode == Opcode.RETURN_VOID }
                assertTrue(exits.isNotEmpty())
                exits.forEach { exit ->
                    val callbacks = instructions.subList(0, exit).asReversed()
                        .takeWhile { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
                        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
                        .filter { it.name == "onPlayerViewLayout" }
                        .map { it.definingClass.substringAfterLast('/') }
                    val expected = if (is_21_15_or_greater) setOf("CaptionViewportPatch;", "FullscreenVideoScalePatch;")
                        else setOf("FullscreenVideoScalePatch;")
                    assertEquals(expected, callbacks.toSet())
                    assertEquals(expected.size, callbacks.size)
                }
            }
        }

        Patcher(PatcherConfig(File(apkPath), workspace, validate = true)).use { patcher ->
            patcher += setOf(fixture)
            runBlocking {
                patcher().collect { result ->
                    assertNull(result.exception, result.exception?.stackTraceToString())
                }
            }
        }
    }
}
