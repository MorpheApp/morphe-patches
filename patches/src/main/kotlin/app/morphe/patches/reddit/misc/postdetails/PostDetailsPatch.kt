/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7236
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.postdetails

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.misc.extension.sharedExtensionPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/PostDetailsPatch;"
private const val POST_SOURCE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/PostDetailsPatch$PostSource;"

private const val POST_COMPLETION_CLASS =
    $$"Lapp/morphe/extension/reddit/patches/PostDetailsPatch$PostCompletion;"

private const val CONTINUATION_IMPL = "Lkotlin/coroutines/jvm/internal/ContinuationImpl;"

private const val COROUTINE_SINGLETONS = "Lkotlin/coroutines/intrinsics/CoroutineSingletons;"

/**
 * Loads the full posts of a modern feed before the feed is shown, for the filters.
 */
internal val postDetailsPatch = patch {
    dependsOn(sharedExtensionPatch, versionCheckPatch)

    execute {
        // Older versions keep filtering with only the data of the feed.
        if (!is_2026_24_0_or_greater) return@execute

        // The coroutine state of the request has the data source and the continuation as parameters.
        val stateConstructor = PostsByIdsStateConstructorFingerprint.method
        val stateType = stateConstructor.definingClass
        val (sourceType, continuationType) = stateConstructor.parameterTypes.map { it.toString() }

        val sourceClass = mutableClassDefBy(sourceType)
        val request = sourceClass.methods.single {
            val parameters = it.parameterTypes.map { type -> type.toString() }
            it.returnType == "Ljava/lang/Object;" &&
                    parameters.size >= 2 &&
                    parameters.first() == "Ljava/util/ArrayList;" &&
                    parameters.last() == CONTINUATION_IMPL &&
                    parameters.subList(1, parameters.lastIndex).all { type -> type == "Z" }
        }

        // Reddit renames the Kotlin Continuation interface.
        mutableClassDefBy(POST_COMPLETION_CLASS).interfaces.add(continuationType)

        // All flags of the request stay off. The number of flags depends on the app version.
        val flagCount = request.parameterTypes.size - 2
        val stateRegister = flagCount + 2
        val flags = (2 until stateRegister).joinToString("\n") { "const/4 v$it, 0x0" }

        sourceClass.addPatchInterface(
            POST_SOURCE_INTERFACE,
            "patch_fetchPosts",
            """
                move-object/from16 v0, p0
                move-object/from16 v1, p2
                check-cast v1, $continuationType
                new-instance v$stateRegister, $stateType
                invoke-direct { v$stateRegister, v0, v1 }, $stateType-><init>($sourceType$continuationType)V
                move-object/from16 v1, p1
                $flags
                invoke-virtual/range { v0 .. v$stateRegister }, $request
                move-result-object v0
                sget-object v1, $COROUTINE_SINGLETONS->COROUTINE_SUSPENDED:$COROUTINE_SINGLETONS
                if-ne v0, v1, :completed
                const/4 v0, 0x1
                return v0
                :completed
                const/4 v0, 0x0
                return v0
            """
        )

        sourceClass.methods.filter { it.name == "<init>" }.forEach { constructor ->
            constructor.findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                constructor.addInstruction(
                    index,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->setPostSource($POST_SOURCE_INTERFACE)V"
                )
            }
        }
    }
}
