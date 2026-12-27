package app.morphe.patches.youtube.layout.hide.ambientmode

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterLast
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
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val GET_ACTION_METHOD_CALL = "Landroid/content/Intent;->getAction()Ljava/lang/String;"
internal const val IS_POWER_SAVE_MODE_METHOD_CALL = "Landroid/os/PowerManager;->isPowerSaveMode()Z"
private const val POWER_SAVE_MODE_CHANGED = "android.os.action.POWER_SAVE_MODE_CHANGED"

/**
 * 21.42+
 */
internal object CollapseBehaviorToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("CollapseBehavior{backgroundColor="),
        string(", iconColor="),
        string(", headerVerticalOffset=")
    )
)

/**
 * How the top bar changes while the header of the page is scrolled. The first parameters are
 * the background color, the title color, the icon color and the vertical offset of the header.
 */
internal object CollapseBehaviorConstructorFingerprint : Fingerprint(
    classFingerprint = CollapseBehaviorToStringFingerprint,
    name = "<init>",
    parameters = listOf("I", "I", "I", "I", "F", "F", "F", "F", "Z", "Ljava/lang/String;", "Z")
)

internal object AmbientModeFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        anyInstruction(
            literal(45376186L),
            literal(45372814L)
        )
    )
)

/**
 * 21.12+ Server experiment of the new watch page that replaces ambient mode with a black background.
 */
internal object AmbientModeBlackBackgroundFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45767512L)
    )
)

/**
 * CinematicContainerRenderer, the ambient mode proto of the /next response.
 * The literal is its extension field number.
 */
internal object CinematicContainerRendererFingerprint : Fingerprint(
    name = "<clinit>",
    returnType = "V",
    filters = listOf(
        literal(455752576L),
    )
)

/**
 * Reads the presentation style (field 3) of a CinematicContainerRenderer, if it has one.
 * The renderer is the class of [CinematicContainerRendererFingerprint].
 */
internal object CinematicContainerPresentationStyleFingerprint : Fingerprint(
    returnType = "L",
    parameters = { listOf(CinematicContainerRendererFingerprint.originalClassDef.type) },
    filters = listOf(
        // Has-bits field.
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = { CinematicContainerRendererFingerprint.originalClassDef.type },
            type = "I"
        ),
        opcode(Opcode.AND_INT_LIT8, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        // Presentation style field.
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = { CinematicContainerRendererFingerprint.originalClassDef.type },
            type = "I",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("I"),
            location = MatchAfterImmediately()
        ),
    )
)

/**
 * Reads the config (field 4) of a CinematicContainerRenderer.
 */
internal object CinematicContainerConfigFingerprint : Fingerprint(
    filters = listOf(
        methodCall(name = "get", parameters = listOf(), returnType = "Ljava/lang/Object;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        checkCast(type = { CinematicContainerRendererFingerprint.classDef }, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { CinematicContainerRendererFingerprint.classDef },
            location = MatchAfterImmediately()
        ),
    )
)

/**
 * The type of the config of a CinematicContainerRenderer.
 */
private fun cinematicContainerConfigType() =
    CinematicContainerConfigFingerprint.instructionMatches.last().fieldReference.type

/**
 * Reads the 'ambient mode on by default' value (field 11) of the CinematicContainerRenderer config,
 * used if the flyout menu toggle was never changed.
 */
internal object CinematicContainerEnabledByDefaultFingerprint : Fingerprint(
    filters = listOf(
        // Has-bits field.
        fieldAccess(opcode = Opcode.IGET, definingClass = { cinematicContainerConfigType() }, type = "I"),
        anyInstruction(
            opcode(Opcode.AND_INT_LIT16), // 20.51 - 21.20
            opcode(Opcode.AND_INT_2ADDR), // 20.21, 21.21+
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = { cinematicContainerConfigType() },
            type = "Z",
            location = MatchAfterImmediately()
        ),
        methodCall(
            smali = "Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;",
            location = MatchAfterImmediately()
        ),
    )
)

/**
 * Holds the CinematicContainerRenderer of the current video and its loading state.
 */
internal object CinematicContainerRendererWithStateFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("RendererWithState{rendererLoadedState="),
    )
)

/**
 * Loading state enum of [CinematicContainerRendererWithStateFingerprint].
 * Other enums have the same constant names, so the type is required.
 */
internal fun cinematicContainerRendererLoadedStateFingerprint(stateType: String) = Fingerprint(
    definingClass = stateType,
    name = "<clinit>",
    returnType = "V",
    filters = listOf(
        string("WAITING"),
        fieldAccess(definingClass = stateType, type = stateType, opcode = Opcode.SPUT_OBJECT),
        string("LOADED"),
        fieldAccess(definingClass = stateType, type = stateType, opcode = Opcode.SPUT_OBJECT),
    )
)

/**
 * Receives the Ambient mode toggle of the player flyout menu when the app resumes and whenever
 * it changes, and saves it as the state of the menu item.
 */
internal object AmbientModeToggleFingerprint : Fingerprint(
    filters = listOf(
        checkCast("Ljava/lang/Boolean;"),
        string("menu_item_cinematic_lighting", location = MatchAfterWithin(8)),
        methodCall(
            parameters = listOf("Ljava/lang/String;", "Ljava/lang/Boolean;"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
    )
)

internal object IntentActionBroadcastReceiverFingerprint : Fingerprint(
    superclass = "Landroid/content/BroadcastReceiver;",
    name = "onReceive",
    returnType = "V",
    parameters = listOf(
        "Landroid/content/Context;",
        "Landroid/content/Intent;",
    ),
    filters = listOf(
        string(POWER_SAVE_MODE_CHANGED),
        methodCall(smali = GET_ACTION_METHOD_CALL),
        opcode(Opcode.INVOKE_DIRECT),
        // The power manager is read as an Optional. Another receiver of the same action has no Optional.
        methodCall(definingClass = "Lj$/util/Optional;")
    )
)

/**
 * YT 21.02+
 */
internal object IntentActionBroadcastReceiverAlternativeFingerprint : Fingerprint(
    superclass = "Landroid/content/BroadcastReceiver;",
    name = "onReceive",
    returnType = "V",
    parameters = listOf(
        "Landroid/content/Context;",
        "Landroid/content/Intent;",
    ),
    filters = listOf(
        methodCall(smali = GET_ACTION_METHOD_CALL),
        string(POWER_SAVE_MODE_CHANGED),
        opcode(Opcode.INVOKE_DIRECT),
        // The power manager is read as an Optional. Another receiver of the same action has no Optional.
        methodCall(definingClass = "Lj$/util/Optional;")
    )
)

/**
 * 21.43+
 */
internal object IntentActionSyntheticAlternativeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        checkCast("Landroid/os/PowerManager;"),
        methodCall(smali = IS_POWER_SAVE_MODE_METHOD_CALL),
        string(POWER_SAVE_MODE_CHANGED),
    )
)

/**
 * YT 21.03 - 21.42
 */
internal object IntentActionSyntheticAlternativeLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        anyInstruction(
            string("power"),
            checkCast("Landroid/os/PowerManager;") // 21.21+
        ),
        methodCall(smali = IS_POWER_SAVE_MODE_METHOD_CALL),
        string(POWER_SAVE_MODE_CHANGED),
    )
)

/**
 * 21.43+ Registers the receiver of [IntentActionBroadcastReceiverFingerprint].
 */
internal object PowerSaveModeReceiverRegisterFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "L"),
    filters = listOf(
        string(POWER_SAVE_MODE_CHANGED),
        methodCall(definingClass = "Landroid/content/Context;", name = "registerReceiver"),
    )
)

/**
 * 21.43+ Reads the first power save mode value, then calls [PowerSaveModeReceiverRegisterFingerprint].
 */
internal object PowerSaveModeInitialValueFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        checkCast("Landroid/os/PowerManager;"),
        methodCall(smali = IS_POWER_SAVE_MODE_METHOD_CALL),
        methodCall(reference = { PowerSaveModeReceiverRegisterFingerprint.method }),
    )
)

/**
 * 21.43+ Reads the first power save mode value, if the receiver is registered asynchronously.
 */
internal object PowerSaveModeInitialValueAsyncFingerprint : Fingerprint(
    classFingerprint = PowerSaveModeReceiverRegisterFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    parameters = listOf("L", "Landroid/content/Context;"),
    filters = listOf(
        checkCast("Landroid/os/PowerManager;"),
        methodCall(smali = IS_POWER_SAVE_MODE_METHOD_CALL),
    )
)

internal object PowerSaveModeSyntheticFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        methodCall(smali = IS_POWER_SAVE_MODE_METHOD_CALL)
    )
)

/**
 * Draws the background of a view, such as a row of the playlist, and the touch feedback over it.
 */
internal object TouchFeedbackDrawableDrawFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/spec/motion/TouchFeedbackDrawable;",
    name = "draw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        methodCall(smali = "Landroid/graphics/drawable/Drawable;->draw(Landroid/graphics/Canvas;)V")
    )
)

internal object SetFullScreenBackgroundColorFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/player/YouTubePlayerViewNotForReflection;",
    name = "onLayout",
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I"),
    filters = listOf(
        methodCall(name = "setBackgroundColor", location = MatchAfterLast())
    )
)

/**
 * Inflates the promo of a page with nothing to show, such as the subscriptions with no channel.
 */
internal object BackgroundPromoViewFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Landroid/view/View;",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "background_promo_zero_state")
    )
)

/**
 * Binds the promo of [BackgroundPromoViewFingerprint] and fills its container with the
 * background color of the promo.
 */
internal object BackgroundPromoBindFingerprint : Fingerprint(
    classFingerprint = BackgroundPromoViewFingerprint,
    returnType = "V",
    filters = listOf(
        methodCall(smali = "Landroid/view/ViewGroup;->removeAllViews()V"),
        methodCall(smali = "Landroid/view/ViewGroup;->setBackgroundColor(I)V")
    )
)

/**
 * Called by the app for its copies of the surface of the player, except the one for Google Lens.
 */
internal object CopySurfaceFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "Landroid/view/Surface;",
        "Landroid/graphics/Bitmap;",
        "Landroid/view/PixelCopy\$OnPixelCopyFinishedListener;",
        "Landroid/os/Handler;"
    ),
    filters = listOf(
        methodCall(
            smali = "Landroid/view/PixelCopy;->request(Landroid/view/Surface;Landroid/graphics/Bitmap;" +
                    "Landroid/view/PixelCopy\$OnPixelCopyFinishedListener;Landroid/os/Handler;)V"
        )
    )
)
