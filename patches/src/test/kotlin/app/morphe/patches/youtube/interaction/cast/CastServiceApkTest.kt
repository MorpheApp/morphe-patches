/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7178
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.cast

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.util.getReference
import app.morphe.patches.youtube.misc.gms.microGSupportPatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val REMOTE = "Lcom/google/android/libraries/youtube/mdx/mediaroute/service/RemotePlaybackControlsService;"
private const val HOST = $$"Lapp/morphe/extension/youtube/cast/CastAdFreeService$RemoteHost;"

// Run in separate test classes so the package name and patch state are fresh for each install mode.
private fun patchServices(workspace: File, standard: Boolean): Pair<ClassDef, ClassDef> {
    val apk = System.getProperty("castingApk")
    assumeTrue(!apk.isNullOrBlank()) { "Pass -PcastingApk=/path/to/stock-youtube-21.35.448.apk" }
    Patcher(PatcherConfig(File(apk), workspace, validate = true)).use { patcher ->
        patcher += if (standard) setOf(castingPatch, microGSupportPatch) else setOf(castingPatch)
        runBlocking {
            patcher().collect { result -> result.exception?.let { throw it } }
        }
        // The hook runs in finalize. Read the emitted DEX so the test also covers the install-mode gate.
        val classes = patcher.get().dexFiles.flatMap { dex ->
            dex.stream.buffered().use { stream ->
                DexBackedDexFile.fromInputStream(Opcodes.getDefault(), stream).classes.filter {
                    it.type == REMOTE || it.type == EXTENSION_SERVICE_CLASS
                }
            }
        }.associateBy { it.type }
        return classes.getValue(REMOTE) to classes.getValue(EXTENSION_SERVICE_CLASS)
    }
}

private fun ClassDef.code(name: String) = methods.single { it.name == name }.implementation!!.instructions.toList()

class CastServiceApkTest {
    @Test
    fun `mounted cast uses the existing remote service and preserves normal starts`(@TempDir workspace: File) {
        val (remote, service) = patchServices(workspace, standard = false)
        val picker = service.code("remoteServiceClass")
        assertEquals(REMOTE, picker.first().getReference<TypeReference>()?.type)
        assertEquals(Opcode.RETURN_OBJECT, picker[1].opcode)
        assertTrue(HOST in remote.interfaces)

        val start = remote.code("onStartCommand")
        assertEquals("$EXTENSION_SERVICE_CLASS->onRemoteStartCommand(Landroid/app/Service;Landroid/content/Intent;II)I",
            start.first().getReference<MethodReference>().toString())
        assertEquals(Opcode.IF_GEZ, start[2].opcode)
        assertEquals(Opcode.INVOKE_SUPER, start[3].opcode)
        assertEquals("onStartCommand", start[3].getReference<MethodReference>()?.name)
        assertEquals("$EXTENSION_SERVICE_CLASS->onRemoteDestroy(Landroid/app/Service;)V",
            remote.code("onDestroy").first().getReference<MethodReference>().toString())

        // The bridge must change the same controller registration that YouTube sets and clears.
        val setter = remote.code("onCreate").mapNotNull { it.getReference<MethodReference>() }
            .single { it.parameterTypes == listOf("Landroid/app/Service;") && it.returnType == "V" }
        val bridge = remote.code("patch_setRemoteService")
        assertEquals(setter, bridge.mapNotNull { it.getReference<MethodReference>() }.single())
        assertTrue(remote.code("onDestroy").any { it.getReference<MethodReference>() == setter })
    }
}

class CastServiceStandardApkTest {
    @Test
    fun `standard install leaves the remote service untouched`(@TempDir workspace: File) {
        val (remote, service) = patchServices(workspace, standard = true)
        assertFalse(HOST in remote.interfaces)
        assertTrue(remote.methods.none { it.name == "onStartCommand" || it.name == "patch_setRemoteService" })
        assertTrue(service.code("remoteServiceClass").none { it.opcode == Opcode.CONST_CLASS })
    }
}
