/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.litho.text

import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.shared.misc.litho.relayout.LithoTextDrawableDrawFingerprint
import app.morphe.patches.shared.misc.litho.relayout.LithoTextDrawableGetTextItemsFingerprint
import app.morphe.patches.youtube.interaction.posttranslate.ComponentHostGetTextContentFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch

private const val EXTENSION_COMPONENT_HOST_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/utils/LithoTextDrawables$ComponentHostInterface;"

private const val EXTENSION_TEXT_DRAWABLE_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/utils/LithoTextDrawables$TextDrawableInterface;"

/**
 * Lets the extension find the text drawables of a Litho host, with where they are drawn,
 * and read or change what they draw.
 */
internal val lithoTextDrawablePatch = patch(
    description = "Adds support to read and change the text drawables of Litho hosts."
) {
    dependsOn(sharedExtensionPatch)

    execute {
        // The text drawables are the mounted contents of the hosts,
        // so the contents are read the same way the host reads their texts.
        ComponentHostGetTextContentFingerprint.let {
            val matches = it.instructionMatches
            val ensureMountItems = matches[0].methodReference
            val mountItemsField = matches[1].fieldReference
            val sizeMethod = matches[2].methodReference
            val valueAtMethod = matches[3].methodReference
            val contentField = matches[4].fieldReference

            it.classDef.apply {
                addPatchInterface(
                    EXTENSION_COMPONENT_HOST_INTERFACE,
                    "patch_getMountedContents",
                    """
                        invoke-virtual { p0 }, $ensureMountItems
                        iget-object v0, p0, $mountItemsField
                        invoke-virtual { v0 }, $sizeMethod
                        move-result v1
                        new-instance v2, Ljava/util/ArrayList;
                        invoke-direct { v2, v1 }, Ljava/util/ArrayList;-><init>(I)V
                        const/4 v3, 0x0
                        :loop
                        if-ge v3, v1, :done
                        invoke-virtual { v0, v3 }, $valueAtMethod
                        move-result-object v4
                        check-cast v4, ${contentField.definingClass}
                        iget-object v4, v4, $contentField
                        invoke-interface { v2, v4 }, Ljava/util/List;->add(Ljava/lang/Object;)Z
                        add-int/lit8 v3, v3, 0x1
                        goto :loop
                        :done
                        return-object v2
                    """
                )
            }
        }

        val textField = LithoTextDrawableGetTextItemsFingerprint.instructionMatches.first().fieldReference
        LithoTextDrawableDrawFingerprint.let {
            val layoutField = it.instructionMatches.first().fieldReference

            it.classDef.apply {
                mapOf(
                    "Layout" to layoutField,
                    "Text" to textField
                ).forEach { (name, field) ->
                    addPatchInterface(EXTENSION_TEXT_DRAWABLE_INTERFACE, "patch_get$name", field)
                    addPatchInterface(EXTENSION_TEXT_DRAWABLE_INTERFACE, "patch_set$name", field)
                }
            }
        }
    }
}
