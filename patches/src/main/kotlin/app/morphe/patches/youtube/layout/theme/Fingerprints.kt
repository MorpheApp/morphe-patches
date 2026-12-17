/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4135
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.theme

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.shared.YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object UseGradientLoadingScreenFingerprint : Fingerprint(
    filters = listOf(
        literal(45412406L)
    )
)

internal object LithoImageColorFilterFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        name = "draw",
        parameters = listOf("Landroid/graphics/Canvas;"),
        returnType = "V",
        filters = listOf(
            methodCall(
                smali = $$"Landroid/graphics/BitmapShader;-><init>(Landroid/graphics/Bitmap;Landroid/graphics/Shader$TileMode;Landroid/graphics/Shader$TileMode;)V"
            ),
            methodCall(
                smali = "Landroid/graphics/Canvas;->drawRect(Landroid/graphics/RectF;Landroid/graphics/Paint;)V"
            )
        )
    ),
    name = "setColorFilter",
    parameters = listOf("Landroid/graphics/ColorFilter;"),
    returnType = "V"
)

/**
 * Rive startup animation, which is played instead of the Lottie animation.
 */
internal object RiveSplashScreenFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(1073830295L)
    )
)

/**
 * 21.44+ bootstrap flag to use the 'rive-android-v1' library instead of the Rive library
 * of the startup animation. If it is on, the app does not play the Rive startup animation.
 */
internal const val RIVE_V1_LIBRARY_BOOTSTRAP_FLAG = 1073831080

internal const val RIVE_THEMED_SPLASH_SCREEN_FEATURE_FLAG = 1073830411L

/**
 * Rive animation 'rive_themed_startup_animation', of a logo that turns into a play button.
 */
internal object RiveThemedSplashScreenFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(RIVE_THEMED_SPLASH_SCREEN_FEATURE_FLAG)
    )
)

/**
 * 21.39+ Rive animation 'rive_phantom', of a logo that comes into focus out of a glow.
 * In earlier versions this flag selects a different Rive view.
 */
internal object RiveGlowSplashScreenFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(1073840124L)
    )
)

/**
 * Creates the startup animation view, and sets the field that the Rive animation is played.
 */
internal object RiveSplashScreenViewFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    filters = listOf(
        literal(1073830295L),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            type = "Z"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            type = "Z",
            location = MatchAfterImmediately()
        ),
        resourceLiteral(
            ResourceType.LAYOUT,
            "main_activity_modern_rive_startup_animation",
            // 21.47+ checks the SurfaceView flag before.
            location = MatchAfterWithin(25)
        )
    )
)

/**
 * 21.47+ flag to draw the Rive animation with a SurfaceView renderer instead of the ImageView.
 */
internal object RiveSurfaceSplashScreenFeatureFlagFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    filters = listOf(
        literal(1073831350L),
        resourceLiteral(
            ResourceType.LAYOUT,
            "main_activity_rive_surface_startup_animation",
            location = MatchAfterWithin(10)
        )
    )
)

/**
 * 21.30 - 21.31 and 21.35+ sets the view that the Rive animation is drawn in.
 * Must be matched against the method of [SplashScreenStyleFingerprint] or [SplashScreenStyleDelegateFingerprint].
 */
internal object RiveSplashScreenAnimationViewFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "rive_animation"),
        // 21.44+ loads the id before a check,
        // and 21.47+ first uses it for the SurfaceView of another branch.
        methodCall(name = "findViewById"),
        opcode(
            opcode = Opcode.MOVE_RESULT_OBJECT,
            location = MatchAfterImmediately()
        ),
        checkCast(
            "Landroid/widget/ImageView;",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Landroid/widget/ImageView;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * 21.31 - 21.34 sets the view that the Rive animation is drawn in,
 * with a resource id that was loaded earlier for another view.
 */
internal object RiveSplashScreenAnimationViewLegacyFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        methodCall(name = "findViewById"),
        opcode(
            opcode = Opcode.MOVE_RESULT_OBJECT,
            location = MatchAfterImmediately()
        ),
        checkCast(
            "Landroid/widget/ImageView;",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Landroid/widget/ImageView;",
            location = MatchAfterImmediately()
        ),
        literal(
            RIVE_THEMED_SPLASH_SCREEN_FEATURE_FLAG,
            location = MatchAfterWithin(2)
        )
    )
)

/**
 * Lifecycle onStart, which closes the startup animation as soon as the home feed is shown.
 * 21.47+ obfuscates the method name.
 */
internal object SplashScreenOnStartFingerprint : Fingerprint(
    classFingerprint = RiveSplashScreenViewFingerprint,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        literal(1073815019L),
        literal(1073828809L)
    )
)

/**
 * 21.46 and lower.
 */
internal object SplashScreenOnStopLegacyFingerprint : Fingerprint(
    classFingerprint = RiveSplashScreenViewFingerprint,
    name = "onStop",
    returnType = "V"
)

/**
 * Lifecycle onStop. 21.47+ obfuscates the method name.
 */
internal object SplashScreenOnStopFingerprint : Fingerprint(
    classFingerprint = RiveSplashScreenViewFingerprint,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(smali = "Landroid/view/ViewPropertyAnimator;->cancel()V")
    )
)

/**
 * Schedules the splash screen to close after a timeout of 2.5 seconds.
 * Must be matched against the method of [SplashScreenStyleFingerprint] or [SplashScreenStyleDelegateFingerprint].
 */
internal val SPLASH_SCREEN_TIMEOUT_CALL = methodCall(
    parameters = listOf("Ljava/lang/Runnable;", "J", "Ljava/util/concurrent/TimeUnit;")
)

internal object SplashScreenTimeoutFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        literal(2500L),
        SPLASH_SCREEN_TIMEOUT_CALL
    )
)

/**
 * Removes the splash screen.
 */
internal object SplashScreenRemoveFingerprint : Fingerprint(
    classFingerprint = RiveSplashScreenViewFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("SAU_REMOVE_SPLASH_ANIMATION|ANIMATION_SHOWN")
    )
)

/**
 * Creates the source of a Rive file that is a raw resource,
 * with the key the app keeps the file in memory with.
 */
internal object RiveRawResourceSourceFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf("I"),
    filters = listOf(
        string("raw_res_"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Reads the Rive file of a raw resource.
 */
internal object RiveReadRawResourceFingerprint : Fingerprint(
    returnType = "[B",
    parameters = listOf("I"),
    filters = listOf(
        string("readRawResource"),
        methodCall(smali = "Landroid/content/res/Resources;->openRawResource(I)Ljava/io/InputStream;"),
        opcode(
            opcode = Opcode.RETURN_OBJECT,
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Publishes each frame the Rive renderer draws, as a bitmap or as a signal that the frame can be drawn.
 * 21.46+ obfuscates the Rive library, except the v1 library that calls an accessor to store the bitmap.
 */
internal object RiveCanvasSessionFrameAvailableFingerprint : Fingerprint(
    filters = listOf(
        string("Rive/CanvasSession/FrameAvailable"),
        string("Rive/CanvasSession/PublishLatestBitmap"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Landroid/graphics/Bitmap;",
            location = MatchAfterWithin(20)
        )
    )
)

/**
 * Stores each frame the Rive renderer draws.
 * 21.45 and older.
 */
internal object RiveCanvasSessionSetLatestBitmapLegacyFingerprint : Fingerprint(
    definingClass = "Lapp/rive/RiveCanvasSession;",
    name = $$"access$setLatestBitmap$p",
    returnType = "V",
    parameters = listOf("Lapp/rive/RiveCanvasSession;", "Landroid/graphics/Bitmap;")
)

internal object SplashAnimationIsRiveIncludedFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/shared/patches/SplashAnimationPatch;",
    name = "isRiveIncluded",
    returnType = "Z",
    parameters = listOf()
)

internal object LottieLayerColorFingerprint : Fingerprint(
    parameters = listOf(
        "Landroid/graphics/Canvas;",
        "Landroid/graphics/Matrix;",
        "I"
    ),
    returnType = "V",
    filters = listOf(
        methodCall(smali = "Landroid/graphics/Paint;->setColor(I)V")
    )
)

internal object CarbonColorThemeFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45760313)
    )
)

internal object SplashScreenStyleFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        anyInstruction(
            literal(1074339245), // 20.30+
            literal(269032877L) // 20.29 and lower.
        )
    )
)

/**
 * 21.44+ sets up the splash screen in a method of the main activity delegate, called from onCreate.
 */
internal object SplashScreenStyleDelegateFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        literal(1074339245)
    )
)

/**
 * Must be matched against the method of [SplashScreenStyleFingerprint] or [SplashScreenStyleDelegateFingerprint].
 */
internal object ShowSplashScreenFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "Z",
            parameters = listOf("I")
        ),
        opcode(
            opcode = Opcode.MOVE_RESULT,
            location = MatchAfterImmediately()
        ),
        // 21.49+ sets the constant of the style before the branch.
        anyInstruction(
            opcode(Opcode.IF_EQZ),
            opcode(Opcode.IF_NEZ),
            location = MatchAfterWithin(2)
        ),
        opcode(
            opcode = Opcode.IF_NE,
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * The system draws the splash screen with the theme of the launcher activity, so the extension is
 * given the activity as soon as it is created.
 */
internal object MainActivityOnCreateFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;")
)

/**
 * The pivot bar creates the view stub of the new content dot, and of the count next to it.
 * The count is matched as well because the effects picker uses the same dot id.
 */
internal object PivotBarNewContentDotFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "new_content_dot"),
        methodCall(
            name = "findViewById",
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.CHECK_CAST,
            location = MatchAfterWithin(3)
        ),
        resourceLiteral(
            ResourceType.ID,
            "new_content_count",
            location = MatchAfterWithin(30)
        ),
        opcode(opcode = Opcode.CHECK_CAST)
    )
)

/**
 * The top bar creates the view stub of the new content count of the notification button, and of
 * the dot next to it. The count comes first, which is the other way around than the pivot bar,
 * and that is what keeps both fingerprints from matching the same method.
 */
internal object TopBarNewContentCountFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "new_content_count"),
        methodCall(
            name = "findViewById",
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.CHECK_CAST,
            location = MatchAfterWithin(3)
        ),
        resourceLiteral(
            ResourceType.ID,
            "new_content_dot",
            location = MatchAfterWithin(30)
        ),
        methodCall(
            name = "findViewById",
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.CHECK_CAST,
            location = MatchAfterWithin(3)
        )
    )
)

internal object SpinnerThemeHookFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "spinner"),
        methodCall(
            name = "findViewById",
            location = MatchAfterWithin(2)
        ),
        opcode(
            opcode = Opcode.CHECK_CAST,
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * If the status bar shows dark icons on a color, which it does only above a luminance of 0.8.
 */
internal object StatusBarDarkIconsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf("I"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("I"),
            returnType = "D"
        ),
        opcode(Opcode.MOVE_RESULT_WIDE, MatchAfterImmediately()),
        literal(0.8, location = MatchAfterImmediately()),
        opcode(Opcode.CMPL_DOUBLE, MatchAfterImmediately())
    )
)

/**
 * Sets a property of the views of the ambient mode background of the watch page, such as the color of the view
 * below the ambient mode image.
 */
internal object CinematicBackgroundPropertyFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(
        methodCall(
            definingClass = "Lcom/google/android/apps/youtube/app/common/ui/cinematics/CinematicImageView;",
            name = "setImageMatrix"
        ),
        methodCall(smali = "Landroid/widget/FrameLayout;->setBackgroundColor(I)V"),
        methodCall(smali = "Landroid/widget/FrameLayout;->setAlpha(F)V")
    )
)

/**
 * 21.44+ Gives a page, such as the home feed, the background color the server sends for it.
 */
internal object PageServerBackgroundColorFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45874937L)
    )
)

/**
 * 21.35+ While a page opens or closes, gives the top bar the background of the theme
 * until the page is in place, as a transparent top bar shows the pages that move below it.
 */
internal object PageTransitionTopBarBackgroundFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45826171L)
    )
)

/**
 * 21.39+ Sets the background of the tabs bar of a page, which is left transparent when the flag
 * of the transparent top bar is on, so the page goes on below the tabs bar.
 */
internal object TabsBarTransparentTopBarFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        methodCall(definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/tabs/DefaultTabsBar;"),
        literal(45830993L),
        literal(0xFF000000.toInt(), location = MatchAfterWithin(30)),
        opcode(Opcode.OR_INT_2ADDR, location = MatchAfterWithin(5))
    )
)

/**
 * 21.41+ Makes the top bar and the tabs bar of a channel page transparent,
 * so the header of the channel page goes on below them.
 */
internal object ChannelHeaderBelowTopBarFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45850330L)
    )
)

/**
 * 21.44+ The status bar follows the color of the scrolling top bar only on a page with a header below
 * the top bar, such as a channel page. On the other pages, such as the home feed, the status bar is
 * dimmed with translucent black, unless the top bar is frosted.
 */
internal object StatusBarScrollColorOnlyWithHeaderFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45873130L)
    )
)

/**
 * Constructor of the linear gradient of an Elements component, which keeps the colors of the gradient. Matches
 * 2 classes, one for each Elements renderer of the app.
 */
internal object ElementsLinearGradientConstructorFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "[I"),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "[F"),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Landroid/graphics/PointF;")
    )
)
