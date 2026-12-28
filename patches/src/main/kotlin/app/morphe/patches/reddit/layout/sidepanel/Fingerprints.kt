/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4978
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidepanel

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Creates the view of a screen. Modal screens are wrapped in a ModalBackdropView.
 */
internal object ScreenCreateViewFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screen/BaseScreen;",
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;"),
    filters = listOf(
        // Presentation of the screen (full screen, dialog or bottom sheet).
        methodCall(
            definingClass = "Lcom/reddit/screen/BaseScreen;",
            parameters = listOf()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.INSTANCE_OF, location = MatchAfterImmediately()),
        methodCall(
            definingClass = "Lcom/reddit/screen/dialog/ModalBackdropView;",
            name = "setOnClickedOutside"
        ),
        methodCall(
            definingClass = "Lcom/reddit/screen/BaseScreen;",
            returnType = "Landroidx/appcompat/widget/Toolbar;",
            parameters = listOf()
        ),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterWithin(10))
    )
)

/**
 * Presentation of the post detail screen.
 */
internal object PostDetailPresentationFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/frontpage/presentation/listing/linkpager/refactor/PostDetailPagerScreen;",
    returnType = { ScreenCreateViewFingerprint.instructionMatches.first().methodReference.returnType },
    parameters = listOf()
)

/**
 * Creates the dialog presentation, with the default values for all parameters except the first.
 */
internal object DialogPresentationFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/emailcollection/screens/EmailCollectionPopupScreen;",
    name = "<init>",
    filters = listOf(
        methodCall(
            name = "<init>",
            parameters = listOf("Z", "L", "L", "I")
        )
    )
)

/**
 * Creates the bottom sheet presentation.
 */
internal object BottomSheetPresentationFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/frontpage/presentation/detail/article/ArticleCommentsBottomSheet;",
    name = "<init>",
    filters = listOf(
        methodCall(
            name = "<init>",
            // Kotlin function types are obfuscated in 2026.10.0.
            parameters = listOf("Z", "L", "L", "L", "Z", "Z", "L", "Z", "Z", "Z", "I")
        )
    )
)

/**
 * Opens a post from a feed card with a transition that expands the card.
 */
internal object OpenPostWithTransitionFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(
            definingClass = "Lcom/reddit/listing/common/ListingViewMode;",
            name = "isClassic"
        ),
        methodCall(
            returnType = "Lcom/bluelinelabs/conductor/ScreenController;",
            parameters = listOf("L")
        )
    )
)

/**
 * Opens a post. Without a feed card it pushes the post screen without a transition.
 */
internal object OpenPostFingerprint : Fingerprint(
    classFingerprint = OpenPostWithTransitionFingerprint,
    returnType = "V",
    filters = listOf(
        newInstance("Lcom/reddit/frontpage/presentation/listing/linkpager/refactor/PostDetailPagerScreen;"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "V",
            parameters = listOf("Landroid/content/Context;", "Lcom/reddit/screen/BaseScreen;", "L")
        )
    )
)

/**
 * Presentation of the profile screen.
 */
internal object ProfileDetailsPresentationFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/profile/ui/screens/detail/ProfileDetailsScreen;",
    returnType = { ScreenCreateViewFingerprint.instructionMatches.first().methodReference.returnType },
    parameters = listOf()
)

/**
 * Presentation of the full-screen comment editor.
 */
internal object CommentComposerPresentationFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/reply/composer/CommentComposerScreen;",
    returnType = { ScreenCreateViewFingerprint.instructionMatches.first().methodReference.returnType },
    parameters = listOf()
)

/**
 * Pushes a screen, as the main screen or on top of it.
 */
internal object ScreenPushFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    parameters = listOf(
        "Lcom/reddit/screen/BaseScreen;",
        "Lcom/reddit/screen/BaseScreen;",
        "Z",
        "I",
        "Ljava/lang/String;",
        "L"
    ),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("L", "L", "Z"),
            returnType = "V"
        )
    )
)

/**
 * Search comments icon button in the post top bar. 2026.24.0+
 */
internal object SearchCommentsButtonFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("J", "Lkotlin/jvm/functions/Function1;", "L", "L", "I"),
    filters = listOf(
        string("action_search_comments")
    )
)

/**
 * Lays out the action buttons in the post top bar. 2026.24.0+
 */
internal object PostTopBarActionsFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        // startReplaceGroup(key)
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("I"),
            returnType = "V"
        ),
        // Icon color.
        fieldAccess(
            opcode = Opcode.IGET_WIDE,
            type = "J"
        ),
        // Event handler.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lkotlin/jvm/functions/Function1;"
        ),
        methodCall(reference = { SearchCommentsButtonFingerprint.originalMethod }),
        // endReplaceGroup()
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Z"),
            returnType = "V"
        )
    )
)

/**
 * Static initializer of the Android composition locals, which creates LocalView.
 */
internal object LocalViewFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/ui/platform/AndroidCompositionLocals_androidKt;",
    name = "<clinit>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = $$"Landroidx/compose/ui/platform/AndroidCompositionLocals_androidKt$LocalView$1;",
            name = "INSTANCE"
        ),
        // LocalView field.
        fieldAccess(
            opcode = Opcode.SPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Composer method that returns the current value of a CompositionLocal. 2026.24.0+
 */
internal object ReadCompositionLocalFingerprint : Fingerprint(
    definingClass = { PostTopBarActionsFingerprint.instructionMatches.first().methodReference.definingClass },
    returnType = "Ljava/lang/Object;",
    parameters = listOf("L")
)

internal object DrawRefreshIconFingerprint : Fingerprint(
    definingClass = REFRESH_EXTENSION_CLASS,
    name = "drawRefreshIcon",
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/String;", "J")
)

internal object DrawRefreshButtonFingerprint : Fingerprint(
    definingClass = REFRESH_EXTENSION_CLASS,
    name = "drawButton",
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;")
)
