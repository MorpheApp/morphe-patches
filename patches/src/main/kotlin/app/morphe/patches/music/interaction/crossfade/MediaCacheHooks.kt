/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.findInstructionIndicesReversedOrThrow
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction

private const val MEDIA_TAP_CLASS = "$EXTENSION_PACKAGE/MediaTap;"
private const val APP_CACHE_CLASS = "$EXTENSION_PACKAGE/AppCache;"
private const val APP_CACHE_SOURCE_INTERFACE = $$"$$EXTENSION_PACKAGE/AppCache$Source;"

// media cache's encrypting sink and decrypting source
internal fun hookMediaCache() {
    val dataSpecType = CacheSinkOpenFingerprint.originalMethod.parameterTypes.first().toString()
    val dataSpec = classDefBy(dataSpecType)
    val keyField = Fingerprint(
        definingClass = dataSpecType,
        name = "<init>",
        filters = listOf(
            fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/util/Map;"),
            fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/lang/String;")
        )
    ).instructionMatches.last().fieldReference
    val positionField = dataSpec.fields.single { field ->
        !field.isStatic() && field.type == "J" && field.annotations.any { it.type == "Ljava/lang/Deprecated;" }
    }

    val openSinkTap = CacheSinkOpenFingerprint.classDef.addMethod(
        name = "patch_tapOpen",
        parameters = listOf(dataSpecType),
        smali = """
            iget-object v0, p1, $keyField
            iget-wide v1, p1, $positionField
            invoke-static { p0, v0, v1, v2 }, $MEDIA_TAP_CLASS->onWriteOpen(Ljava/lang/Object;Ljava/lang/String;J)V
            return-void
        """
    )
    CacheSinkOpenFingerprint.method.addInstruction(0, "invoke-virtual { p0, p1 }, $openSinkTap")
    CacheSinkWriteFingerprint.method.addInstruction(
        0,
        "invoke-static { p0, p1, p2, p3 }, $MEDIA_TAP_CLASS->onData(Ljava/lang/Object;[BII)V"
    )

    val sourceClass = CacheSourceReadFingerprint.classDef
    val cipherField = CacheSourceReadFingerprint.instructionMatches.first().fieldReference
    val openSourceTap = sourceClass.addMethod(
        name = "patch_tapOpen",
        parameters = listOf(dataSpecType),
        smali = """
            invoke-static { p0 }, $APP_CACHE_CLASS->onSourceOpen(Ljava/lang/Object;)V
            iget-object v0, p0, $cipherField
            iget-object v1, p1, $keyField
            iget-wide v2, p1, $positionField
            invoke-static { v0, v1, v2, v3 }, $MEDIA_TAP_CLASS->onReadOpen(Ljava/lang/Object;Ljava/lang/String;J)V
            return-void
        """
    )
    CacheSourceOpenFingerprint.method.apply {
        findInstructionIndicesReversedOrThrow(opcode(Opcode.RETURN_WIDE)).forEach {
            addInstruction(it, "invoke-virtual { p0, p1 }, $openSourceTap")
        }
    }
    CacheSourceReadFingerprint.let {
        val decrypt = it.instructionMatches.last()
        val (cipher, buffer, offset, count) = decrypt.instruction.registersUsed
        it.method.addInstruction(
            decrypt.index + 1,
            "invoke-static { v$cipher, v$buffer, v$offset, v$count }, " +
                    "$MEDIA_TAP_CLASS->onData(Ljava/lang/Object;[BII)V"
        )
    }

    // sabr player reads its cache by time, a piece at a time as it plays
    val spanReaderConstructor = SabrCacheReadFingerprint.instructionMatches.last().methodReference
    val spanReader = mutableClassDefBy(spanReaderConstructor.definingClass)
    val getCaches = spanReader.addMethod(
        name = "patch_caches",
        returnType = "Ljava/util/Set;",
        smali = """
            iget-object v0, p0, ${spanReader.fields.single { !it.isStatic() && it.type == "Ljava/util/Set;" }}
            return-object v0
        """
    )

    val cacheType = SabrCacheCheckFingerprint.instructionMatches.last().getInstruction<ReferenceInstruction>().reference.toString()
    val getKeys = Fingerprint(
        definingClass = cacheType,
        returnType = "Ljava/util/Set;",
        parameters = listOf()
    ).originalMethod

    val sourceConstructor = CacheSourceConstructorFingerprint.originalMethod
    val upstreamType = sourceConstructor.parameterTypes[1].toString()
    val upstreamField = sourceClass.fields.single { !it.isStatic() && it.type == upstreamType }
    val secretField = sourceClass.fields.single { !it.isStatic() && it.type == "[B" }
    val dataSpecConstructor = Fingerprint(
        definingClass = dataSpecType,
        name = "<init>",
        parameters = listOf("Landroid/net/Uri;", "J", "J", "Ljava/lang/String;")
    ).originalMethod

    sourceClass.apply {
        addPatchInterface(
            APP_CACHE_SOURCE_INTERFACE,
            "patch_readsPlayerCache",
            """
                iget-object v0, p0, $upstreamField
                instance-of v0, v0, ${spanReader.type}
                return v0
            """
        )
        addPatchInterface(
            APP_CACHE_SOURCE_INTERFACE,
            "patch_caches",
            """
                iget-object v0, p0, $upstreamField
                check-cast v0, ${spanReader.type}
                invoke-virtual { v0 }, $getCaches
                move-result-object v0
                return-object v0
            """
        )
        addPatchInterface(
            APP_CACHE_SOURCE_INTERFACE,
            "patch_keys",
            """
                check-cast p1, $cacheType
                invoke-interface { p1 }, $getKeys
                move-result-object v0
                return-object v0
            """
        )
        addPatchInterface(
            APP_CACHE_SOURCE_INTERFACE,
            "patch_copy",
            """
                iget-object v0, p0, $upstreamField
                check-cast v0, ${spanReader.type}
                invoke-virtual { v0 }, $getCaches
                move-result-object v0
                new-instance v1, ${spanReader.type}
                const v2, 0x10000
                const-string v3, "CrossfadeCacheRead"
                invoke-direct { v1, v0, v2, v3 }, $spanReaderConstructor
                iget-object v0, p0, $secretField
                new-instance v2, $type
                invoke-direct { v2, v0, v1 }, $sourceConstructor
                return-object v2
            """
        )
        addPatchInterface(
            APP_CACHE_SOURCE_INTERFACE,
            "patch_open",
            """
                new-instance v0, $dataSpecType
                sget-object v1, Landroid/net/Uri;->EMPTY:Landroid/net/Uri;
                move-wide v2, p2
                const-wide/16 v4, -0x1
                move-object v6, p1
                invoke-direct/range { v0 .. v6 }, $dataSpecConstructor
                invoke-virtual { p0, v0 }, ${CacheSourceOpenFingerprint.method}
                move-result-wide v0
                return-wide v0
            """
        )
        addPatchInterface(APP_CACHE_SOURCE_INTERFACE, "patch_read", CacheSourceReadFingerprint.method)
        addPatchInterface(APP_CACHE_SOURCE_INTERFACE, "patch_close", CacheSourceCloseFingerprint.method)
    }

}
