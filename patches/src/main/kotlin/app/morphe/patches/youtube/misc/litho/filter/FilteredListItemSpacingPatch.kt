/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5877
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.litho.filter

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patches.shared.misc.litho.filter.ElementItemConstructorFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_30_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.immutable.ImmutableField

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/shared/patches/components/LithoFilterPatch;"

private const val EXTENSION_FILTERED_LIST_ITEM_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/components/LithoFilterPatch$FilteredListItemInterface;"

/**
 * Removes the spacing of the list items whose whole element is filtered.
 *
 * The item of a filtered element is removed from its list, but sometimes it is not found in the list and stays,
 * with an empty element. Lists such as the Home feed add a spacing to every item, so the empty item shows a gap
 * twice as tall as the spacing between two items.
 */
internal val filteredListItemSpacingPatch = patch(
    description = "Removes the spacing of the list items whose whole element is filtered."
) {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch
    )

    execute {
        // The spacing of the list items is not available on 20.29 and older.
        if (!is_20_30_or_greater) return@execute

        // The items of the filtered elements are marked.
        ElementItemConstructorFingerprint.classDef.apply {
            val filteredField = ImmutableField(
                type,
                "patch_isFiltered",
                "Z",
                AccessFlags.PUBLIC.value or AccessFlags.VOLATILE.value,
                null,
                null,
                null
            ).toMutable()
            fields.add(filteredField)

            addPatchInterface(EXTENSION_FILTERED_LIST_ITEM_INTERFACE, "patch_isFiltered", filteredField)
            addPatchInterface(EXTENSION_FILTERED_LIST_ITEM_INTERFACE, "patch_setFiltered", filteredField)
        }

        // The spacing of the item is looked up with the item, and a marked item is replaced by an item without spacing.
        DividerInfoLookupFingerprint(DividerInfoToStringFingerprint.originalClassDef.type).method.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->getListItemSpacingItem(Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object p1
            """
        )
    }
}
