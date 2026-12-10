/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6176
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.feedcards

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import java.util.logging.Logger

internal fun hookStackBlur() {
    val logger = Logger.getLogger("RoundedPostCardsPatch")
    val layerScopeClass = mutableClassDefBy(layerScopeType)
    val blurType = BlurEffectToStringFingerprint.originalClassDefOrNull?.type
    if (blurType == null) {
        logger.warning("BlurEffect class not found; stack blur disabled")
        layerScopeClass.addPatchInterface(GRAPHICS_LAYER_SCOPE_INTERFACE, "patch_setRenderEffect", "return-void")
        return
    }

    val setter = layerScopeClass.methods.singleOrNull {
        it.returnType == "V" &&
            it.parameterTypes.size == 1 &&
            it.parameterTypes[0].toString() == blurType
    }
    if (setter == null) {
        logger.warning("RenderEffect setter not found on $layerScopeType; stack blur disabled")
        layerScopeClass.addPatchInterface(GRAPHICS_LAYER_SCOPE_INTERFACE, "patch_setRenderEffect", "return-void")
        return
    }

    layerScopeClass.addPatchInterface(
        GRAPHICS_LAYER_SCOPE_INTERFACE,
        "patch_setRenderEffect",
        """
            check-cast p1, $blurType
            invoke-virtual { p0, p1 }, $setter
            return-void
        """
    )

    NewBlurEffectFingerprint.method.addInstructions(
        0,
        """
            new-instance t0, $blurType
            const/4 t1, 0x0
            invoke-direct { t0, p0, p1, t1 }, $blurType-><init>(FFI)V
            return-object t0
        """
    )
}
