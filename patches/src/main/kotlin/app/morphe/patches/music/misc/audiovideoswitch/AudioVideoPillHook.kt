/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patcher.util.getMutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.music.interaction.jam.addBridge
import app.morphe.patches.music.video.information.onMusicCreateHook
import app.morphe.patches.music.video.information.videoInformationMethodRef
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val TOGGLE =
    "Lcom/google/android/apps/youtube/music/player/audiovideoswitcher/ui/AudioVideoSwitcherToggleView;"
private const val CLICK_LISTENER = "Landroid/view/View\$OnClickListener;"
private const val HANDLE_CLICK = "patch_atvHandlePillClick"
private const val NATIVE_ACCESS = "patch_atvCanSwitchNatively"
private const val TRACK_INFO = "patch_atvSetTrackInfo"
private const val CROSSFADE_GUARD =
    "Lapp/morphe/extension/music/patches/CrossfadePatch;->shouldBlockVideoToggle(Ljava/lang/Object;)Z"

private inline fun <reified T> Instruction.reference(): T? =
    (this as? ReferenceInstruction)?.reference as? T

// Same setter path as Crossfade. The underlying store is updated before creating the target
// player, and the existing native broadcast is issued once the queue confirms the target.
private fun installSilentModeBridge(
    dispatcher: String,
    extension: String,
    provider: FieldReference,
    setter: Method,
    audio: FieldReference,
    video: FieldReference,
) {
    val broadcast = setter.code().mapNotNull { it.reference<MethodReference>() }
        .singleOrNull { it.parameterTypes == listOf("Ljava/lang/Object;") && it.returnType == "V" }
        ?: return
    val holder = setter.code().firstOrNull { it.opcode == Opcode.IGET_OBJECT }
        ?.reference<FieldReference>() ?: return
    val owner = classDefBy(broadcast.definingClass)
    val broadcaster = owner.methods.singleOrNull {
        it.name == broadcast.name && it.parameterTypes == broadcast.parameterTypes && it.returnType == "V"
    } ?: return
    val store = broadcaster.code().filter { it.opcode == Opcode.INVOKE_VIRTUAL }
        .mapNotNull { it.reference<MethodReference>() }
        .singleOrNull {
            it.definingClass == owner.type && it.parameterTypes == broadcast.parameterTypes && it.returnType == "V"
        } ?: return
    mutableClassDefBy(owner.type).addBridge(
        "patch_atvSilentStore", listOf("Ljava/lang/Object;"), "V", 2,
        body = """
            invoke-virtual {p0, p1}, $store
            return-void
        """,
    )
    mutableClassDefBy(provider.type).addBridge(
        "patch_atvSilentProvider", listOf("Ljava/lang/Object;"), "V", 3,
        body = """
            iget-object v0, p0, $holder
            check-cast v0, ${owner.type}
            invoke-virtual {v0, p1}, ${owner.type}->patch_atvSilentStore(Ljava/lang/Object;)V
            return-void
        """,
    )
    mutableClassDefBy(dispatcher).apply {
        interfaces.add("${extension.removeSuffix(";")}\$NativeSilentModeAccess;")
        addBridge(
            "patch_atvSetModeSilently", listOf("Z"), "V", 4,
            body = """
                iget-object v0, p0, $provider
                if-eqz p1, :audio
                sget-object v1, $video
                goto :store
                :audio
                sget-object v1, $audio
                :store
                invoke-virtual {v0, v1}, ${provider.type}->patch_atvSilentProvider(Ljava/lang/Object;)V
                return-void
            """,
        )
    }
}

private fun Method.code() = implementation!!.instructions.toList()

internal fun installAudioVideoPillHook(extension: String) {
    val binding = Fingerprint(
        name = "<init>",
        filters = listOf(
            resourceLiteral(ResourceType.LAYOUT, "audio_video_switch_toggle"),
            resourceLiteral(ResourceType.ID, "audio_video_switch_toggle"),
            opcode(Opcode.NEW_INSTANCE),
            methodCall(name = "<init>", opcode = Opcode.INVOKE_DIRECT),
            methodCall(
                definingClass = TOGGLE,
                name = "setOnClickListener",
                parameters = listOf(CLICK_LISTENER),
            ),
        ),
    ).match()
    val controller = binding.originalClassDef
    // Resolve the constructor adjacent to setOnClickListener. Some versions
    // share this synthetic listener among several unrelated views.
    val listenerConstructor = binding.originalMethod.code()
        .getOrNull(binding.instructionMatches.last().index - 1)
        ?.reference<MethodReference>() ?: error("Missing audio/video pill click listener")
    require(listenerConstructor.name == "<init>")
    val click = classDefBy(listenerConstructor.definingClass).methods.single {
        it.name == "onClick" && it.parameterTypes == listOf("Landroid/view/View;")
    }
    val clickCode = click.code()
    val clickIndex = clickCode.withIndex().mapNotNull { (index, instruction) ->
        val cast = instruction.opcode == Opcode.CHECK_CAST && instruction.reference<TypeReference>()?.type == controller.type
        val read = instruction.opcode == Opcode.IGET_OBJECT && instruction.reference<FieldReference>()?.type == controller.type
        val dispatch = clickCode.getOrNull(index + 1) as? TwoRegisterInstruction ?: return@mapNotNull null
        val register = instruction as? OneRegisterInstruction ?: return@mapNotNull null
        (index + 1).takeIf { (cast || read) && dispatch.opcode == Opcode.IGET_OBJECT &&
            dispatch.registerB == register.registerA && dispatch.reference<FieldReference>()?.definingClass == controller.type }
    }.singleOrNull() ?: error("Cannot uniquely resolve the audio/video pill controller dispatch in $click")
    val dispatch = clickCode[clickIndex] as TwoRegisterInstruction
    val receiver = dispatch.registerB
    val scratch = dispatch.registerA

    val unavailable = Fingerprint(
        parameters = emptyList(),
        returnType = "V",
        filters = listOf(resourceLiteral(ResourceType.STRING, "av_switch_video_unavailable")),
    ).match().originalMethod
    val dispatcher = classDefBy(unavailable.definingClass)
    val dispatcherField = controller.fields.single { it.type == dispatcher.type }
    val switchCall = clickCode.mapNotNull { it.reference<MethodReference>() }.distinct().single {
        it.definingClass == dispatcher.type && it.parameterTypes.isEmpty() &&
            it.returnType == "V" && it.name != unavailable.name
    }
    require(clickCode.any { it.reference<MethodReference>() == unavailable })
    val nativeSwitch = dispatcher.methods.single {
        it.name == switchCall.name && it.parameterTypes.isEmpty() && it.returnType == "V"
    }
    val modeType = Fingerprint(
        name = "<clinit>",
        filters = listOf(string("ATV_PREFERRED_USER_TRIGGERED"), string("OMV_PREFERRED_USER_TRIGGERED")),
    ).match().originalClassDef.type
    val access = resolvePillAccessCheck(nativeSwitch, dispatcher.methods, modeType)

    val render = controller.methods.single { method ->
        method.parameterTypes == listOf("Z") && method.implementation?.instructions?.any {
            it.reference<MethodReference>()?.let { ref ->
                ref.definingClass == TOGGLE && ref.name == "setAlpha" && ref.parameterTypes == listOf("F")
            } == true
        } == true
    }
    val renderCode = render.code()
    val alphaIndex = renderCode.indices.singleOrNull { index ->
        val ref = renderCode[index].reference<MethodReference>()
        ref?.definingClass == TOGGLE && ref.name == "setAlpha" && ref.parameterTypes == listOf("F")
    } ?: error("Cannot uniquely resolve audio/video pill alpha in $render")
    val alphaCall = renderCode[alphaIndex] as? FiveRegisterInstruction
        ?: error("Unexpected audio/video pill alpha invoke format in $render")
    require(alphaCall.registerCount == 2) { "Invalid audio/video pill alpha arguments in $render" }
    val availability = renderCode.getOrNull(alphaIndex + 1)
    val availableField = availability?.reference<FieldReference>()
    require(availability?.opcode == Opcode.IPUT_BOOLEAN && availableField?.definingClass == controller.type) {
        "Missing audio/video pill availability write in $render"
    }
    val toggleField = controller.fields.single { it.type == TOGGLE }
    val selection = Fingerprint(
        definingClass = TOGGLE,
        parameters = listOf("Z"),
        returnType = "V",
        filters = listOf(
            opcode(Opcode.IPUT_BOOLEAN),
            methodCall(definingClass = TOGGLE, name = "setContentDescription"),
        ),
    ).match()
    val audioSelected = selection.originalMethod.code().mapNotNull {
        it.reference<FieldReference>()?.takeIf { ref ->
            it.opcode == Opcode.IPUT_BOOLEAN && ref.definingClass == TOGGLE && ref.type == "Z"
        }
    }.distinct().singleOrNull() ?: error("Cannot uniquely resolve audio/video selection in ${selection.originalMethod}")
    val toggle = classDefBy(TOGGLE)
    val iconTint = toggle.methods.single { method ->
        method.parameterTypes == listOf("Z") && method.returnType == "V" &&
            method.implementation?.instructions?.count {
                it.reference<MethodReference>()?.let { ref ->
                    ref.definingClass == "Landroid/widget/ImageView;" && ref.name == "setImageTintList"
                } == true
            }?.let { it >= 2 } == true
    }
    val tintSelectors = iconTint.code().mapNotNull { it.reference<MethodReference>() }.distinct().filter {
        it.definingClass == TOGGLE && it.parameterTypes == listOf("Z") &&
            it.returnType == "Landroid/content/res/ColorStateList;"
    }
    val tintSelector = tintSelectors.singleOrNull()?.let { selector ->
        toggle.methods.single { it.name == selector.name && it.parameterTypes == selector.parameterTypes &&
            it.returnType == selector.returnType }
    }
    require(tintSelectors.isEmpty() || tintSelector != null) { "Ambiguous audio/video icon tint selector" }
    val tintAvailability = tintSelector?.code()?.withIndex()?.single { (_, instruction) ->
        instruction.opcode == Opcode.IGET_BOOLEAN && instruction.reference<FieldReference>()?.definingClass == TOGGLE
    }
    val tintAvailabilityRegister = tintAvailability?.value as? TwoRegisterInstruction
    if (tintSelector != null) {
        require(tintAvailabilityRegister != null &&
            tintAvailabilityRegister.registerB == tintSelector.implementation!!.registerCount - 2 &&
            tintAvailabilityRegister.registerA != tintAvailabilityRegister.registerB) {
            "Unsupported audio/video icon tint selector"
        }
    }

    installPlaybackTypeHook(extension)
    tintAvailabilityRegister?.let { registers ->
        tintSelector.getMutableMethod().addInstructions(
            tintAvailability.index + 1,
            """
                invoke-static {p0, v${registers.registerA}}, $extension->renderPillAvailable(Landroid/view/View;Z)Z
                move-result v${registers.registerA}
            """,
        )
    }
    val tintInvoke = if (AccessFlags.PRIVATE.isSet(iconTint.accessFlags)) "invoke-direct" else "invoke-virtual"
    mutableClassDefBy(TOGGLE).apply {
        interfaces.add("${extension.removeSuffix(";")}\$PillAppearance;")
        addBridge(
            "patch_atvRefreshIcons", emptyList(), "V", 2,
            body = """
                iget-boolean v0, p0, $audioSelected
                $tintInvoke {p0, v0}, $iconTint
                return-void
            """,
        )
    }
    mutableClassDefBy(dispatcher.type).addBridge(
        NATIVE_ACCESS, emptyList(), "Z", 2,
        body = """
            ${access.invoke} {p0}, ${access.target}
            move-result v0
            return v0
        """,
    )
    mutableClassDefBy(dispatcher.type).apply {
        interfaces.add("${extension.removeSuffix(";")}\$NativeClickAccess;")
        val invoke = if (AccessFlags.PRIVATE.isSet(nativeSwitch.accessFlags)) "invoke-direct" else "invoke-virtual"
        addBridge(
            "patch_atvRunNativeSwitch", emptyList(), "V", 2,
            body = """
                invoke-virtual {p0}, ${dispatcher.type}->$NATIVE_ACCESS()Z
                move-result v0
                if-eqz v0, :done
                $invoke {p0}, $nativeSwitch
                :done
                return-void
            """,
        )
    }
    // Use the same broadcasting mode provider as Crossfade, independently of patch selection.
    val provider = dispatcher.fields.mapNotNull { field ->
        val owner = runCatching { classDefBy(field.type) }.getOrNull() ?: return@mapNotNull null
        val getter = owner.methods.singleOrNull {
            it.parameterTypes.isEmpty() && it.returnType == modeType
                && AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags)
        } ?: return@mapNotNull null
        val setter = owner.methods.singleOrNull {
            it.parameterTypes == listOf(modeType) && it.returnType == "V" &&
                AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags)
        } ?: return@mapNotNull null
        Triple(field, setter, getter)
    }.singleOrNull()
    val modeClass = classDefBy(modeType)
    val modes = modeClass.fields.filter {
        it.type == modeType && AccessFlags.ENUM.isSet(it.accessFlags)
    }.toList()
    if (provider != null && modes.size >= 2) {
        val (field, setter, getter) = provider
        mutableClassDefBy(dispatcher.type).apply {
            interfaces.add("${extension.removeSuffix(";")}\$NativeModeAccess;")
            val audioCheck = nativeSwitch.code().filter {
                it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE
            }.mapNotNull { it.reference<MethodReference>() }.distinct().singleOrNull {
                it.definingClass == field.type && it.parameterTypes == listOf(modeType) && it.returnType == "Z"
            }
            if (audioCheck != null) {
                interfaces.add("${extension.removeSuffix(";")}\$NativeModeReadAccess;")
                addBridge(
                    "patch_atvIsAudioMode", emptyList(), "Z", 2,
                    body = """
                        iget-object v0, p0, $field
                        invoke-virtual {v0}, $getter
                        move-result-object v0
                        invoke-static {v0}, $audioCheck
                        move-result v0
                        return v0
                    """,
                )
            }
            addBridge(
                "patch_atvPublishMode", listOf("Z"), "V", 4,
                body = """
                    iget-object v0, p0, $field
                    if-eqz p1, :audio
                    sget-object v1, ${modes[1]}
                    goto :publish
                    :audio
                    sget-object v1, ${modes[0]}
                    :publish
                    invoke-virtual {v0, v1}, $setter
                    return-void
                """,
            )
        }
        installSilentModeBridge(dispatcher.type, extension, field, setter, modes[0], modes[1])
    }
    mutableClassDefBy(controller.type).addBridge(
        HANDLE_CLICK, emptyList(), "Z", 5,
        body = """
            invoke-static {}, $extension->canHandlePillClick()Z
            move-result v0
            if-eqz v0, :stock
            iget-object v3, p0, $dispatcherField
            invoke-virtual {v3}, ${dispatcher.type}->$NATIVE_ACCESS()Z
            move-result v0
            iget-boolean v1, p0, $availableField
            iget-object v2, p0, $toggleField
            iget-boolean v2, v2, $audioSelected
            invoke-static {v3, v0, v1, v2}, $extension->handlePillClick(Ljava/lang/Object;ZZZ)Z
            move-result v0
            return v0
            :stock
            return v0
        """,
    )
    click.getMutableMethod().apply {
        addInstructionsWithLabels(
            clickIndex,
            """
                invoke-virtual {v$receiver}, ${controller.type}->$HANDLE_CLICK()Z
                move-result v$scratch
                if-eqz v$scratch, :stock
                return-void
            """,
            ExternalLabel("stock", implementation!!.instructions[clickIndex]),
        )
    }
    render.getMutableMethod().replaceInstruction(
        alphaIndex,
        "invoke-static {v${alphaCall.registerC}, v${alphaCall.registerD}}, " +
            "$extension->applyPillAlpha(Landroid/view/View;F)V",
    )
}

internal data class PillAccessCheck(val target: Method, val invoke: String)

private val optionalTypes = setOf("Ljava/util/Optional;", "Lj\$/util/Optional;")
private val gotos = setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32)

internal fun resolvePillAccessCheck(
    switch: Method,
    dispatcherMethods: Iterable<Method>,
    modeType: String,
): PillAccessCheck {
    val code = switch.implementation?.instructions?.toList().orEmpty()
    val candidate = findPillAccessCheck(switch, dispatcherMethods, modeType, code)
    return checkNotNull(candidate) {
        "Unknown audio/video pill access check in $switch " +
            "(entry: ${code.take(6).joinToString { it.opcode.name }}). " +
            "Could not verify the native mode and subscription branches before installing the hook."
    }
}

private fun findPillAccessCheck(
    switch: Method,
    dispatcherMethods: Iterable<Method>,
    modeType: String,
    code: List<Instruction>,
): PillAccessCheck? {
    val implementation = switch.implementation ?: return null
    if (AccessFlags.STATIC.isSet(switch.accessFlags) || switch.parameterTypes.isNotEmpty() ||
        implementation.tryBlocks.isNotEmpty()
    ) return null

    val addresses = IntArray(code.size)
    var address = 0
    code.forEachIndexed { index, instruction ->
        addresses[index] = address
        address += instruction.codeUnits
    }

    // The receiver can be moved before the invoke. Crossfade may also have
    // inserted its own early return ahead of the stock access check.
    val receiver = mutableSetOf(implementation.registerCount - 1)
    var callIndex = nextPillOperation(code, 0, receiver) ?: return null
    if (code[callIndex].reference<MethodReference>().toString() == CROSSFADE_GUARD) {
        callIndex = afterCrossfadeGuard(code, addresses, callIndex, receiver) ?: return null
        callIndex = nextPillOperation(code, callIndex, receiver) ?: return null
    }
    val call = code[callIndex]
    val callReceiver = call.singleArgumentRegister() ?: return null
    if (callReceiver !in receiver) return null
    val reference = call.reference<MethodReference>() ?: return null
    if (reference.definingClass != switch.definingClass || reference.returnType != "Z" ||
        reference.parameterTypes.isNotEmpty()
    ) return null
    val target = dispatcherMethods.singleOrNull {
        it.definingClass == reference.definingClass && it.name == reference.name &&
            it.parameterTypes.isEmpty() && it.returnType == "Z" && it.implementation != null
    } ?: return null
    if (AccessFlags.STATIC.isSet(target.accessFlags)) return null
    val isPrivate = AccessFlags.PRIVATE.isSet(target.accessFlags)
    val invoke = when (call.opcode) {
        Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE -> if (isPrivate) "invoke-direct" else return null
        Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE -> if (!isPrivate) "invoke-virtual" else return null
        else -> return null
    }

    val result = code.getOrNull(callIndex + 1) as? OneRegisterInstruction ?: return null
    if (result.opcode != Opcode.MOVE_RESULT) return null
    val predicate = mutableSetOf(result.registerA)
    val branchIndex = (callIndex + 2 until code.size).firstOrNull {
        !followPillSetup(code[it], predicate, objectMoves = false)
    } ?: return null
    val branch = code[branchIndex]
    if (branch.opcode !in setOf(Opcode.IF_EQZ, Opcode.IF_NEZ) ||
        (branch as OneRegisterInstruction).registerA !in predicate
    ) return null

    val branchTarget = addresses.binarySearch(addresses[branchIndex] + (branch as OffsetInstruction).codeOffset)
    val allowedStart = if (branch.opcode == Opcode.IF_NEZ) branchTarget else branchIndex + 1
    val deniedStart = if (branch.opcode == Opcode.IF_NEZ) branchIndex + 1 else branchTarget
    val allowed = pillBranch(code, addresses, allowedStart) ?: return null
    val denied = pillBranch(code, addresses, deniedStart) ?: return null
    val modeUpdates = code.indices.filter { i ->
        val method = code[i].reference<MethodReference>()
        method?.returnType == "V" && method.parameterTypes == listOf(modeType)
    }
    val promotionReads = code.indices.filter { i ->
        val method = code[i].reference<MethodReference>()
        method != null && method.definingClass in optionalTypes && method.name == "get" &&
            method.parameterTypes.isEmpty() && method.returnType == "Ljava/lang/Object;"
    }
    val readsDispatcherPromotion = denied.any { i ->
        val method = code[i].reference<MethodReference>()
        method != null && method.definingClass == switch.definingClass &&
            method.parameterTypes.isEmpty() && method.returnType in optionalTypes
    }
    if (modeUpdates.none { it in allowed } || modeUpdates.any { it in denied } ||
        !readsDispatcherPromotion || promotionReads.none { it in denied } || promotionReads.any { it in allowed } ||
        allowed.any { it <= branchIndex } || denied.any { it <= branchIndex }
    ) return null
    return PillAccessCheck(target, invoke)
}

private fun nextPillOperation(code: List<Instruction>, start: Int, receiver: MutableSet<Int>): Int? =
    (start until code.size).firstOrNull { !followPillSetup(code[it], receiver, objectMoves = true) }

private fun Instruction.singleArgumentRegister(): Int? = when (this) {
    is FiveRegisterInstruction -> registerC.takeIf { registerCount == 1 }
    is RegisterRangeInstruction -> startRegister.takeIf { registerCount == 1 }
    else -> null
}

/** Recognize Crossfade's injected early return. Keep it in the native dispatcher. */
private fun afterCrossfadeGuard(
    code: List<Instruction>,
    addresses: IntArray,
    callIndex: Int,
    receiver: MutableSet<Int>,
): Int? {
    val call = code[callIndex]
    val callReceiver = call.singleArgumentRegister() ?: return null
    if (call.opcode !in setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE) ||
        callReceiver !in receiver
    ) return null
    val result = code.getOrNull(callIndex + 1) as? OneRegisterInstruction ?: return null
    val branchIndex = callIndex + 2
    val branch = code.getOrNull(branchIndex) as? OneRegisterInstruction ?: return null
    if (result.opcode != Opcode.MOVE_RESULT || branch.opcode != Opcode.IF_EQZ ||
        branch.registerA != result.registerA || code.getOrNull(branchIndex + 1)?.opcode != Opcode.RETURN_VOID
    ) return null
    val resume = addresses.binarySearch(addresses[branchIndex] + (branch as OffsetInstruction).codeOffset)
    if (resume <= branchIndex + 1) return null
    receiver.remove(result.registerA)
    return resume
}

/** Follow the value that will be used as the dispatch receiver or branch predicate. */
private fun followPillSetup(
    instruction: Instruction,
    tracked: MutableSet<Int>,
    objectMoves: Boolean,
): Boolean {
    when (instruction.opcode) {
        Opcode.NOP -> return true
        Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST, Opcode.CONST_HIGH16 -> {
            tracked.remove((instruction as OneRegisterInstruction).registerA)
        }
        Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16,
        Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16 -> {
            val move = instruction as TwoRegisterInstruction
            val copiesObject = when (instruction.opcode) {
                Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16 -> true
                else -> false
            }
            val copiesValue = copiesObject == objectMoves
            if (copiesValue && move.registerB in tracked) tracked.add(move.registerA)
            else tracked.remove(move.registerA)
        }
        else -> return false
    }
    return true
}

/** Get the reachable instructions from one branch without crossing a return. */
private fun pillBranch(code: List<Instruction>, addresses: IntArray, start: Int): Set<Int>? {
    val visited = mutableSetOf<Int>()
    val pending = ArrayDeque<Int>()
    pending.add(start)
    while (pending.isNotEmpty()) {
        val index = pending.removeLast()
        val instruction = code.getOrNull(index) ?: return null
        if (!visited.add(index)) continue
        val opcode = instruction.opcode
        if (instruction is OffsetInstruction) {
            if (opcode !in gotos && opcode !in Opcode.IF_EQ..Opcode.IF_LEZ) return null
            pending.add(addresses.binarySearch(addresses[index] + instruction.codeOffset))
        }
        if (opcode.canContinue()) pending.add(index + 1)
    }
    return visited
}

private data class MusicTypeAccess(
    val response: MethodReference,
    val details: FieldReference,
    val value: FieldReference,
    val fromInt: MethodReference,
)

/**
 * Resolve the native playback flag via the named field in OrganicPlaybackContextModel.
 * The factory copies several response flags into booleans. Trace the constructor slot
 * and the two writes of that slot so a neighbouring flag cannot be used by accident.
 */
private fun offlinePlaybackGetter(model: String): MethodReference? {
    val diagnostic = Fingerprint(
        name = "toString",
        filters = listOf(
            string("OrganicPlaybackContextModel{contentCpn="),
            string(", isOfflinePlayback="),
            opcode(Opcode.INVOKE_VIRTUAL, location = MatchAfterImmediately()),
            opcode(Opcode.IGET_BOOLEAN, location = MatchAfterImmediately()),
        ),
    ).matchAllOrNull()?.singleOrNull() ?: return null
    val owner = diagnostic.originalClassDef
    val field = diagnostic.originalMethod.code()[diagnostic.instructionMatches.last().index]
        .reference<FieldReference>() ?: return null
    if (field.definingClass != owner.type || field.type != "Z") return null
    val constructor = owner.methods.singleOrNull { method ->
        method.name == "<init>" && method.parameterTypes == listOf("Ljava/lang/String;", "Z", "Z", "Z", "Z")
    } ?: return null
    val implementation = constructor.implementation ?: return null
    val receiver = implementation.registerCount - constructor.parameterTypes.size - 1
    val store = constructor.code().filter { it.opcode == Opcode.IPUT_BOOLEAN && it.reference<FieldReference>() == field }
        .singleOrNull() as? TwoRegisterInstruction ?: return null
    val slot = store.registerA - receiver
    if (store.registerB != receiver || slot !in 2..5) return null

    return Fingerprint(
        isStatic = true,
        parameters = listOf("Ljava/lang/String;", model, "Z"),
        filters = listOf(methodCall(opcode = Opcode.INVOKE_DIRECT_RANGE, definingClass = owner.type, name = "<init>")),
    ).matchAllOrNull().orEmpty().mapNotNull { match ->
        val factory = match.originalMethod
        val code = factory.code()
        val invoke = match.instructionMatches.single().index
        val call = code[invoke] as? RegisterRangeInstruction ?: return@mapNotNull null
        if (call.registerCount != 6 || code[invoke].reference<MethodReference>() != constructor) return@mapNotNull null
        val register = call.startRegister + slot
        val response = (factory.implementation?.registerCount ?: return@mapNotNull null) - 2
        val addresses = IntArray(code.size + 1)
        for (i in code.indices) addresses[i + 1] = addresses[i] + code[i].codeUnits
        fun branch(from: Int, to: Int) =
            (code[from] as? OffsetInstruction)?.codeOffset == addresses[to] - addresses[from]
        (0..invoke - 7).mapNotNull getter@ { index ->
            val getter = code[index].reference<MethodReference>() ?: return@getter null
            val getterCall = code[index] as? FiveRegisterInstruction ?: return@getter null
            val result = code[index + 1] as? OneRegisterInstruction ?: return@getter null
            val test = code[index + 2] as? OneRegisterInstruction ?: return@getter null
            val yes = code[index + 3] as? TwoRegisterInstruction ?: return@getter null
            val no = code[index + 5] as? TwoRegisterInstruction ?: return@getter null
            val nullTest = code.getOrNull(index - 1) as? OneRegisterInstruction ?: return@getter null
            if (code[index].opcode != Opcode.INVOKE_INTERFACE || getter.definingClass != model ||
                getter.returnType != "Z" || getter.parameterTypes.isNotEmpty() ||
                getterCall.registerCount != 1 || getterCall.registerC != response ||
                code[index - 1].opcode != Opcode.IF_EQZ || nullTest.registerA != response || !branch(index - 1, index + 5) ||
                code[index + 1].opcode != Opcode.MOVE_RESULT || result.registerA != test.registerA ||
                code[index + 2].opcode != Opcode.IF_EQZ || !branch(index + 2, index + 5) ||
                code[index + 3].opcode != Opcode.MOVE || yes.registerA != register ||
                code[index + 4].opcode != Opcode.GOTO || !branch(index + 4, index + 6) ||
                code[index + 5].opcode != Opcode.MOVE || no.registerA != register || yes.registerB == no.registerB
            ) return@getter null
            getter
        }.singleOrNull()
    }.distinct().singleOrNull()
}

private fun installPlaybackTypeHook(extension: String) {
    val videoInformation = videoInformationMethodRef.get()!!
    val model = videoInformation.parameterTypes.single().toString()
    val musicVideoType = Fingerprint(
        name = "<clinit>",
        filters = listOf(string("MUSIC_VIDEO_TYPE_ATV"), string("MUSIC_VIDEO_TYPE_OMV")),
    ).match().originalClassDef.type

    // The app's music classifiers read response.videoDetails.musicVideoType.
    // Follow those fields and the generated enum converter rather than relying
    // on obfuscated names, a serialized response, or a separate request.
    val matches = Fingerprint(
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
        parameters = listOf(model),
        returnType = "Z",
        filters = listOf(
            methodCall(definingClass = model, parameters = emptyList(), returnType = "L", opcode = Opcode.INVOKE_INTERFACE),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
            opcode(Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
            opcode(Opcode.IGET),
            methodCall(
                definingClass = musicVideoType,
                parameters = listOf("I"),
                returnType = musicVideoType,
                opcode = Opcode.INVOKE_STATIC,
                location = MatchAfterImmediately(),
            ),
        ),
    ).matchAll().map { match ->
        val (response, _, details, value, fromInt) = match.instructionMatches.map { it.index }
        val code = match.originalMethod.code()
        MusicTypeAccess(
            code[response].reference<MethodReference>()!!,
            code[details].reference<FieldReference>()!!,
            code[value].reference<FieldReference>()!!,
            code[fromInt].reference<MethodReference>()!!,
        )
    }.distinct().filter { it.details.definingClass == it.response.returnType && it.value.definingClass == it.details.type }
    val (response, details, value, fromInt) = matches.singleOrNull()
        ?: error("Missing or ambiguous audio/video music type")
    val offlineGetter = offlinePlaybackGetter(model)
    val reportOffline = if (offlineGetter == null) "" else """
        invoke-interface {p1}, $offlineGetter
        move-result v2
        add-int/lit8 v2, v2, 0x1
    """
    val owner = mutableClassDefBy(videoInformation.definingClass)
    // ART merges the incoming register types at :report. v1 only holds null or Enum.name().
    owner.addBridge(
        TRACK_INFO, listOf(model, "Ljava/lang/String;"), "V", 6,
        accessFlags = AccessFlags.PRIVATE.value or AccessFlags.FINAL.value,
        body = """
            const/4 v1, 0x0
            const/4 v2, 0x0
            if-eqz p1, :report
            $reportOffline
            invoke-interface {p1}, $response
            move-result-object v0
            if-eqz v0, :report
            iget-object v0, v0, $details
            if-eqz v0, :report
            iget v0, v0, $value
            invoke-static {v0}, $fromInt
            move-result-object v0
            if-eqz v0, :report
            invoke-virtual {v0}, Ljava/lang/Enum;->name()Ljava/lang/String;
            move-result-object v1
            :report
            invoke-static {p2, v1, v2}, $extension->setCurrentTrack(Ljava/lang/String;Ljava/lang/String;I)V
            return-void
        """,
    )
    // Run after the current ID and duration have been published from this model.
    // Keep metadata and video ID in the same model callback.
    videoInformation.addInstructions(
        6,
        "invoke-direct {p0, p1, v0}, ${owner.type}->$TRACK_INFO(${model}Ljava/lang/String;)V",
    )
    onMusicCreateHook(extension, "resetCurrentTrack")
}
