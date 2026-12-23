/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.command

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.shared.misc.fix.proto.addSerializedCommandResolver
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.youtube.interaction.downloads.ResolveCommandFingerprint

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/shared/CommandResolvers;"
private const val COMMAND_RESOLVER_INTERFACE =
    $$"Lapp/morphe/extension/music/shared/CommandResolvers$CommandResolver;"

internal val commandResolverHookPatch = patch(
    description = "Gives the extension the command resolvers of the app, to run serialized commands with."
) {
    dependsOn(
        sharedExtensionPatch,
        fixProtoLibraryPatch
    )

    execute {
        ResolveCommandFingerprint.let {
            val resolveMethod = it.method

            it.addSerializedCommandResolver(COMMAND_RESOLVER_INTERFACE, "patch_resolveCommand")

            resolveMethod.addInstruction(
                0,
                "invoke-static { p0 }, $EXTENSION_CLASS->setCommandResolver($COMMAND_RESOLVER_INTERFACE)V"
            )
        }
    }
}
