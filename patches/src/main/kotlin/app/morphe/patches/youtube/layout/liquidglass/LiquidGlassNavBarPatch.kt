/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.liquidglass

import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.layout.buttons.navigation.navigationBarGlassPreferences
import app.morphe.patches.youtube.layout.buttons.navigation.navigationBarPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val NAVBAR_EXT =
    "Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassNavBar;"
private const val MENUS_EXT =
    "Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassMenus;"
private const val BADGES_EXT =
    "Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassBadges;"
private const val CAPSULE_IFACE =
    $$"Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassNavBar$CapsuleAccess;"
private const val MENU_SURFACE_IFACE =
    $$"Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassMenus$SurfaceAccess;"
private const val MENU_BACKDROP_IFACE =
    $$"Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassMenus$BackdropAccess;"
private const val MENU_TINT_IFACE =
    $$"Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassMenus$TintAccess;"
private const val BADGE_IFACE =
    $$"Lapp/morphe/extension/youtube/patches/liquidglass/LiquidGlassBadges$BadgeAccess;"

@Suppress("unused")
val liquidGlassNavBarPatch = patch(
    name = "Liquid glass navigation bar",
    description = "Upgrades Morphe's glass navbar, miniplayer, menus, and thumbnail badges to real curved Liquid Glass with an interactive live preview studio.",
    default = false
) {
    compatibleWith(COMPATIBILITY_YOUTUBE)

    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        navigationBarPatch,
    )

    execute {
        navigationBarGlassPreferences.add(
            NonInteractivePreference(
                key = "morphe_liquid_glass_settings",
                tag = "app.morphe.extension.youtube.settings.preference.LiquidGlassPreference",
                selectable = true
            )
        )
    }

    finalize {
        val hasGlassBackdrop = classDefByOrNull("Lapp/morphe/extension/shared/ui/glass/GlassBackdrop;") != null
        val isExternalRecordingSmali = if (hasGlassBackdrop) {
            """
                invoke-static { }, Lapp/morphe/extension/shared/ui/glass/GlassBackdrop;->isRecording()Z
                move-result v0
                return v0
            """
        } else {
            """
                const/4 v0, 0x0
                return v0
            """
        }

        // 1) Navbar + Minimal Miniplayer (GlassCapsuleDrawable).
        classDefByOrNull("Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;")?.let { capsuleClass ->
            val hostInterface = "Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable\$Host;"
            mutableClassDefBy(capsuleClass).apply {
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_prepareCapsule",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->host:$hostInterface
                        invoke-interface { v0, p1, p2 }, $hostInterface->getCapsule(Landroid/graphics/Rect;Landroid/graphics/RectF;)V
                        return-void
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getCornerRadius",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->host:$hostInterface
                        invoke-interface { v0, p1 }, $hostInterface->getCornerRadius(Landroid/graphics/RectF;)F
                        move-result v0
                        return v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getView",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->view:Landroid/view/View;
                        return-object v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getHostClassName",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->host:$hostInterface
                        invoke-virtual { v0 }, Ljava/lang/Object;->getClass()Ljava/lang/Class;
                        move-result-object v0
                        invoke-virtual { v0 }, Ljava/lang/Class;->getName()Ljava/lang/String;
                        move-result-object v0
                        return-object v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getAppBackground",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->appBackground:Landroid/graphics/drawable/Drawable;
                        return-object v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getStyle",
                    """
                        iget v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->style:I
                        return v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getDarkPlayerBarColor",
                    """
                        iget v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->darkPlayerBarColor:I
                        return v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getOpacityScale",
                    """
                        iget v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->opacityScale:F
                        return v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getRimScale",
                    """
                        iget v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->rimScale:F
                        return v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getTintColor",
                    """
                        iget v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->tintColor:I
                        return v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_isOverVideo",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->host:$hostInterface
                        invoke-interface { v0 }, $hostInterface->isOverVideo()Z
                        move-result v0
                        return v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_isOverDarkPlayer",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->host:$hostInterface
                        invoke-interface { v0 }, $hostInterface->isOverDarkPlayer()Z
                        move-result v0
                        return v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getSelectedTabView",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->host:$hostInterface
                        invoke-interface { v0 }, $hostInterface->getSelectedTabView()Landroid/view/View;
                        move-result-object v0
                        return-object v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getTabCoordinateRoot",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->host:$hostInterface
                        invoke-interface { v0 }, $hostInterface->getTabCoordinateRoot()Landroid/view/View;
                        move-result-object v0
                        return-object v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getIndicatorTop",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->host:$hostInterface
                        invoke-interface { v0, p1 }, $hostInterface->getIndicatorTop(Landroid/graphics/RectF;)F
                        move-result v0
                        return v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_getTabLabelBounds",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->host:$hostInterface
                        invoke-interface { v0, p1, p2 }, $hostInterface->getTabLabelBounds(Landroid/view/View;Landroid/graphics/RectF;)Z
                        move-result v0
                        return v0
                    """
                )
                addPatchInterface(
                    CAPSULE_IFACE, "patch_lg_drawDarkPlayerBar",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/ui/glass/GlassCapsuleDrawable;->host:$hostInterface
                        invoke-interface { v0, p1, p2, p3 }, $hostInterface->drawDarkPlayerBar(Landroid/graphics/Canvas;Landroid/graphics/Rect;I)V
                        return-void
                    """
                )
                addPatchInterface(CAPSULE_IFACE, "patch_lg_isExternalRecording", isExternalRecordingSmali)

                methods.firstOrNull {
                    it.name == "draw" && it.parameterTypes == listOf("Landroid/graphics/Canvas;")
                }?.addInstructions(
                    0,
                    """
                        invoke-static { p0, p1 }, $NAVBAR_EXT->drawCapsule(Ljava/lang/Object;Landroid/graphics/Canvas;)Z
                        move-result t0
                        if-eqz t0, :stock_draw
                        return-void
                        :stock_draw
                        nop
                    """
                )
                methods.firstOrNull {
                    it.name == "onSelectedTabChanged" && it.parameterTypes.isEmpty()
                }?.addInstructions(
                    0,
                    "invoke-static { p0 }, $NAVBAR_EXT->onSelectedTabChanged(Ljava/lang/Object;)V"
                )
            }
        }

        // Capture YouTube's exact backdrop view behind the navigation bar & handle detached Search / hold-drag tabs.
        classDefByOrNull("Lapp/morphe/extension/youtube/patches/NavigationBarPatch;")?.let { navCls ->
            mutableClassDefBy(navCls).apply {
                // Expose openSearchBar and openSearchBarOnClickListener so PivotBar.dispatchTouchEvent can read them safely.
                fields.forEach { f ->
                    if (f.name == "openSearchBar" || f.name == "openSearchBarOnClickListener") {
                        f.accessFlags = (f.accessFlags and AccessFlags.PRIVATE.value.inv()) or AccessFlags.PUBLIC.value
                    }
                }
                val hasRawSearch = fields.any { it.name == "openSearchBar" }
                val hasWrapperSearch = fields.any { it.name == "openSearchBarOnClickListener" }

                // Bypass SHOW_SEARCH_BUTTON early return in setSearchBarOnClickListener & searchQueryViewLoaded
                // so YouTube's native Search listener is always captured even when Morphe's Search tab is disabled.
                listOf("setSearchBarOnClickListener", "searchQueryViewLoaded").forEach { methodName ->
                    methods.firstOrNull { it.name == methodName }?.let { m ->
                        val insns = m.implementation?.instructions?.toList()
                        if (insns != null && insns.size >= 2
                            && insns[0].opcode == Opcode.SGET_BOOLEAN
                            && insns[1].opcode == Opcode.IF_EQZ
                        ) {
                            val reg = m.getInstruction<OneRegisterInstruction>(0).registerA
                            m.addInstructions(1, "const/4 v$reg, 0x1")
                        }
                    }
                }

                methods.firstOrNull {
                    it.name == "drawNavigationBarBlurSource" &&
                        it.parameterTypes == listOf("Landroid/view/View;", "Landroid/graphics/Canvas;")
                }?.addInstructions(
                    0,
                    "invoke-static { p0 }, $NAVBAR_EXT->onBlurSourceSeen(Landroid/view/View;)V"
                )

                // Also grab both search listeners whenever navigationBarTouched runs.
                val captureSmali = buildString {
                    if (hasRawSearch) {
                        appendLine("sget-object t0, Lapp/morphe/extension/youtube/patches/NavigationBarPatch;->openSearchBar:Landroid/view/View${'$'}OnClickListener;")
                        appendLine("invoke-static { t0 }, $NAVBAR_EXT->onRawSearchListenerCaptured(Landroid/view/View${'$'}OnClickListener;)V")
                    }
                    if (hasWrapperSearch) {
                        appendLine("sget-object t0, Lapp/morphe/extension/youtube/patches/NavigationBarPatch;->openSearchBarOnClickListener:Landroid/view/View${'$'}OnClickListener;")
                        appendLine("invoke-static { t0 }, $NAVBAR_EXT->onSearchClickListenerCaptured(Landroid/view/View${'$'}OnClickListener;)V")
                    }
                }
                if (captureSmali.isNotEmpty()) {
                    methods.firstOrNull {
                        it.name == "navigationBarTouched" &&
                            it.parameterTypes == listOf("Landroid/view/MotionEvent;")
                    }?.addInstructions(0, captureSmali)
                }

                // Hook PivotBar.dispatchTouchEvent directly so returning true keeps ACTION_MOVE/ACTION_UP alive!
                classDefByOrNull("Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;")?.let { pb ->
                    mutableClassDefBy(pb).methods.firstOrNull {
                        it.name == "dispatchTouchEvent" &&
                            it.parameterTypes == listOf("Landroid/view/MotionEvent;")
                    }?.addInstructions(
                        0,
                        """
                            $captureSmali
                            invoke-static { p0, p1 }, $NAVBAR_EXT->filterPivotBarTouch(Landroid/view/View;Landroid/view/MotionEvent;)Landroid/view/MotionEvent;
                            move-result-object p1
                            if-nez p1, :lg_continue_touch
                            const/4 t0, 0x1
                            return t0
                            :lg_continue_touch
                            nop
                        """
                    )
                }
            }
        }

        // 2) Glass menus, bottom sheets, popups, dialogs & Morphe sheets (GlassMenusPatch).
        val glassSurfaceCls = classDefByOrNull("Lapp/morphe/extension/shared/patches/glassmenus/GlassMenusPatch\$GlassSurface;")
        val appBackdropCls = classDefByOrNull("Lapp/morphe/extension/shared/patches/glassmenus/AppBackdropDrawable;")
        val glassTintCls = classDefByOrNull("Lapp/morphe/extension/shared/patches/glassmenus/GlassMenusPatch\$GlassDrawable;")
        if (glassSurfaceCls != null && appBackdropCls != null && glassTintCls != null) {
            mutableClassDefBy(glassSurfaceCls).apply {
                addPatchInterface(
                    MENU_SURFACE_IFACE, "patch_lgm_getView",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/patches/glassmenus/GlassMenusPatch${'$'}GlassSurface;->view:Landroid/view/View;
                        return-object v0
                    """
                )
                addPatchInterface(
                    MENU_SURFACE_IFACE, "patch_lgm_getBackdrop",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/patches/glassmenus/GlassMenusPatch${'$'}GlassSurface;->appBackdrop:Lapp/morphe/extension/shared/patches/glassmenus/AppBackdropDrawable;
                        return-object v0
                    """
                )
                addPatchInterface(
                    MENU_SURFACE_IFACE, "patch_lgm_getTint",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/patches/glassmenus/GlassMenusPatch${'$'}GlassSurface;->tint:Lapp/morphe/extension/shared/patches/glassmenus/GlassMenusPatch${'$'}GlassDrawable;
                        return-object v0
                    """
                )
                methods.firstOrNull {
                    it.name == "onPreDraw" && it.parameterTypes.isEmpty()
                }?.addInstructions(
                    0,
                    "invoke-static { p0 }, $MENUS_EXT->registerSurface(Ljava/lang/Object;)V"
                )
                methods.firstOrNull {
                    it.name == "isSystemBlurred" && it.parameterTypes.isEmpty()
                }?.addInstructions(
                    0,
                    """
                        invoke-static { p0 }, $MENUS_EXT->shouldDisableSystemBlur(Ljava/lang/Object;)Z
                        move-result t0
                        if-eqz t0, :stock_blur_check
                        const/4 t0, 0x0
                        return t0
                        :stock_blur_check
                        nop
                    """
                )
            }

            mutableClassDefBy(appBackdropCls).apply {
                addPatchInterface(
                    MENU_BACKDROP_IFACE, "patch_lgm_getMenu",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/patches/glassmenus/AppBackdropDrawable;->menu:Landroid/view/View;
                        return-object v0
                    """
                )
                addPatchInterface(
                    MENU_BACKDROP_IFACE, "patch_lgm_getApp",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/patches/glassmenus/AppBackdropDrawable;->app:Landroid/view/View;
                        return-object v0
                    """
                )
                addPatchInterface(
                    MENU_BACKDROP_IFACE, "patch_lgm_getDrawnLocation",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/patches/glassmenus/AppBackdropDrawable;->drawnLocation:[I
                        return-object v0
                    """
                )
                addPatchInterface(
                    MENU_BACKDROP_IFACE, "patch_lgm_getAppLocation",
                    """
                        iget-object v0, p0, Lapp/morphe/extension/shared/patches/glassmenus/AppBackdropDrawable;->appLocation:[I
                        return-object v0
                    """
                )
                addPatchInterface(
                    MENU_BACKDROP_IFACE, "patch_lgm_getWindowDimAmount",
                    """
                        invoke-direct { p0 }, Lapp/morphe/extension/shared/patches/glassmenus/AppBackdropDrawable;->windowDimAmount()F
                        move-result v0
                        return v0
                    """
                )
                addPatchInterface(MENU_BACKDROP_IFACE, "patch_lgm_isExternalRecording", isExternalRecordingSmali)

                methods.firstOrNull {
                    it.name == "draw" && it.parameterTypes == listOf("Landroid/graphics/Canvas;")
                }?.addInstructions(
                    0,
                    """
                        invoke-static { p0, p1 }, $MENUS_EXT->drawMenuBackdrop(Ljava/lang/Object;Landroid/graphics/Canvas;)Z
                        move-result t0
                        if-eqz t0, :stock_menu_bg
                        return-void
                        :stock_menu_bg
                        nop
                    """
                )
            }

            mutableClassDefBy(glassTintCls).apply {
                addPatchInterface(
                    MENU_TINT_IFACE, "patch_lgm_getRadius",
                    """
                        iget v0, p0, Lapp/morphe/extension/shared/patches/glassmenus/GlassMenusPatch${'$'}GlassDrawable;->radius:F
                        return v0
                    """
                )
                addPatchInterface(
                    MENU_TINT_IFACE, "patch_lgm_getRoundTop",
                    """
                        iget-boolean v0, p0, Lapp/morphe/extension/shared/patches/glassmenus/GlassMenusPatch${'$'}GlassDrawable;->roundTop:Z
                        return v0
                    """
                )
                addPatchInterface(
                    MENU_TINT_IFACE, "patch_lgm_getRoundBottom",
                    """
                        iget-boolean v0, p0, Lapp/morphe/extension/shared/patches/glassmenus/GlassMenusPatch${'$'}GlassDrawable;->roundBottom:Z
                        return v0
                    """
                )
                methods.firstOrNull {
                    it.name == "draw" && it.parameterTypes == listOf("Landroid/graphics/Canvas;")
                }?.addInstructions(
                    0,
                    """
                        invoke-static { p0, p1 }, $MENUS_EXT->skipStockMenuTint(Ljava/lang/Object;Landroid/graphics/Canvas;)Z
                        move-result t0
                        if-eqz t0, :stock_tint
                        return-void
                        :stock_tint
                        nop
                    """
                )
            }
        }

        // 3) Thumbnail badges: duration, view count, like count, Watch later (GlassThumbnailBadgesPatch$Glass).
        classDefByOrNull("Lapp/morphe/extension/youtube/patches/GlassThumbnailBadgesPatch\$Glass;")?.let { badgeCls ->
            val hasFeedCards = classDefByOrNull("Lapp/morphe/extension/youtube/patches/utils/FeedVideoCardsPatch;") != null
            mutableClassDefBy(badgeCls).apply {
                addPatchInterface(
                    BADGE_IFACE, "patch_lgb_isMorpheEnabled",
                    """
                        sget-boolean v0, Lapp/morphe/extension/youtube/patches/GlassThumbnailBadgesPatch;->ENABLED:Z
                        return v0
                    """
                )
                addPatchInterface(
                    BADGE_IFACE, "patch_lgb_isInlinePlaying",
                    if (hasFeedCards) {
                        """
                            instance-of v0, p1, Lcom/facebook/litho/ComponentHost;
                            if-eqz v0, :not_inline
                            check-cast p1, Lcom/facebook/litho/ComponentHost;
                            invoke-static { p1 }, Lapp/morphe/extension/youtube/patches/utils/FeedVideoCardsPatch;->isCardPlayingInline(Lcom/facebook/litho/ComponentHost;)Z
                            move-result v0
                            return v0
                            :not_inline
                            const/4 v0, 0x0
                            return v0
                        """
                    } else {
                        """
                            const/4 v0, 0x0
                            return v0
                        """
                    }
                )
                addPatchInterface(
                    BADGE_IFACE, "patch_lgb_findSource",
                    """
                        invoke-direct { p0, p1, p2 }, Lapp/morphe/extension/youtube/patches/GlassThumbnailBadgesPatch${'$'}Glass;->findSource(Landroid/view/View;Landroid/graphics/RectF;)Landroid/widget/ImageView;
                        move-result-object v0
                        return-object v0
                    """
                )
                addPatchInterface(
                    BADGE_IFACE, "patch_lgb_getRectIn",
                    """
                        invoke-static { p1, p2, p3 }, Lapp/morphe/extension/youtube/patches/GlassThumbnailBadgesPatch;->getRectIn(Landroid/view/View;Landroid/view/View;Landroid/graphics/Rect;)Z
                        move-result v0
                        return v0
                    """
                )
                addPatchInterface(
                    BADGE_IFACE, "patch_lgb_drawCopy",
                    """
                        invoke-static { p1, p2 }, Lapp/morphe/extension/youtube/patches/GlassThumbnailBadgesPatch;->drawCopy(Landroid/graphics/Canvas;Landroid/view/View;)V
                        return-void
                    """
                )
                addPatchInterface(
                    BADGE_IFACE, "patch_lgb_watch",
                    """
                        invoke-static { p1, p2 }, Lapp/morphe/extension/youtube/patches/GlassThumbnailBadgesPatch;->watch(Landroid/view/View;Landroid/view/View;)V
                        return-void
                    """
                )

                methods.firstOrNull {
                    it.name == "draw" && it.parameterTypes == listOf(
                        "Landroid/graphics/Canvas;", "Landroid/view/View;", "Landroid/graphics/RectF;",
                        "[F", "F", "F", "I", "Z"
                    )
                }?.addInstructions(
                    0,
                    """
                        invoke-static/range { p0 .. p8 }, $BADGES_EXT->drawBadge(Ljava/lang/Object;Landroid/graphics/Canvas;Landroid/view/View;Landroid/graphics/RectF;[FFFIZ)I
                        move-result t0
                        if-eqz t0, :stock_badge
                        const/4 t0, 0x1
                        return t0
                        :stock_badge
                        nop
                    """
                )

                methods.firstOrNull {
                    it.name == "drawFinish" && it.parameterTypes == listOf(
                        "Landroid/graphics/Canvas;", "Landroid/graphics/RectF;", "I", "F"
                    )
                }?.addInstructions(
                    0,
                    """
                        invoke-static { p1, p2, p3, p4 }, $BADGES_EXT->drawBadgeFinish(Landroid/graphics/Canvas;Landroid/graphics/RectF;IF)Z
                        move-result t0
                        if-eqz t0, :stock_finish
                        return-void
                        :stock_finish
                        nop
                    """
                )
            }
        }
    }
}
