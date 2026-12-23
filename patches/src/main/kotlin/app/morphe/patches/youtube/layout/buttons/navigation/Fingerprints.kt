/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.buttons.navigation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.OpcodesFilter
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.parametersMatch
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.misc.navigation.ImageEnumConstructorFingerprint
import app.morphe.patches.youtube.misc.navigation.SearchFragmentOnCreateViewFingerprint
import app.morphe.patches.youtube.shared.ToolBarButtonFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef

internal const val PIVOT_BAR_CLASS = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;"

/**
 * Matches the static field of the icon enum value with the given name.
 */
internal open class IconEnumFingerprint(iconName: String) : Fingerprint(
    classFingerprint = ImageEnumConstructorFingerprint,
    filters = listOf(
        string(iconName),
        opcode(Opcode.SPUT_OBJECT, location = MatchAfterWithin(5))
    )
)

internal object WatchLaterIconEnumFingerprint : IconEnumFingerprint("WATCH_LATER")

internal object DownloadsIconEnumFingerprint : IconEnumFingerprint("OFFLINE_DOWNLOAD")

internal object HistoryIconEnumFingerprint : IconEnumFingerprint("WATCH_HISTORY")

/**
 * Finds the navigation button to select for a page, from the descriptor of the page.
 * The 'You' button is used for the pages of the local downloads library.
 */
internal object PagePivotIdentifierFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Lj$/util/Optional;",
    parameters = listOf("L"),
    filters = listOf(
        // Navigation endpoint the page was opened with.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "L"),
        string("FElibrary")
    )
)

internal object PivotBarItemBuilderFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "buildPivotBarItem",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("[B")
)

private val SET_VISIBILITY_METHOD_CALL = methodCall(
    opcode = Opcode.INVOKE_VIRTUAL,
    smali = "Landroid/view/View;->setVisibility(I)V"
)

internal object CreatePivotBarFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf(
        PIVOT_BAR_CLASS,
        "Landroid/widget/TextView;",
        "Ljava/lang/CharSequence;",
    ),
    filters = listOf(
        methodCall(definingClass = "Landroid/widget/TextView;", name = "setText"),
        opcode(Opcode.RETURN_VOID)
    )
)

internal object AnimatedNavigationTabsFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45680008L)
    )
)

/**
 * The feed page sets with an enum of its response if the navigation bar hides while scrolling.
 * The last match is the result of the enum conversion, and the navigation bar hides only if it is 2.
 */
internal object AutoHideNavigationBarOnFeedScrollingFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/support/v7/widget/RecyclerView;", "I", "I"),
    filters = listOf(
        methodCall("Landroid/view/ViewConfiguration;->get(Landroid/content/Context;)Landroid/view/ViewConfiguration;"),
        methodCall(
            smali = "Landroid/view/ViewConfiguration;->getScaledTouchSlop()I",
            location = MatchAfterWithin(5)
        ),
        fieldAccess(opcode = Opcode.IGET, type = "I"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("I"),
            returnType = "I",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * Called by any list when it scrolls, before its scroll listeners are called.
 */
internal object ListScrolledFingerprint : Fingerprint(
    definingClass = "Landroid/support/v7/widget/RecyclerView;",
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        methodCall(smali = "Landroid/support/v7/widget/RecyclerView;->onScrollChanged(IIII)V")
    )
)

/**
 * Scroll listener of the AI search results, which hides the navigation bar through the bottom bar controller,
 * and through the newer controller if the feature flag is on, whatever the page sets.
 */
internal object SearchResultsAutoHideNavigationBarFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/support/v7/widget/RecyclerView;", "I", "I"),
    filters = listOf(
        methodCall(smali = "Ljava/lang/Math;->abs(I)I"),
        // Bottom bar controller, which is not called if null.
        opcode(Opcode.CHECK_CAST),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Z", "Z"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        // Newer bottom bar controller.
        literal(45649805L),
        methodCall(returnType = "Z", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("Z", "Z"), returnType = "V"),
        // Header that follows the scroll.
        fieldAccess(opcode = Opcode.SGET_OBJECT, type = "Landroid/util/Property;")
    )
)

/**
 * Enum of the views at the bottom of the screen, such as the navigation bar and the miniplayer.
 * The app keeps the height of each of them, and places the other views above these heights.
 */
internal object BottomUiEnumFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        string("PIVOT_BAR"),
        string("BOTTOM_UI"),
        string("MINI_PLAYER")
    )
)

/**
 * Sets the height of one of the views at the bottom of the screen ([BottomUiEnumFingerprint]).
 */
internal object SetBottomUiHeightFingerprint : Fingerprint(
    returnType = "V",
    parameters = { listOf(BottomUiEnumFingerprint.originalClassDef.type, "I") },
    filters = listOf(
        methodCall(smali = "Ljava/util/EnumMap;->put(Ljava/lang/Enum;Ljava/lang/Object;)Ljava/lang/Object;")
    )
)

/**
 * Moves the navigation bar out of the screen while the miniplayer is dragged to be dismissed.
 * Other listeners of the same drag cancel autoplay, so only the navigation bar listener is hooked.
 * Before 21.23 the method of the navigation bar for this drag is empty.
 * 21.51+ has two of these methods, and a feature flag decides which one moves the navigation bar.
 */
internal object AutoHideNavigationBarOnDismissMiniplayerFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
        filters = listOf(
            resourceLiteral(ResourceType.DIMEN, "pivot_bar_cairo_height"),
            resourceLiteral(ResourceType.ATTR, "actionBarSize")
        )
    ),
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("F"),
    filters = listOf(
        opcode(Opcode.IGET),
        opcode(Opcode.IGET, location = MatchAfterImmediately()),
        opcode(Opcode.ADD_INT_2ADDR, location = MatchAfterImmediately()),
        opcode(Opcode.INT_TO_FLOAT, location = MatchAfterImmediately()),
        opcode(Opcode.MUL_FLOAT_2ADDR, location = MatchAfterImmediately()),
        opcode(Opcode.IPUT, location = MatchAfterImmediately()),
        opcode(Opcode.INVOKE_VIRTUAL, location = MatchAfterImmediately()),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately())
    )
)

internal object PivotBarStyleFingerprint : Fingerprint(
    definingClass = PIVOT_BAR_CLASS,
    returnType = "V",
    parameters = listOf("L"),
    filters = OpcodesFilter.opcodesToFilters(
        Opcode.INVOKE_STATIC,
        Opcode.MOVE_RESULT,
        Opcode.XOR_INT_2ADDR
    )
)

internal object PivotBarChangedFingerprint : Fingerprint(
    definingClass = PIVOT_BAR_CLASS,
    name = "onConfigurationChanged",
    returnType = "V",
    filters = OpcodesFilter.opcodesToFilters(
        Opcode.INVOKE_STATIC,
        Opcode.MOVE_RESULT
    )
)

/**
 * Adds the navigation bar height to the bottom room of the bar fixed at the bottom of some pages,
 * such as the reply bar of the comment replies. Only read when the navigation bar covers
 * the system navigation buttons. Not present in older targets.
 */
internal object CommentReplyPaddingFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45752241L)
    )
)

/**
 * 21.30+ Lays out the pane on the side of a page with two panes, such as the channel list of the
 * subscriptions on a tablet. With the navigation bar covering the system navigation buttons and
 * this flag, the pane is given the room for the navigation bar as bottom padding.
 */
internal object SidePaneBottomPaddingFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.DIMEN, "parent_view_width_in_wide_mode"),
        literal(45700803L),
        methodCall(
            definingClass = "Landroid/widget/FrameLayout;",
            name = "setPadding",
            location = MatchAfterWithin(15)
        )
    )
)

/**
 * Feature flags of the translucent navigation bar. 21.29 and older read each of them with a single
 * accessor method, newer targets read them inline in many classes, sometimes more than once in
 * the same method.
 */
internal val TRANSLUCENT_NAVIGATION_BAR_FEATURE_FLAGS = listOf(
    45630927L, // Blurred, translucent background of the navigation bar.
    NAVIGATION_BAR_COVERS_SYSTEM_BUTTONS_FLAG,
    FEED_BEHIND_NAVIGATION_BAR_FLAG,
    TRANSLUCENT_NAVIGATION_BAR_STYLE_FLAG
)

/**
 * Navigation bar also covers the system navigation buttons, which adds the room for them
 * to the navigation bar height.
 */
internal const val NAVIGATION_BAR_COVERS_SYSTEM_BUTTONS_FLAG = 45632194L

/**
 * Feed laid out behind the navigation bar instead of above it. The page then ends at the bottom
 * of the screen, and its list gets the navigation bar height as bottom padding.
 */
internal const val FEED_BEHIND_NAVIGATION_BAR_FLAG = 45631257L

/**
 * Translucent style of the navigation bar before Android 12, which tells the pages that they can be seen
 * through the bar, so they are laid out behind it. From Android 12 the blurred background tells it instead.
 */
internal const val TRANSLUCENT_NAVIGATION_BAR_STYLE_FLAG = 45633329L

internal object TranslucentNavigationBarFeatureFlagsFingerprint : Fingerprint(
    filters = listOf(
        anyInstruction(*TRANSLUCENT_NAVIGATION_BAR_FEATURE_FLAGS.map { literal(it) }.toTypedArray())
    )
)

/**
 * Sets the bottom padding of the navigation bar to the bottom window inset, the room for
 * the system navigation buttons when the bar is drawn behind them. The bar height also grows
 * by the same value, which is first stored in a field of the bar and then added to its height.
 */
internal object NavigationBarBottomPaddingFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = PIVOT_BAR_CLASS,
            type = "I"
        ),
        // Sets the bar height to its content height and the room in the field.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = PIVOT_BAR_CLASS,
            parameters = listOf(),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        methodCall(
            definingClass = PIVOT_BAR_CLASS,
            name = "setPadding",
            location = MatchAfterWithin(10)
        )
    )
)

/**
 * Draws the blurred background of the translucent navigation bar. If the canvas is hardware
 * accelerated, a copy of the watch layout, with the player, is drawn into a blurred render node,
 * then the bar color is drawn over it.
 */
internal object NavigationBarBlurDrawFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        filters = listOf(
            string("frostedGlassRenderNode")
        )
    ),
    name = "draw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        methodCall(smali = "Landroid/graphics/Canvas;->isHardwareAccelerated()Z"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(smali = "Landroid/view/View;->draw(Landroid/graphics/Canvas;)V")
    )
)

/**
 * Every call in [NavigationBarBlurDrawFingerprint] that draws the view behind the navigation bar
 * into the blur. Newer targets have a second call, used when the app keeps the recorded blur
 * until the size of the view changes.
 */
internal fun navigationBarBlurSourceDrawFingerprint(blurClass: ClassDef) = Fingerprint(
    definingClass = blurClass.type,
    name = "draw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        methodCall(smali = "Landroid/view/View;->draw(Landroid/graphics/Canvas;)V")
    )
)

/**
 * The draw method of [NavigationBarBlurDrawFingerprint] that keeps the recorded blur, 21.45+.
 * The last filter sets the field that tells the blur is recorded, right after the view is drawn into it.
 */
internal fun navigationBarBlurRecordedSetFingerprint(blurClass: ClassDef) = Fingerprint(
    definingClass = blurClass.type,
    name = "draw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        methodCall(smali = "Landroid/view/View;->draw(Landroid/graphics/Canvas;)V"),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this", type = "Z")
    )
)

/**
 * The read of the field set by [navigationBarBlurRecordedSetFingerprint], which decides if the recorded blur
 * is drawn again instead of drawing the view into it.
 */
internal fun navigationBarBlurRecordedGetFingerprint(blurClass: ClassDef, recordedField: String) = Fingerprint(
    definingClass = blurClass.type,
    name = "draw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", name = recordedField, type = "Z"),
        methodCall(smali = "Landroid/view/View;->draw(Landroid/graphics/Canvas;)V")
    )
)

/**
 * Gives the blurred background of the navigation bar its tint color, read from the theme.
 * The last filter calls the method that makes the tint paint, [NavigationBarBlurTintFingerprint].
 */
internal object NavigationBarBlurTintCallFingerprint : Fingerprint(
    definingClass = PIVOT_BAR_CLASS,
    filters = listOf(
        methodCall(smali = "Landroid/content/res/TypedArray;->getColor(II)I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("I"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        methodCall(
            smali = "$PIVOT_BAR_CLASS->setBackground(Landroid/graphics/drawable/Drawable;)V",
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Makes the tint paint of the blurred background of the navigation bar, drawn over the blur.
 * Resolved against the method called by [NavigationBarBlurTintCallFingerprint].
 */
internal object NavigationBarBlurTintFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        methodCall(smali = "Landroid/graphics/Paint;->setColor(I)V"),
        methodCall(smali = "Landroid/graphics/Paint;->setAlpha(I)V", location = MatchAfterWithin(4))
    )
)

/**
 * Reads the last query, which the search page shows in its text field, from the arguments of the page.
 */
internal object SearchFragmentOnCreateFingerprint : Fingerprint(
    classFingerprint = SearchFragmentOnCreateViewFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        string("query"),
        methodCall(
            smali = "Landroid/os/Bundle;->getString(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
            location = MatchAfterWithin(3)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Applies the system navigation bar color of the app theme to the window.
 */
internal object SystemNavigationBarColorFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/content/res/TypedArray;"),
    filters = listOf(
        methodCall(smali = "Landroid/content/res/TypedArray;->getColor(II)I"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        methodCall(smali = "Landroid/view/Window;->getNavigationBarColor()I"),
        methodCall(smali = "Landroid/view/Window;->setNavigationBarColor(I)V")
    )
)

/*
 * YouTube nav buttons.
 */

private object OldSearchButtonAccessibilityLabelFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/CharSequence;",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "menu_search")
    )
)

internal object OldSearchButtonVisibilityFingerprint : Fingerprint(
    classFingerprint = OldSearchButtonAccessibilityLabelFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            smali = "Landroid/view/MenuItem;->setShowAsAction(I)V"
        )
    )
)

internal object SearchResultButtonVisibilityFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    filters = listOf(
        literal(45423782L), // lens search button feature flags.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = $$"Landroid/view/View;->setOnClickListener(Landroid/view/View$OnClickListener;)V"
        ),
    )
)

internal object SearchButtonsVisibilityFingerprint : Fingerprint(
    classFingerprint = SearchFragmentOnCreateViewFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z"
        ),
        SET_VISIBILITY_METHOD_CALL, // clear button.
        SET_VISIBILITY_METHOD_CALL, // microphone button.
        SET_VISIBILITY_METHOD_CALL  // lens button.
    )
)

internal object PivotBarRendererFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("L"),
    returnType = "Lj$/util/Optional;",
    filters = listOf(
        literal(117501096L),
        opcode(Opcode.IF_NE),
        opcode(Opcode.CHECK_CAST),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT_RANGE,
            definingClass = "this",
            name = "<init>",
            returnType = "V"
        ),
        opcode(Opcode.RETURN_OBJECT)
    )
)

/**
 * Same method as [PivotBarRendererFingerprint].
 * Matches the renderer of the navigation buttons without labels.
 */
internal object PivotBarIconOnlyRendererFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("L"),
    returnType = "Lj$/util/Optional;",
    filters = listOf(
        literal(117501096L),
        literal(318370163L),
        opcode(Opcode.IF_NE, location = MatchAfterWithin(3)),
        opcode(Opcode.CHECK_CAST, location = MatchAfterWithin(6)),
        // The button without a label.
        methodCall(
            opcode = Opcode.INVOKE_DIRECT_RANGE,
            definingClass = "this",
            name = "<init>",
            returnType = "V"
        )
    )
)

/**
 * Order of a toolbar button in the menu of the toolbar.
 */
internal object ToolBarButtonOrderFingerprint : Fingerprint(
    classFingerprint = ToolBarButtonFingerprint,
    returnType = "I",
    parameters = listOf(),
    filters = listOf(
        literal(1000L)
    )
)

internal object ToolbarCastMenuItemInitializeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "castmediaroutebutton"),
        methodCall(name = "setShowAsAction")
    )
)

internal object ToolbarCastMenuItemVisibilityFingerprint : Fingerprint(
    classFingerprint = ToolbarCastMenuItemInitializeFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        methodCall(name = "setVisible")
    )
)

/**
 * The toolbar Cast button is shown only when the cast icon awareness allows it, such as with a cast device nearby.
 * Two experiments of the same feature, each read with the other. The flags are also read by the Companion button
 * and by the awareness itself, which are not matched.
 * 21.30+
 */
internal object ToolbarCastButtonAwarenessFeatureFlagFingerprint : Fingerprint(
    classFingerprint = ToolbarCastMenuItemInitializeFingerprint,
    filters = listOf(
        literal(45759129L)
    )
)

internal object ToolbarCastButtonAwarenessAlternateFeatureFlagFingerprint : Fingerprint(
    classFingerprint = ToolbarCastMenuItemInitializeFingerprint,
    filters = listOf(
        literal(45758238L)
    )
)

/**
 * Chooses the toolbar Cast button: the Cast button, or the Companion button, see [ToolbarCompanionButtonFingerprint].
 * The first parameter is the provider of the Cast button, and the second of the Companion button.
 * The providers give the button with the matched method call.
 * 21.45+
 */
internal object ToolbarCastButtonSelectionFingerprint : Fingerprint(
    parameters = listOf("L", "L", "L"),
    filters = listOf(
        literal(45826964L),
        literal(45690090L),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf(),
            returnType = "Ljava/lang/Object;"
        )
    )
)

/**
 * Sets the view of the toolbar Cast button: the media route button, or the entry point button,
 * which shows the companion icon with the cast icon awareness.
 * 21.30+
 */
internal object ToolbarCastButtonViewFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        literal(45690090L),
        resourceLiteral(ResourceType.LAYOUT, "castmediaroutebutton"),
        methodCall(name = "setShowAsAction")
    )
)

/**
 * The entry point button of the toolbar Cast button. The code that connects the toolbar Cast button
 * to the cast devices calls it after the same flag as [ToolbarCastButtonViewFingerprint].
 */
internal object ToolbarCastEntryPointButtonFingerprint : Fingerprint(
    parameters = listOf("Landroid/view/MenuItem;"),
    filters = listOf(
        methodCall(name = "getActionView"),
        checkCast("Lcom/google/android/libraries/youtube/mdx/mediaroute/entrypoint/MdxEntryPointButton;")
    )
)

/**
 * The code that connects the toolbar Cast button to the cast devices. It reads the flag again,
 * to know if the view of the button is the entry point button, see [ToolbarCastButtonViewFingerprint].
 * 21.30+
 */
internal object ToolbarCastButtonConnectionFingerprint : Fingerprint(
    filters = listOf(
        literal(45690090L),
        methodCall(reference = { ToolbarCastEntryPointButtonFingerprint.method })
    )
)

/**
 * The toolbar button that only opens the companion of the watch page, which the app adds instead of the Cast button.
 * 21.45+
 */
internal object ToolbarCompanionButtonFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/view/MenuItem;", "Landroid/content/Context;"),
    filters = listOf(
        newInstance("Landroid/support/v7/widget/AppCompatImageButton;"),
        resourceLiteral(ResourceType.STRING, "mdx_accessibility_cast_entry_point_name"),
        methodCall(name = "setActionView")
    )
)

/**
 * The id of the Companion button, which is the id of the Cast button.
 */
internal object ToolbarCompanionButtonIdFingerprint : Fingerprint(
    classFingerprint = ToolbarCompanionButtonFingerprint,
    returnType = "I",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "menu_cast")
    )
)

/**
 * Adds the buttons to the menu of a toolbar. The buttons are kept by their id.
 */
internal object ToolbarMenuCreateFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "Landroid/view/Menu;",
        "Landroid/view/MenuInflater;",
        "L",
        "Landroid/util/SparseArray;",
        "I",
        "Landroid/content/Context;"
    ),
    filters = listOf(
        string("Unhandled menu item %s")
    )
)

/**
 * The view of the toolbar Cast button, which the controller of the cast devices hides while casting
 * is not available. The method is final, so it is changed and not overridden by the subclass of the app.
 */
internal object MediaRouteButtonSetVisibilityFingerprint : Fingerprint(
    definingClass = "Landroidx/mediarouter/app/MediaRouteButton;",
    name = "setVisibility",
    returnType = "V",
    parameters = listOf("I")
)

internal object PivotBarRendererListFingerprint : Fingerprint(
    parameters = listOf("L"),
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "L"
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L"),
            returnType = "L",
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "L",
            location = MatchAfterWithin(5)
        ),
        // The new list is compared to the previous list.
        methodCall(smali = "Ljava/lang/Class;->isInstance(Ljava/lang/Object;)Z")
    )
)

/**
 * Creates a navigation bar item proto with a browse endpoint.
 * Parameters: browse id, label, icon type, icon only.
 */
internal object PivotBarItemProtoFactoryFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "L",
    parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;", "L", "Z"),
    filters = listOf(
        literal(117501096L)
    )
)

/**
 * Navigation bar used before the guide response is loaded.
 * The Subscriptions button is not added if the flag is enabled.
 */
internal object OfflineNavigationBarSubscriptionsFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45780222L),
        string("FEsubscriptions")
    )
)

internal object TopBarRendererPrimaryFilterFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET_OBJECT),
        checkCast(
            type = "Ljava/util/List;",
            location = MatchAfterWithin(5)
        ),
        opcode(
            opcode = Opcode.CHECK_CAST,
            location = MatchAfterWithin(3)
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "L",
            location = MatchAfterWithin(3)
        ),
        opcode(
            opcode = Opcode.CHECK_CAST,
            location = MatchAfterWithin(5)
        ),
        literal(120823052L),
    )
)

internal object TopBarRendererSecondaryFilterFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            smali = "Ljava/util/List;->iterator()Ljava/util/Iterator;"
        ),
        literal(120823052L),
    )
)

internal object SettingIntentFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "Landroid/content/Intent;",
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.MOVE_RESULT_OBJECT,
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L"),
            returnType = "Lcom/google/common/util/concurrent/ListenableFuture;",
            location = MatchAfterWithin(5)
        ),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("I"),
            location = MatchAfterWithin(5)
        )
    ),
    custom = { method, _ ->
        parametersMatch( // 21.25+
            method.parameters,
            listOf("Landroid/view/MenuItem;")
        ) || parametersMatch( // 21.24 and older
            method.parameters,
            listOf()
        )
    }
)

/**
 * Builds a proto list from a collection.
 * It returns the type of the list that [PivotBarRendererListFingerprint] sets.
 */
internal object ProtoListFromCollectionFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = { PivotBarRendererListFingerprint.instructionMatches[2].fieldReference.type },
    parameters = listOf("Ljava/util/Collection;")
)

/**
 * Enum constant names are obfuscated, so the icon type is found by its value.
 * The icon type is the third parameter of [PivotBarItemProtoFactoryFingerprint].
 */
internal object IconTypeFromValueFingerprint : Fingerprint(
    definingClass = { PivotBarItemProtoFactoryFingerprint.originalMethod.parameterTypes[2] },
    isStatic = true,
    returnType = { PivotBarItemProtoFactoryFingerprint.originalMethod.parameterTypes[2] },
    parameters = { listOf("I") }
)
