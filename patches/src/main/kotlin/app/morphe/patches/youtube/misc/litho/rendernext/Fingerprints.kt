/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.litho.rendernext

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import app.morphe.patches.shared.misc.proto.RenderNextEnablementCheckFingerprint
import app.morphe.util.indexOfFirstInstruction
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val PAINT_UNIT_PACKAGE =
    "Lcom/google/android/libraries/multiplatform/elements/paintunit"

internal const val PAINT_UNIT_CLASS = "$PAINT_UNIT_PACKAGE/PaintUnit;"
internal const val PAINT_UNIT_OWNER_CLASS = "$PAINT_UNIT_PACKAGE/PaintUnitOwner;"
internal const val PAINT_UNIT_LAYER_CLASS = "$PAINT_UNIT_PACKAGE/PaintUnitLayer;"

/**
 * Draws the paint units of a RenderNext view, such as its texts, in order.
 * Matches the root view and the node view groups and views.
 */
internal object PaintUnitOwnerOnDrawFingerprint : Fingerprint(
    interfaces = listOf(PAINT_UNIT_OWNER_CLASS),
    name = "onDraw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/util/ArrayList;"
        ),
        methodCall(
            definingClass = "Ljava/util/List;",
            name = "size"
        ),
        methodCall(
            definingClass = "Ljava/util/List;",
            name = "get"
        ),
        checkCast(PAINT_UNIT_CLASS),
        methodCall(
            definingClass = PAINT_UNIT_CLASS,
            parameters = listOf("Landroid/graphics/Canvas;")
        )
    )
)

/**
 * Draws the single paint unit of a RenderNext node view, after the paint units it draws as a node view,
 * such as a text with links or a "Read more" button.
 */
internal object SinglePaintUnitOwnerOnDrawFingerprint : Fingerprint(
    name = "onDraw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_SUPER,
            name = "onDraw"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = PAINT_UNIT_CLASS
        ),
        methodCall(
            definingClass = PAINT_UNIT_CLASS,
            parameters = listOf("Landroid/graphics/Canvas;")
        )
    )
)

/**
 * Sets the text layout of the RenderNext text paint unit, and the callback of the images in the text.
 */
internal object TextPaintUnitSetLayoutFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        methodCall(
            definingClass = "Landroid/text/style/ImageSpan;",
            name = "getDrawable"
        ),
        methodCall(
            definingClass = "Landroid/graphics/drawable/Drawable;",
            name = "setCallback"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Landroid/text/Layout;"
        ),
        methodCall(
            definingClass = "Landroid/text/Layout;",
            name = "getText"
        ),
        methodCall(
            definingClass = "Landroid/text/Spanned;",
            name = "getSpans"
        )
    ),
    // The layout is the last parameter, the only one in most versions.
    custom = { method, _ -> method.parameterTypes.lastOrNull() == "Landroid/text/Layout;" }
)

/**
 * The text of the RenderNext text paint unit. 21.49+ also gets the text of a paint unit
 * that draws its text as a paragraph instead of a text layout.
 */
internal object TextPaintUnitGetTextFingerprint : Fingerprint(
    classFingerprint = TextPaintUnitSetLayoutFingerprint,
    returnType = "Ljava/lang/CharSequence;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/text/Layout;"
        ),
        methodCall(
            definingClass = "Landroid/text/Layout;",
            name = "getText"
        )
    )
)

/**
 * The paint units drawn by a RenderNext layer.
 */
internal object PaintUnitLayerGetPaintUnitsFingerprint : Fingerprint(
    interfaces = listOf(PAINT_UNIT_LAYER_CLASS),
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/util/List;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/util/ArrayList;",
            location = MatchFirst()
        )
    )
)

/**
 * The bounds of a RenderNext paint unit, relative to the view that draws it.
 * The paint unit interface is not obfuscated, and has only this method that returns a rect,
 * a [android.graphics.RectF] before 21.09.
 */
internal object PaintUnitGetBoundsFingerprint : Fingerprint(
    definingClass = PAINT_UNIT_CLASS,
    parameters = listOf(),
    custom = { method, _ ->
        method.returnType == "Landroid/graphics/Rect;" || method.returnType == "Landroid/graphics/RectF;"
    }
)

/**
 * The id of the node that a RenderNext paint unit draws.
 */
internal object PaintUnitGetNodeIdFingerprint : Fingerprint(
    definingClass = PAINT_UNIT_CLASS,
    returnType = "I",
    parameters = listOf()
)

/**
 * Draws a RenderNext paint unit, where its bounds are, on the canvas of the view that draws it.
 */
internal object PaintUnitDrawFingerprint : Fingerprint(
    definingClass = PAINT_UNIT_CLASS,
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;")
)

/**
 * Draws the background color of a RenderNext node, such as the background of a card.
 */
internal object BackgroundPaintUnitDrawFingerprint : Fingerprint(
    interfaces = listOf(PAINT_UNIT_CLASS),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/Paint;"
        ),
        // The paint unit of the borders reads its color after the paint.
        methodCall(
            smali = "Landroid/graphics/Paint;->setColor(I)V",
            location = MatchAfterImmediately()
        )
    ),
    custom = { _, classDef ->
        classDef.instanceFields.any { it.type == PAINT_UNIT_OWNER_CLASS }
    }
)

/**
 * Draws the image of a RenderNext image paint unit, such as a thumbnail, an avatar or an icon.
 * 21.38+ has two of them, one for the images that are loaded and one for the animated images.
 */
internal object ImagePaintUnitDrawFingerprint : Fingerprint(
    interfaces = listOf("Landroid/graphics/drawable/Drawable\$Callback;"),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/drawable/Drawable;"
        ),
        methodCall(
            definingClass = "Landroid/graphics/drawable/Drawable;",
            name = "draw"
        )
    ),
    custom = { _, classDef ->
        classDef.fields.any { it.type == $$"Landroid/widget/ImageView$ScaleType;" }
    }
)

/**
 * Loads the animation of a RenderNext animation paint unit, such as the like button of a liked Short.
 */
internal object AnimationPaintUnitLoadFingerprint : Fingerprint(
    interfaces = listOf("Landroid/graphics/drawable/Drawable\$Callback;"),
    strings = listOf("No AnimatedVectorTypeSource provided for AnimatedVectorType.")
)

/**
 * Loads the image of an image source that the app makes itself, such as an icon.
 * It reads the type of the icon, whose name is the icon, then gets the drawable of that type.
 * Since 21.42 it is passed the image sources of the image paint unit.
 */
internal object ImageSourceIconFingerprint : Fingerprint(
    strings = listOf("Unknown CustomImageSource extension: "),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // The value of the icon type.
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterImmediately()),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("I"), location = MatchAfterImmediately()),
        methodCall(
            returnType = "Landroid/graphics/drawable/Drawable;",
            parameters = listOf("Landroid/content/Context;", "L"),
            location = MatchAfterWithin(10)
        ),
        // Gets the resource id of an image source that has the name of a resource, or 0.
        methodCall(returnType = "I", parameters = listOf("Landroid/content/Context;", "L"))
    )
)

/**
 * Gets the color of the theme that tints the icon of an image source, 21.31+.
 */
internal object ImageSourceTintFingerprint : Fingerprint(
    strings = listOf("Unknown CustomImageSource extension: "),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "Ljava/lang/Integer;",
            parameters = listOf("Landroid/content/Context;", "L")
        )
    )
)

/**
 * Lays out a RenderNext view group: the root view of an element, or a node view group in it.
 */
internal object PaintUnitOwnerLayoutFingerprint : Fingerprint(
    superclass = "Landroid/view/ViewGroup;",
    interfaces = listOf(PAINT_UNIT_OWNER_CLASS),
    name = "onLayout",
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I")
)

/**
 * Dispatches the touches of a RenderNext view group: the root view of an element, or a node view group in it.
 */
internal object PaintUnitOwnerTouchFingerprint : Fingerprint(
    superclass = "Landroid/view/ViewGroup;",
    interfaces = listOf(PAINT_UNIT_OWNER_CLASS),
    name = "dispatchTouchEvent",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;")
)

private const val ELEMENTS_PACKAGE = "Lcom/google/android/libraries/multiplatform/elements"

internal const val NODE_VIEW_INTERFACE = "$ELEMENTS_PACKAGE/NodeViewInterface;"

private const val NODE_TREE_PROCESSOR_INTERFACE = "$ELEMENTS_PACKAGE/NodeTreeProcessor;"

/**
 * The node tree processor of a RenderNext node view, which draws the element the view is a node of.
 */
internal object NodeViewGetProcessorFingerprint : Fingerprint(
    definingClass = NODE_VIEW_INTERFACE,
    returnType = NODE_TREE_PROCESSOR_INTERFACE,
    parameters = listOf()
)

/**
 * The path of element keys of a RenderNext node view, such as
 * "Key_VideoActionButtonWithVmInputController,1,0,1,0,video_action_bar_cell", given its node tree processor.
 */
internal object NodeViewGetKeyPathFingerprint : Fingerprint(
    definingClass = NODE_VIEW_INTERFACE,
    returnType = "Ljava/lang/String;",
    parameters = listOf(NODE_TREE_PROCESSOR_INTERFACE)
)

/**
 * Lays out a RenderNext node view group. Matches the node view classes.
 */
internal object NodeViewOnLayoutFingerprint : Fingerprint(
    interfaces = listOf(NODE_VIEW_INTERFACE),
    name = "onLayout",
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I")
)

internal const val NODE_TREE_PROCESSOR_CLASS =
    "Lcom/google/android/libraries/multiplatform/elements/runtime/NodeTreeProcessorImpl;"

internal const val ELEMENTS_RUNTIME_CLASS =
    "Lcom/google/android/libraries/multiplatform/elements/runtime/ElementsRuntimeImpl;"

private const val ELEMENTS_RETAINED_STATE_CLASS =
    "Lcom/google/android/libraries/multiplatform/elements/ElementsRetainedState;"

/**
 * Passes an element to a RenderNext node tree processor, which draws it in its root view.
 */
internal object NodeTreeProcessorSetElementFingerprint : Fingerprint(
    definingClass = NODE_TREE_PROCESSOR_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("[B", ELEMENTS_RETAINED_STATE_CLASS)
)

/**
 * The presenter that is the only caller of [NodeTreeProcessorSetElementFingerprint] in some builds,
 * such as 21.32, 21.40 and 21.41, which inline the method here and don't have it.
 * Matches the call that passes the element with the width of the list, and the cast of the processor
 * that the inlined code of the other branch starts with.
 */
internal object NodeTreeProcessorInlinedSetElementFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(
        string("RenderNextPresenter.ELEMENTS_SERVICES_KEY"),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            definingClass = NODE_TREE_PROCESSOR_INTERFACE,
            parameters = listOf("[B", "I", "I", ELEMENTS_RETAINED_STATE_CLASS)
        ),
        checkCast(NODE_TREE_PROCESSOR_CLASS, location = MatchAfterWithin(5))
    )
)

/**
 * Passes an element and the width of the list to a RenderNext node tree processor.
 */
internal object NodeTreeProcessorSetMeasuredElementFingerprint : Fingerprint(
    definingClass = NODE_TREE_PROCESSOR_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("[B", "I", "I", ELEMENTS_RETAINED_STATE_CLASS)
)

/**
 * Passes an element that is already parsed to the native code of a RenderNext node tree processor,
 * such as the items of a horizontal shelf. Matches the methods with and without the size of the list.
 */
internal object NodeTreeProcessorSetParsedElementFingerprint : Fingerprint(
    definingClass = NODE_TREE_PROCESSOR_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    custom = { method, _ ->
        // The parsed element is passed as the pointers of the message and of its arena, and not as bytes.
        method.indexOfFirstInstruction {
            val reference = getReference<MethodReference>()
            reference?.definingClass == NODE_TREE_PROCESSOR_CLASS
                    && reference.name.startsWith("jniSetElement")
                    && reference.parameterTypes.size >= 4
                    && reference.parameterTypes.take(4).all { it == "J" }
        } >= 0
    }
)

/**
 * Attaches a RenderNext node tree processor to the root view that draws its element.
 */
internal object NodeTreeProcessorAttachFingerprint : Fingerprint(
    definingClass = NODE_TREE_PROCESSOR_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        // Runtime of the processor, and the native handle of the processor.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = ELEMENTS_RUNTIME_CLASS),
        fieldAccess(opcode = Opcode.IGET_WIDE, definingClass = "this", type = "J"),
        methodCall(
            definingClass = ELEMENTS_RUNTIME_CLASS,
            name = "jniAttachNodeTreeProcessor"
        )
    )
)

/**
 * Applies the layout of an element to its RenderNext root view, which is measured again if its size changed.
 */
internal object RootViewApplyLayoutFingerprint : Fingerprint(
    superclass = "Landroid/view/ViewGroup;",
    filters = listOf(
        string("ElementsView.requestLayout")
    )
)

internal object RootViewOnMeasureFingerprint : Fingerprint(
    classFingerprint = RootViewApplyLayoutFingerprint,
    name = "onMeasure",
    returnType = "V",
    parameters = listOf("I", "I")
)

/**
 * Measures a RenderNext node again, and resizes its element if the size changed.
 */
internal object NodeTreeProcessorRelayoutNodeFingerprint : Fingerprint(
    definingClass = NODE_TREE_PROCESSOR_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "Ljava/lang/Object;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            definingClass = "this",
            name = "jniRelayout"
        )
    )
)

/**
 * Makes the text of a RenderNext text with its styles, before the text is measured.
 * Matches one method for the texts of a TextType proto and, in some versions,
 * one for the texts of a Paragraph.
 */
internal object RenderNextStyledTextFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Ljava/lang/CharSequence;",
    parameters = listOf(
        "Landroid/content/Context;",
        "Landroid/util/DisplayMetrics;",
        "L", // TextType or Paragraph.
        "Ljava/lang/CharSequence;",
        "L",
        "L",
        "L",
        "Ljava/util/Map;",
        "L",
        "L",
        "I"
    )
)

/**
 * The methods of the node tree processor that call its native code, which can lay out the texts of its element.
 * Also matches the constructor, which must not be hooked.
 */
internal object NodeTreeProcessorNativeCallFingerprint : Fingerprint(
    definingClass = NODE_TREE_PROCESSOR_CLASS,
    isStatic = false,
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            definingClass = "this"
        )
    )
)

/**
 * Called by the native code of RenderNext to measure a node, such as a text, with the Java code of the app.
 * 21.35+ also has measureV2, which returns the width and height as a long, and not as an array.
 */
internal object RenderNextMeasureNodeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC),
    parameters = listOf(
        "I", // Type of the node.
        "J",
        "J",
        "[J",
        "[J",
        "I", // Width and height measure specs.
        "I",
        "Z",
        "J", // Native pointer of the node tree processor.
        "I" // Id of the node.
    ),
    custom = { method, _ ->
        method.name == "measure" || method.name == "measureV2"
    }
)

/**
 * Converts an element of a list, such as the feed, and checks if RenderNext draws it.
 * The check reads an input stream of the bytes of the element. Matches every converter, in 20.51 and later.
 */
internal object RenderNextEnablementCheckResultFingerprint : Fingerprint(
    filters = listOf(
        // The input stream of the bytes of the element.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("[B", "I", "I", "Z")
        ),
        methodCall(
            reference = { RenderNextEnablementCheckFingerprint.method },
            location = MatchAfterWithin(2)
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * Lets the app draw the elements outside of the lists with RenderNext, such as the overlay of the Shorts player.
 */
internal object RenderNextUIFeatureFlagFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45649743L)
    )
)

/**
 * Attaches again the overlay of the Shorts player drawn with RenderNext, if it's kept for the same Short.
 */
internal object RenderNextShortsOverlayFeatureFlagFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45649742L)
    )
)

/**
 * Draws an element outside of a list, such as the overlay of the Shorts player, with RenderNext or Litho.
 * RenderNext needs the width the element is drawn in.
 */
internal object RenderNextUiPresenterFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf("Presenting RenderNext UI with unknown width"),
    filters = listOf(
        methodCall(reference = { RenderNextUIFeatureFlagFingerprint.method }),
        methodCall(smali = $$"Landroid/view/View$MeasureSpec;->getMode(I)I")
    )
)

/**
 * The presenter that draws a RenderNext element in a view of its own.
 * Matches the read of the services of RenderNext from their supplier, and the check that the
 * presentation gives them.
 */
internal object RenderNextElementsViewPresenterFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    strings = listOf(
        "RenderNextPresenter.ELEMENTS_SERVICES_KEY",
        "ElementsServices not provided in PresentContext so ElementsView cannot be initialized. Either provide it inside the PresentContext or call present with ElementsServices."
    ),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_INTERFACE, parameters = listOf(), returnType = "Ljava/lang/Object;"),
        checkCast("Lcom/google/android/libraries/multiplatform/elements/ElementsServices;"),
        opcode(Opcode.IF_NEZ, location = MatchAfterWithin(3))
    )
)

/**
 * Gives the services of RenderNext to the presentation of the elements of a list.
 * Matches the read of the supplier of the services.
 */
internal object ElementsServicesDecoratorFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "L", "I"),
    filters = listOf(
        string("RenderNextPresenter.ELEMENTS_SERVICES_KEY"),
        fieldAccess(definingClass = "this", opcode = Opcode.IGET_OBJECT),
        string("RenderNextPresenter.LOCAL_ELEMENTS_SERVICES_KEY")
    )
)

/**
 * Matches the write of the supplier of the services.
 */
internal object ElementsServicesDecoratorConstructorFingerprint : Fingerprint(
    classFingerprint = ElementsServicesDecoratorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    filters = listOf(
        fieldAccess(
            reference = { ElementsServicesDecoratorFingerprint.instructionMatches[1].fieldReference },
            opcodes = listOf(Opcode.IPUT_OBJECT)
        )
    )
)

/**
 * Builds the configuration of RenderNext from the feature flags of the app.
 * Matches the read of the first flag. 21.33+
 */
internal object RenderNextConfigFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    filters = listOf(
        literal(45822394L)
    )
)

/**
 * Presents an element of a list with RenderNext, or with Litho if RenderNext can't draw it.
 * Matches the check that the element is meant to be drawn with RenderNext, its class.
 */
internal object HybridElementPresenterFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf(
        "HybridElementPresenter requires a known width to use RenderNext.",
        "HybridElementPresenter: ElementsServices not provided through builder or PresentContext."
    ),
    filters = listOf(
        opcode(Opcode.INSTANCE_OF)
    )
)

/**
 * The constructor of the presenters of a list, given as the providers of the presenters by the
 * class of the item they present. Matches the call to the constructor of the superclass.
 */
internal object PresenterViewPoolConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf("Ljava/util/Map;", "Ljava/util/Map;"),
    strings = listOf(
        "Duplicate keys are not allowed in the maps provided to BasePresenterViewPool.Repeated entries: "
    ),
    filters = listOf(
        methodCall(smali = "Ljava/lang/Object;-><init>()V", location = MatchFirst())
    )
)

/**
 * Gives the view type of an item of a list: the index of the presenter registered for its class,
 * or -1 if the list has none, and then the item is drawn as an empty space.
 * Matches the read of the view types by class.
 */
internal object PresenterViewTypeFingerprint : Fingerprint(
    classFingerprint = PresenterViewPoolConstructorFingerprint,
    returnType = "I",
    parameters = listOf("Ljava/lang/Object;"),
    strings = listOf("AutoValue_"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/util/Map;"),
        methodCall(
            smali = "Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Registers the factory of the presenter of the items of a class.
 */
internal object RegisterPresenterFactoryFingerprint : Fingerprint(
    classFingerprint = PresenterViewPoolConstructorFingerprint,
    returnType = "V",
    parameters = listOf("Ljava/lang/Class;", "L"),
    strings = listOf(
        "Attempted to register a presenter factory with the same model type twice.model=%s  registered=%s  new=%s"
    )
)

/**
 * Creates the presenter of a view type. Matches the cast of the provider of the presenter.
 */
internal object CreatePresenterFingerprint : Fingerprint(
    classFingerprint = PresenterViewPoolConstructorFingerprint,
    returnType = "L",
    parameters = listOf("I", "Landroid/view/ViewGroup;"),
    filters = listOf(
        methodCall(smali = "Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
        opcode(Opcode.INVOKE_INTERFACE, location = MatchAfterImmediately())
    )
)

/**
 * The factory that gives the presenter of a provider, as the app registers the presenter of
 * the elements drawn with RenderNext. Matches the read of the provider.
 */
internal object ProviderPresenterFactoryFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Landroid/view/ViewGroup;"),
    filters = listOf(
        opcode(Opcode.IGET_OBJECT, location = MatchFirst()),
        opcode(Opcode.INVOKE_INTERFACE, location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())
    ),
    custom = { method, classDef ->
        classDef.interfaces.contains(RegisterPresenterFactoryFingerprint.method.parameterTypes[1].toString()) &&
                method.implementation?.instructions?.firstOrNull()
                    ?.getReference<FieldReference>()?.type ==
                CreatePresenterFingerprint.instructionMatches[2].instruction.getReference<TypeReference>()!!.type
    }
)

/**
 * Calls the item touch listeners of a list in a loop. Matches two methods: the one that finds
 * the listener that intercepts a touch, and the one that cancels the touch of the other listeners.
 */
internal object RecyclerViewItemTouchListenersFingerprint : Fingerprint(
    definingClass = "Landroid/support/v7/widget/RecyclerView;",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
    filters = listOf(
        methodCall(smali = "Ljava/util/ArrayList;->size()I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_GE, location = MatchAfterWithin(4)),
        methodCall(
            smali = "Ljava/util/ArrayList;->get(I)Ljava/lang/Object;",
            location = MatchAfterImmediately()
        )
    )
)
