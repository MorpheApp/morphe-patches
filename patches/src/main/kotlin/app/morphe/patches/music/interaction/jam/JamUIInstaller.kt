/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.jam

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.getMutableMethod
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.numberOfParameterRegistersLogical
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField

private const val CLOCK = "Lapp/morphe/extension/music/patches/jam/JamClock;"
private const val OBJECT = "Ljava/lang/Object;"
private const val CLOCK_BAR = $$"Lapp/morphe/extension/music/patches/jam/JamClock$Bar;"
private const val PALETTE = "Lapp/morphe/extension/music/patches/jam/JamPalette;"
private const val PALETTE_SOURCE = $$"Lapp/morphe/extension/music/patches/jam/JamPalette$Source;"
private const val PLAYBACK = "Lapp/morphe/extension/music/patches/jam/JamPlayback;"
private const val ROUTER_ACCESS = $$"Lapp/morphe/extension/music/patches/jam/JamPlayback$Router;"
private const val NOW_ACCESS = $$"Lapp/morphe/extension/music/patches/jam/JamPlayback$NowUi;"
private const val PLAYER_ICON = $$"Lapp/morphe/extension/music/patches/jam/JamPlayerState$Icon;"
private const val PLAYER_STATE = "Lapp/morphe/extension/music/patches/jam/JamPlayerState;"
private const val MENU_ROW = $$"Lapp/morphe/extension/music/patches/jam/JamMenu$Row;"
private const val ITEM_ACCESS = $$"Lapp/morphe/extension/music/patches/jam/YouTubeMusicBridge$ItemAccess;"

/** Installs presentation bridges after [JamUiAbi] has resolved each native relationship. */
internal fun installJamUiBridges(ui: JamUiAbi, queue: JamQueueAbi) {
    installClock(ui.clock)
    installAutoplayUi(ui.autoplay)
    installPalette(ui.palette)
    installPlayback(ui.playback)
    installCurrentItem(ui.currentItem)
    installNowPlaying(ui.nowPlaying, queue.item)
    installArtwork(ui.artwork)
    installQueueRow(ui.queueRow, queue.item)
    ui.buttons.forEach(::installButton)
    installPlaybackIcon(ui.playbackIcon)
}

private fun installPlaybackIcon(icon: PlaybackIconAbi) {
    val owner = mutableClassDefBy(icon.render.definingClass)
    val render = icon.render.getMutableMethod()
    val name = render.name
    val modelType = icon.constructor.definingClass
    render.setName("patch_jamLocalIcon")
    owner.addMethod(
        name = name,
        accessFlags = AccessFlags.getAccessFlagsForMethod(render.accessFlags).toList(),
        parameters = listOf(modelType),
        smali = """
      invoke-static {p0, p1}, $PLAYER_STATE->model($PLAYER_ICON${OBJECT})${OBJECT}
      move-result-object p1
      check-cast p1, $modelType
      ${invokeKind(icon.render)} {p0, p1}, $render
      return-void
      """
    )
    owner.addPatchInterface(
        PLAYER_ICON,
        "patch_jamView",
        icon.view
    )
    owner.addPatchInterface(
        PLAYER_ICON,
        "patch_jamState",
        """
            if-eqz p1, :paused
            sget-object v1, ${icon.playing}
            goto :create
            :paused
            sget-object v1, ${icon.paused}
            :create
            new-instance v0, $modelType
            const/4 v2, 0x0
            invoke-direct {v0, v1, v2}, ${icon.constructor}
            return-object v0
        """
    )
    owner.addPatchInterface(
        PLAYER_ICON,
        "patch_jamRender",
        render
    )
}

private fun installClock(clock: ClockAbi) {
    val mediaState = clock.mediaState.getMutableMethod()
    val stateCall =
        mediaState.indexOfFirstInstructionOrThrow(
            methodCall(
                "Landroid/media/session/MediaSession;->setPlaybackState(Landroid/media/session/PlaybackState;)V"
            )
        )
    val receiver =
        when (val instruction = mediaState.instructions[stateCall]) {
            is FiveRegisterInstruction -> instruction.registerC
            is RegisterRangeInstruction -> instruction.startRegister
            else -> error("Unsupported Jam MediaSession state invocation")
        }
    mediaState.addInstructions(
        stateCall + 1,
        "invoke-static/range {v$receiver .. v$receiver}, $CLOCK->capture(Landroid/media/session/MediaSession;)V",
    )

    val timeBase = mutableClassDefBy(clock.timeBaseType)
    val setModel = clock.setModel.getMutableMethod()
    val setModelName = setModel.name
    setModel.setName("patch_jamOriginalModel")
    timeBase.addMethod(
        name = setModelName,
        accessFlags = AccessFlags.getAccessFlagsForMethod(setModel.accessFlags).toList(),
        parameters = listOf(clock.modelType),
        smali = """
            invoke-static {p0, p1}, $CLOCK->model(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object p1
            check-cast p1, ${clock.modelType}
            ${invokeKind(clock.setModel)} {p0, p1}, $setModel
            return-void
        """
    )

    val timeBar = mutableClassDefBy(clock.timeBarType)
    timeBar.addPatchInterface(
        CLOCK_BAR,
        "patch_jamCreateModel",
        """
            new-instance v0, ${clock.concreteModelType}
            invoke-direct {v0}, ${clock.concreteModelType}-><init>()V
            iput-wide p1, v0, ${clock.position}
            iput-wide p3, v0, ${clock.duration}
            iput-wide p1, v0, ${clock.trailingPosition}
            iput p5, v0, ${clock.overrideColors[0]}
            iput p5, v0, ${clock.overrideColors[1]}
            iput-boolean p6, v0, ${clock.active}
            return-object v0
        """
    )
    timeBar.addPatchInterface(
        CLOCK_BAR,
        "patch_jamRestore",
        """
            check-cast p1, ${clock.modelType}
            ${invokeKind(clock.setModel)} {p0, p1}, $setModel
            invoke-virtual {p0}, Landroid/view/View;->invalidate()V
            return-void
        """
    )
    timeBar.addPatchInterface(CLOCK_BAR, "patch_jamDragging", clock.dragging)

    val seekOwner = mutableClassDefBy(clock.seek.definingClass)
    val seek = clock.seek.getMutableMethod()
    val seekName = seek.name
    seek.setName("patch_jamLocalSeek")
    seekOwner.addMethod(
        name = seekName,
        accessFlags = AccessFlags.getAccessFlagsForMethod(seek.accessFlags).toList(),
        parameters = seek.parameters(),
        smali = """
            invoke-static {p1, p2}, $CLOCK->offerSeek(J)Z
            move-result v0
            if-nez v0, :done
            ${invokeKind(clock.seek)} {p0, p1, p2, p3}, $seek
            :done
            return-void
        """
    )
}

private fun installPalette(palette: PaletteAbi) {
    val source = mutableClassDefBy(palette.type)
    val local = palette.entry.getMutableMethod()
    val name = local.name
    local.setName("patch_jamRestorePalette")
    source.addMethod(
        name = name,
        accessFlags = AccessFlags.getAccessFlagsForMethod(local.accessFlags).toList(),
        smali = """
            invoke-static {p0}, $PALETTE->intercept($PALETTE_SOURCE)Z
            move-result v0
            if-nez v0, :done
            ${invokeKind(palette.entry)} {p0}, $local
            :done
            return-void
        """
    )
    // 9.43+ palette source no longer keeps an extractor, so use the last one the app created.
    val loadExtractor = palette.extractor?.let { "iget-object v0, p0, $it" }
        ?: "sget-object v0, ${addExtractorInstanceField(palette.extract.definingClass)}"
    source.addPatchInterface(
        PALETTE_SOURCE,
        "patch_jamExtract",
        """
            $loadExtractor
            ${invokeKind(palette.extract)} {v0, p1}, ${palette.extract}
            move-result-object v0
            return-object v0
        """
    )
    source.addPatchInterface(
        PALETTE_SOURCE,
        "patch_jamPublish",
        """
            check-cast p1, ${palette.extract.returnType}
            iget-object v0, p0, ${palette.publisher}
            ${invokeKind(palette.publish)} {v0, p1}, ${palette.publish}
            ${invokeKind(palette.localPublish)} {p0, p1}, ${palette.localPublish}
            return-void
        """
    )
}

/** Adds a static field to the extractor class that holds the last constructed instance. */
private fun addExtractorInstanceField(extractorType: String) =
    paletteExtractorConstructorFingerprint(extractorType).let {
        val instanceField = ImmutableField(
            extractorType,
            "patch_jamInstance",
            extractorType,
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null,
            null,
            null,
        ).toMutable()

        it.classDef.staticFields.add(instanceField)
        it.method.addInstruction(
            it.instructionMatches.first().index,
            "sput-object p0, $instanceField"
        )
        instanceField
    }

private fun installPlayback(playback: PlaybackAbi) {
    playback.routers.forEach { router ->
        val owner = mutableClassDefBy(router.type)
        val dispatch = router.dispatch.getMutableMethod()
        val dispatchName = dispatch.name
        dispatch.setName("patch_jamLocalDispatch")
        owner.addMethod(
            name = dispatchName,
            accessFlags = AccessFlags.getAccessFlagsForMethod(dispatch.accessFlags).toList(),
            parameters = dispatch.parameters(),
            smali = """
                invoke-static/range {p0 .. p0}, $PLAYBACK->capture($ROUTER_ACCESS)V
                invoke-virtual {p1}, ${playback.command.type}->toByteArray()[B
                move-result-object v0
                invoke-static {p0, p1, p2, v0}, $PLAYBACK->offer(${ROUTER_ACCESS}Ljava/lang/Object;Ljava/lang/Object;[B)Z
                move-result v0
                if-eqz v0, :local
                return-void
                :local
                ${invokeKind(router.dispatch)} {p0, p1, p2}, $dispatch
                return-void
            """
        )
        owner.addPatchInterface(
            ROUTER_ACCESS,
            "patch_jamDispatch",
            dispatch
        )
        owner.addPatchInterface(
            ROUTER_ACCESS,
            "patch_jamWatch",
            playback.command.decode("p1", "v0") + """
         invoke-static {}, Ljava/util/Collections;->emptyMap()Ljava/util/Map;
         move-result-object v1
         ${invokeKind(router.dispatch)} {p0, v0, v1}, $dispatch
         return-void
     """
        )
    }
}

private fun installCurrentItem(current: CurrentItemAbi) {
    val owner = mutableClassDefBy(current.type)
    val local = current.accessor.getMutableMethod()
    val name = local.name
    local.setName("patch_jamLocalItem")
    owner.addMethod(
        name = name,
        accessFlags = AccessFlags.getAccessFlagsForMethod(local.accessFlags).toList(),
        returnType = "Lj$/util/Optional;",
        smali = """
            invoke-static {}, $JAM_MIRROR->now()Ljava/lang/Object;
            move-result-object v0
            if-eqz v0, :local
            invoke-static {v0}, Lj$/util/Optional;->of(Ljava/lang/Object;)Lj$/util/Optional;
            move-result-object v0
            return-object v0
            :local
            ${invokeKind(current.accessor)} {p0}, $local
            move-result-object v0
            return-object v0
        """
    )
}

private fun installNowPlaying(now: NowPlayingAbi, item: QueueItemAbi) {
    val presenter = mutableClassDefBy(now.presenter.type)
    val entry = now.presenter.entry.getMutableMethod()
    entry.addInstructions(0, "invoke-static/range {p0 .. p0}, $PLAYBACK->observe($NOW_ACCESS)V")
    presenter.addPatchInterface(
        NOW_ACCESS,
        "patch_jamRefreshNow",
        """
            const/4 v0, 0x0
            ${invokeKind(now.presenter.entry)} {p0, v0}, $entry
            return-void
        """
    )
    // Intercept the actual player/mini-player writes, including asynchronous
    // native updates. Text selection, caching and restoration live in Java.
    nowPlayingTextWritesFingerprint(now.presenter.type).matchAllMethodIndicesForEach { index ->
        val call = instructions[index] as ReferenceInstruction
        val receiver = call.registerAt(0) ?: error("Missing player text receiver")
        val text = call.registerAt(1) ?: error("Missing player text argument")
        val target = "$JAM_METADATA->setText(Landroid/widget/TextView;Ljava/lang/CharSequence;)V"
        replaceInstruction(
            index,
            if (call is RegisterRangeInstruction) {
                "invoke-static/range {v$receiver .. v$text}, $target"
            } else {
                "invoke-static {v$receiver, v$text}, $target"
            }
        )
    }
    now.queueBindings.forEach { binding ->
        val owner = mutableClassDefBy(binding.type)
        val bindingMethod = binding.entry.getMutableMethod()
        val instructions = bindingMethod.instructions.toList()
        bindingMethod
            .findInstructionIndicesReversedOrThrow(methodCall(reference = binding.itemLookup))
            .forEach { index ->
                val result =
                    instructions.getOrNull(index + 1) as? OneRegisterInstruction
                        ?: error("Unable to resolve Jam queue item lookup result register")
                require(instructions.getOrNull(index + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT) {
                    "Unable to resolve Jam queue item lookup result"
                }
                val register = result.registerA
                bindingMethod.addInstructions(
                    index + 2,
                    """
                        invoke-static/range {v$register .. v$register}, $PLAYBACK->chooseItem(Ljava/lang/Object;)Ljava/lang/Object;
                        move-result-object v$register
                        check-cast v$register, ${item.videoId.definingClass}
                    """
                )
            }
        bindingMethod.addInstructions(
            0,
            "invoke-static/range {p0 .. p0}, $PLAYBACK->observe($NOW_ACCESS)V",
        )
        owner.addPatchInterface(
            NOW_ACCESS,
            "patch_jamRefreshNow",
            binding.refresh
        )
    }
}

private fun installArtwork(artwork: ArtworkAbi) {
    val owner = mutableClassDefBy(artwork.type)
    val local = artwork.update.getMutableMethod()
    val name = local.name
    local.setName("patch_jamLocalArtwork")
    owner.addMethod(
        name = name,
        accessFlags = AccessFlags.getAccessFlagsForMethod(local.accessFlags).toList(),
        parameters = listOf("Landroid/graphics/Bitmap;"),
        smali = """
            iget-object v0, p0, ${artwork.image}
            invoke-static {v0, p1}, $JAM_ARTWORK->choose(Landroid/widget/ImageView;Landroid/graphics/Bitmap;)Landroid/graphics/Bitmap;
            move-result-object p1
            ${invokeKind(artwork.update)} {p0, p1}, $local
            return-void
        """
    )
}

private fun installQueueRow(row: QueueRowAbi, item: QueueItemAbi) {
    val owner = mutableClassDefBy(row.type)
    owner.addPatchInterface(
        MENU_ROW,
        "patch_jamMenuItem",
        row.item
    )
    owner.addPatchInterface(
        MENU_ROW,
        "patch_jamShowMenu",
        """
            move-object v0, p2
            check-cast v0, ${item.metadataType}
            ${invokeKind(row.menuAccessor)} {v0}, ${row.menuAccessor}
            move-result-object v1
            if-eqz v1, :done
            check-cast p2, $ITEM_ACCESS
            invoke-interface {p2}, $ITEM_ACCESS->patch_jamMenuPayload()Ljava/lang/Object;
            move-result-object v3
            iget-object v0, p0, ${row.menuPresenter}
            move-object v2, p1
            iget-object p0, p0, ${row.menuContext}
            ${invokeKind(row.menuDispatch)} {v0, v1, v2, v3, p0}, ${row.menuDispatch}
            :done
            return-void
        """
    )
    val bind = row.bind.getMutableMethod()
    val bindName = bind.name
    bind.setName("patch_jamBindRow")
    owner.addMethod(
        name = bindName,
        accessFlags = AccessFlags.getAccessFlagsForMethod(bind.accessFlags).toList(),
        parameters = bind.parameters(),
        smali = """
            ${invokeKind(row.bind)} {p0, p1, p2, p3}, $bind
            ${invokeKind(row.rootView)} {p0}, ${row.rootView}
            move-result-object v0
            invoke-static {v0, p0, p3}, $JAM_MENU->bind(Landroid/view/View;${MENU_ROW}Ljava/lang/Object;)V
            return-void
        """
    )
    val click = row.click.getMutableMethod()
    val clickName = click.name
    click.setName("patch_jamLocalClick")
    owner.addMethod(
        name = clickName,
        accessFlags = AccessFlags.getAccessFlagsForMethod(click.accessFlags).toList(),
        returnType = "Z",
        parameters = listOf("Landroid/view/View;"),
        smali = """
            iget-object v0, p0, ${row.item}
            invoke-static {v0}, $PLAYBACK->queueTap(Ljava/lang/Object;)Z
            move-result v0
            if-nez v0, :done
            ${invokeKind(row.click)} {p0, p1}, $click
            move-result v0
            :done
            return v0
        """
    )
}

private fun installButton(button: ButtonAbi) {
    val owner = mutableClassDefBy(button.type)
    val local = button.click.getMutableMethod()
    val name = local.name
    local.setName("patch_jamLocalClick")
    owner.addMethod(
        name = name,
        accessFlags = AccessFlags.getAccessFlagsForMethod(local.accessFlags).toList(),
        parameters = listOf("Landroid/view/View;"),
        smali = """
            invoke-static {p1}, $PLAYBACK->playButton(Landroid/view/View;)Z
            move-result v0
            if-eqz v0, :local
            return-void
            :local
            ${invokeKind(button.click)} {p0, p1}, $local
            return-void
        """
    )
}

private fun Method.parameters(): List<String> = parameterTypes.map { it.toString() }

@Suppress("unused")
private fun MethodReference.parameters(): List<String> = parameterTypes.map { it.toString() }

private fun installAutoplayUi(abi: AutoplayUiAbi) {
    val extension = JAM_MIRROR
    val contract = $$"Lapp/morphe/extension/music/patches/jam/JamMirror$AutoplayUi;"
    val owner = mutableClassDefBy(abi.refresh.definingClass)
    // The method may have no free register at the visibility check.
    val refresh = abi.refresh.getMutableMethod().cloneParameters()
    val indexShift = refresh.numberOfParameterRegistersLogical
    val name = refresh.name
    refresh.setName("patch_jamLocalAutoplayUi")
    // Participants need the native boundary even when their local radio mode hides it.
    // Skip the local visibility checks and limit, but keep the native header code and the
    // registers it reads. The wrapper below sets the mirrored suggestion count and clears
    // an empty header.
    refresh.addInstructionsWithLabels(
        abi.visibilityCheck + indexShift,
        """
          invoke-static {}, $extension->active()Z
          move-result p0
          if-nez p0, :header
        """,
        ExternalLabel("header", refresh.getInstruction(abi.setLimitIndex + indexShift + 1)),
    )
    owner.addMethod(
        name = name,
        accessFlags = AccessFlags.getAccessFlagsForMethod(refresh.accessFlags).toList(),
        smali = """
            ${invokeKind(abi.refresh)} {p0}, $refresh
            invoke-static {p0}, $extension->autoplayUi($contract)V
            return-void
        """
    )
    owner.addPatchInterface(
        contract,
        "patch_jamAutoplayLimit",
        """
            iget-object v0, p0, ${abi.limiter}
            ${invokeKind(abi.setLimit)} {v0, p1}, ${abi.setLimit}
            if-nez p1, :done
            iget-object v0, p0, ${abi.header}
            ${invokeKind(abi.clearHeader)} {v0}, ${abi.clearHeader}
            :done
            return-void
        """
    )
    owner.addPatchInterface(
        contract,
        "patch_jamRefreshAutoplayUi",
        """
            ${invokeKind(abi.refresh)} {p0}, ${owner.type}->$name()V
            return-void
        """
    )
}
