/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.navigation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeAnywhere
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.layout.buttons.navigation.navigationBarPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object ToolbarLayoutFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "toolbar_container"),
        checkCast("Lcom/google/android/apps/youtube/app/ui/actionbar/MainCollapsingToolbarLayout;")
    )
)

/**
 * Matches to https://android.googlesource.com/platform/frameworks/support/+/9eee6ba/v7/appcompat/src/android/support/v7/widget/Toolbar.java#963
 */
internal object AppCompatToolbarBackButtonFingerprint : Fingerprint(
    definingClass = "Landroid/support/v7/widget/Toolbar;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/graphics/drawable/Drawable;",
    parameters = listOf()
)

internal object InitializeButtonsFingerprint : Fingerprint(
    classFingerprint = PivotBarConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("FEvideo_picker")
    )
)

/**
 * Extension method, used for callback into to other patches.
 * Specifically, [navigationBarPatch].
 */
internal object NavigationBarHookCallbackFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name ="navigationTabCreatedCallback",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "V",
    parameters = listOf(EXTENSION_NAVIGATION_BUTTON_CLASS, "Landroid/view/View;")
)

/**
 * Matches to the Enum class that looks up ordinal -> instance.
 */
internal object NavigationEnumFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.STATIC, AccessFlags.CONSTRUCTOR),
    strings = listOf(
        "PIVOT_HOME",
        "TAB_SHORTS",
        "CREATION_TAB_LARGE",
        "PIVOT_SUBSCRIPTIONS",
        "TAB_ACTIVITY",
        "VIDEO_LIBRARY_WHITE",
        "INCOGNITO_CIRCLE",
    ),
    custom = { _, classDef ->
        // Don't match our own code.
        !classDef.type.startsWith("Lapp/morphe")
    }
)

/**
 * 21.42 and earlier.
 */
internal object PivotBarButtonsCreateDrawableViewFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    custom = { method, _ ->
        // Only one view creation method has a Drawable parameter.
        method.parameterTypes.firstOrNull() == "Landroid/graphics/drawable/Drawable;"
    }
)

internal object PivotBarButtonsCreateResourceStyledViewFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    parameters = listOf("L", "Z", "I", "L")
)

/**
 * 20.21+
 */
internal object PivotBarButtonsCreateResourceIntViewFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    custom = { method, _ ->
        // Only one view creation method has an int first parameter.
        method.parameterTypes.firstOrNull() == "I"
    }
)

internal object PivotBarButtonsViewSetSelectedFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "Z"),
    filters = listOf(
        methodCall(name = "setSelected")
    )
)

internal object PivotBarDispatchTouchEventFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;",
    name = "dispatchTouchEvent",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;")
)

/**
 * Taps the navigation button under a touch, found from the raw coordinates of the touch.
 */
internal object PivotBarGestureSingleTapUpFingerprint : Fingerprint(
    name = "onSingleTapUp",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        fieldAccess(type = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;"),
        methodCall(smali = "Landroid/view/MotionEvent;->getRawX()F"),
        methodCall(smali = "Landroid/view/MotionEvent;->getRawY()F"),
        methodCall(smali = "Landroid/view/View;->performClick()Z")
    )
)

/**
 * Presses the navigation button under a touch, found from the raw coordinates of the touch.
 */
internal object PivotBarGestureShowPressFingerprint : Fingerprint(
    name = "onShowPress",
    returnType = "V",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        methodCall(smali = "Landroid/view/MotionEvent;->getRawX()F"),
        methodCall(smali = "Landroid/view/MotionEvent;->getRawY()F"),
        fieldAccess(type = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;"),
        methodCall(smali = "Landroid/view/View;->setPressed(Z)V")
    )
)

/**
 * Long presses the navigation button under a touch, found from the raw coordinates of the touch.
 */
internal object PivotBarLongPressButtonFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;",
    returnType = "V",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        methodCall(smali = "Landroid/view/MotionEvent;->getRawX()F"),
        methodCall(smali = "Landroid/view/MotionEvent;->getRawY()F"),
        methodCall(smali = "Landroid/view/View;->performLongClick()Z")
    )
)

/**
 * Passes a scroll on the navigation bar to the view above it, at the raw coordinates of the touch.
 */
internal object PivotBarDispatchScrollFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;",
    returnType = "V",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        methodCall(smali = "Landroid/view/MotionEvent;->getRawY()F"),
        methodCall(smali = "Landroid/view/MotionEvent;->getRawX()F"),
        methodCall(smali = "Landroid/view/View;->dispatchTouchEvent(Landroid/view/MotionEvent;)Z")
    )
)

internal object PivotBarConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        string("com.google.android.apps.youtube.app.endpoint.flags"),
    )
)

internal object ImageEnumConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.STATIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        string("TAB_ACTIVITY_CAIRO"),
        opcode(Opcode.SPUT_OBJECT)
    ),
    custom = { _, classDef ->
        // Don't match our extension code.
        !classDef.type.startsWith("Lapp/morphe/")
    }
)

internal object SetEnumMapFingerprint : Fingerprint(
    // 20.26 also has the icon in a map that a constructor fills.
    name = "<clinit>",
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "yt_fill_bell_black_24"),
        methodCall(smali = "Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;", location = MatchAfterWithin(10)),
        methodCall(smali = "Ljava/util/EnumMap;->put(Ljava/lang/Enum;Ljava/lang/Object;)Ljava/lang/Object;", location = MatchAfterWithin(10))
    )
)

internal object InitializeBottomBarContainerFingerprint : Fingerprint(
    name = "run",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "bottom_bar_container"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = $$"Landroid/view/View;->addOnLayoutChangeListener(Landroid/view/View$OnLayoutChangeListener;)V"
        )
    )
)

/**
 * Every browse page is shown by this one fragment, and the endpoint it is handed names the page.
 * The browse request cannot be used instead, because a page served from cache makes no request.
 */
internal object BrowseFragmentOnCreateViewFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf(
        "Landroid/view/LayoutInflater;",
        "Landroid/view/ViewGroup;",
        "Landroid/os/Bundle;"
    ),
    filters = listOf(
        string("Browse Fragment was given a navigation endpoint without browse data."),
        // The endpoint of the page is read before it is checked for browse data.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchBeforeAnywhere()
        )
    )
)

/**
 * The search feed is its own fragment, so it does not go through the browse fragment when
 * the user returns to it from a channel.
 */
internal object SearchResultsFragmentOnCreateViewFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf(
        "Landroid/view/LayoutInflater;",
        "Landroid/view/ViewGroup;",
        "Landroid/os/Bundle;"
    ),
    filters = listOf(
        string("search_cache_key")
    )
)

/**
 * The search page, where the query is typed and the suggestions are shown.
 */
internal object SearchFragmentOnCreateViewFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    parameters = listOf(
        "Landroid/view/LayoutInflater;",
        "Landroid/view/ViewGroup;",
        "Landroid/os/Bundle;"
    ),
    filters = listOf(
        string("search-lens-button")
    )
)

/**
 * The page of the downloads, which is not a browse page.
 */
internal object DownloadsFragmentOnCreateViewFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    parameters = listOf(
        "Landroid/view/LayoutInflater;",
        "Landroid/view/ViewGroup;",
        "Landroid/os/Bundle;"
    ),
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "downloads_page_fragment_with_constraint_layout")
    )
)

/**
 * Controller of the tabs of a page with tabs, such as the tabs at the top of Home or the tabs of a channel.
 */
internal object TabListControllerFingerprint : Fingerprint(
    filters = listOf(
        string("Tab's description cannot be generated due to a formatting error.")
    )
)

/**
 * A tab is selected. Parameters: index of the tab, and two flags of the selection.
 */
internal object TabListControllerTabSelectedFingerprint : Fingerprint(
    classFingerprint = TabListControllerFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "Z", "Z"),
    filters = listOf(
        // Tab identifier of the TabRenderer of the selected tab.
        // Some versions read the TabRenderer from a typed field, and others cast it first.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;"
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("Ljava/lang/String;"),
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Tabs of the browse response (singleColumnBrowseResultsRenderer).
 * The tab protos are converted to tab items, that are cached in a field of the class.
 */
internal object BrowseResponseTabsFingerprint : Fingerprint(
    interfaces = listOf("Landroid/os/Parcelable;"),
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL, AccessFlags.DECLARED_SYNCHRONIZED),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        literal(58173949L),
        methodCall(name = "stream"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this"
        )
    )
)
