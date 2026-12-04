/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5156
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.collapsedcomments

import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.util.removeFlags
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * Adds Comment.patch_setCollapsed(), shared by patches that collapse comments.
 */
internal val commentCollapsedSetterPatch = patch {
    execute {
        CommentGetCollapsedFingerprint.let {
            val collapsedField = it.instructionMatches.first().getFieldAccessed()

            // Setter, so extensions can mark a comment as collapsed.
            collapsedField.removeFlags(AccessFlags.FINAL)
            it.classDef.addMethod(
                name = "patch_setCollapsed",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
                parameters = listOf("Z"),
                smali = """
                    iput-boolean p1, p0, $collapsedField
                    return-void
                """
            )
        }
    }
}
