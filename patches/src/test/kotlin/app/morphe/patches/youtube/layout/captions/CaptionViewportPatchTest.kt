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
import app.morphe.patcher.dex.DexVerificationException
import app.morphe.patcher.dex.SdkDexVerifier
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import app.morphe.patches.youtube.layout.player.fullscreen.YouTubePlayerViewOnLayoutFingerprint
import app.morphe.patches.youtube.layout.player.fullscreen.fullscreenVideoScalePatch
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import com.android.tools.smali.dexlib2.Opcode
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
        var stockVersion: String? = null
        val fixture = patch {
            dependsOn(captionsPatch)
            // The YouTube extension references the optional assistant extension.
            extendWith("extensions/assistant.mpe")
            execute {
                stockVersion = packageMetadata.versionName
                val extension = "Lapp/morphe/extension/youtube/patches/captions/"
                if (is_21_15_or_greater) {
                    val retry = Fingerprint(filters = listOf(methodCall(
                        name = "restoreAfterLayoutMismatch", definingClass = "${extension}StableCaptionBlocks;",
                    ))).method
                    assertEquals("onMeasure", retry.name)
                    val nativeMeasurements = retry.implementation!!.instructions.mapNotNull {
                        (it as? ReferenceInstruction)?.reference as? MethodReference
                    }.filter { it.name == "patch_measureNativeCaption" }
                    assertEquals(3, nativeMeasurements.size)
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
                    val alternateCalls = alternate.implementation!!.instructions.mapNotNull {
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
                        val defaults = references.filterIsInstance<MethodReference>()
                            .filter { it.definingClass == baseStyle }.map { it.name }.toSet()
                        assertTrue(defaults.containsAll(setOf("foregroundColor", "backgroundColor", "windowColor",
                            "edgeColor", "edgeType")))
                        assertTrue(references.none {
                            it.toString().startsWith("Landroid/view/accessibility/CaptioningManager\$CaptionStyle;->")
                        }, "The native style adapter must not read Android appearance fields")
                    }
                    for (name in listOf("typeface", "fontScale")) {
                        val readers = Fingerprint(filters = listOf(methodCall(name = name, definingClass = baseStyle)))
                            .matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                        assertTrue(readers.isNotEmpty(), "Missing independent caption default: $name")
                        if (name == "fontScale") assertTrue(readers.any { it.method.name == "onFontScaleChanged" },
                            "System font-scale changes must not restore Android appearance")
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
                    assertEquals(1, sizeHooks.size, "All native font sizes use the cue-aware setter")
                    val sizeCall = sizeHooks.single().method.implementation!!.instructions.mapNotNull {
                        (it as? ReferenceInstruction)?.reference as? MethodReference
                    }.single { it.name == "scaleFontSize" && it.definingClass == "${extension}CaptionViewportPatch;" }
                    assertEquals(listOf("Landroid/view/View;", "F"), sizeCall.parameterTypes.map(CharSequence::toString))
                    val fontHooks = Fingerprint(filters = listOf(methodCall(
                        name = "publisherFontSize", definingClass = "${extension}CaptionViewportPatch;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    assertTrue(fontHooks.size <= 1, "Only the native presenter font assignment may be changed")
                    println("Minimal presenter font hook on ${packageMetadata.versionName}: ${fontHooks.size}")
                    val reservationGetters = listOf("patch_getCaptionLeftReservation", "patch_getCaptionRightReservation").map { name ->
                        Fingerprint(definingClass = nativePlacement.definingClass, name = name,
                            returnType = "I", parameters = emptyList()).matchAllOrNull().orEmpty().size
                    }
                    assertEquals(listOf(1, 1), reservationGetters, "Recognized native left/right reservations")
                    println("Native reservation getters on ${packageMetadata.versionName}: ${reservationGetters.sum()}")

                    if (packageMetadata.versionName == "21.30.216") {
                        assertEquals(1, fontHooks.size, "Publisher font must be corrected before the native setter")
                        assertEquals(nativePlacement.definingClass, fontHooks.single().method.definingClass)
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
                val preserveAnchor = Fingerprint(filters = listOf(methodCall(
                    name = "preservePublisherAnchor", definingClass = "${extension}CaptionPosition;",
                ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                assertTrue(preserveAnchor.size <= 1, "Only the Watch placement override may be changed")
                if (packageMetadata.versionName == "21.30.216") {
                    assertEquals(1, preserveAnchor.size, "Watch presenter must retain authored placement")
                    val method = preserveAnchor.single().method
                    val instructions = method.implementation!!.instructions
                    assertEquals(Opcode.INVOKE_SUPER_RANGE, instructions[3].opcode)
                    val target = (instructions[3] as ReferenceInstruction).reference as MethodReference
                    assertEquals(method.name, target.name)
                    assertEquals(method.parameterTypes.map(CharSequence::toString),
                        target.parameterTypes.map(CharSequence::toString))
                    assertEquals(Opcode.RETURN_VOID, instructions[4].opcode)
                }
                val menuInstalled = Fingerprint(
                    definingClass = "${extension}CaptionMenu;", name = "menuPresentationPatched",
                ).method.implementation!!.instructions.first() as WideLiteralInstruction
                val hasMenu = menuInstalled.wideLiteral != 0L
                for (name in listOf("bindWatchEntry", "openCommunityWithoutNativeTracks")) {
                    val calls = Fingerprint(filters = listOf(methodCall(
                        name = name, definingClass = "${extension}CaptionMenu;",
                    ))).matchAllOrNull().orEmpty().filterNot { it.classDef.type.startsWith(extension) }
                    assertEquals(if (hasMenu) 1 else 0, calls.size,
                        "Watch hooks must be installed as one capability: $name")
                }
                println("Watch menu capability on ${packageMetadata.versionName}: $hasMenu")
                if (packageMetadata.versionName == "21.30.216") {
                    assertTrue(hasMenu, "Preserve the accepted Watch menu")
                    val gate = Fingerprint(name = "patch_captionOverlayGate", returnType = "Z")
                        .matchAllOrNull().orEmpty()
                    assertEquals(1, gate.size, "Miniplayer must retain the native overlay gate")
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
                if (packageMetadata.versionName in setOf("21.30.216", "21.47.483")) {
                    assertTrue(publisherCapability, "Preserve the accepted publisher contract")
                }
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
                    if (packageMetadata.versionName in setOf("21.30.216", "21.45.90", "21.46.524", "21.47.483")) assertTrue(enabled)
                    println("Transparent caption capability on ${packageMetadata.versionName}: $enabled")
                        val sampler = mutableClassDefBy(CaptionSamplerFingerprint.originalClassDef.type)
                            .methods.single { it.name == "patch_getOriginalCaptions" }
                        val count = sampler.implementation!!.instructions.count {
                            val ref = (it as? ReferenceInstruction)?.reference as? MethodReference
                            ref?.definingClass == selector && ref.name == "sampleText"
                        }
                        assertEquals(if (enabled) 2 else 0, count, "Visible and reserved text must use the same compatibility selection")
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
            try {
                patcher.get()
            } catch (exception: DexVerificationException) {
                // On this stock APK the per-file SDK checks pass, but the shared
                // extension references newer Cronet proxy classes.
                val message = exception.message.orEmpty()
                val issues = message.lineSequence().filter { it.trimStart().matches(Regex("\\d+\\. \\[.*")) }.toList()
                if (stockVersion != "20.26.46" ||
                    !message.startsWith("Cross-DEX class hierarchy verification") ||
                    issues.isEmpty() || issues.any {
                        "Lapp/morphe/extension/shared/patches/NetworkProxyPatch" !in it ||
                            "Lorg/chromium/net/Proxy" !in it
                    }
                ) throw exception
                println("20.26.46 shared Cronet proxy hierarchy findings: ${issues.size}")
            }
        }
    }

    @Test
    fun `watch layouts publish video geometry and preserve the native font floor`(@TempDir workspace: File) {
        val apkPath = System.getProperty("captionsApk")
        assumeTrue(!apkPath.isNullOrBlank()) {
            "Pass -PcaptionsApk=/absolute/path/to/stock-youtube.apk (YouTube 21.23.492 or newer)"
        }
        val fixture = patch {
            dependsOn(captionViewportPatch, fullscreenVideoScalePatch)
            execute {
                val fontMethod = CaptionFontSizeFingerprint.method.implementation!!.instructions.toList()
                val minimumIndex = fontMethod.indexOfFirst {
                    (it as? WideLiteralInstruction)?.wideLiteral == 13.0f.toRawBits().toLong()
                }
                assertTrue(minimumIndex >= 0)
                assertEquals(Opcode.CMPG_FLOAT, fontMethod[minimumIndex + 1].opcode)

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
                    assertEquals(setOf("CaptionViewportPatch;", "FullscreenVideoScalePatch;"), callbacks.toSet())
                    assertEquals(2, callbacks.size)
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
