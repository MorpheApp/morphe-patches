/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3953
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.nativeplaylistqueue

import app.morphe.patcher.Match
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patches.youtube.misc.playservice.is_21_42_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_51_or_greater
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val LOCAL_QUEUE_EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/LocalQueuePatch;"

/** Native Queue skips load through the service; Local Queue handles its own items before this fallback. */
internal fun installPlaylistNotification(
    wrapperType: String,
    enumType: String
) {
    val next = playlistNavigationIntentFingerprint(enumType, "NEXT")
        .instructionMatches.last().fieldReference
    val nextRequest = playlistNavigationSingletonFingerprint(wrapperType, next)
        .instructionMatches.last().fieldReference

    // The media owner's Next dispatch, after logging and before the optional foreground callback.
    val notification = notificationNextDispatchFingerprint(nextRequest).match()
    val owner = notification.originalClassDef.type

    // The media session callback delegates its skips to the media owner.
    val callback = notificationSkipCallbackFingerprint("onSkipToNext")
        .instructionMatches.last().methodReference
    val callbackDelegate = notificationDelegateFingerprint(
        callback, owner, notification.originalMethod.name
    ).match()

    // The foreground callback that handles Next while a watch screen is open.
    val foregroundCallback = notification.instructionMatches.first().fieldReference
    val foregroundType = notificationForegroundSkipFingerprint(
        foregroundCallback.type, nextRequest
    ).originalClassDef.type

    // The same paths for Previous.
    val previousCallback = notificationSkipCallbackFingerprint("onSkipToPrevious")
        .instructionMatches.last().methodReference
    val previousDelegate = notificationDelegateFingerprint(
        previousCallback,
        owner,
        delegateType = callbackDelegate.originalClassDef.type
    ).instructionMatches[1].methodReference
    val previous = notificationPreviousDispatchFingerprint(previousDelegate).match()
    val previousForeground = previous.instructionMatches.first().fieldReference
    val previousIntent = playlistNavigationIntentFingerprint(enumType, "PREVIOUS")
        .instructionMatches.last().fieldReference
    val previousRequest = playlistNavigationSingletonFingerprint(wrapperType, previousIntent)
        .instructionMatches.last().fieldReference
    val previousForegroundType = notificationForegroundSkipFingerprint(
        previousForeground.type, previousRequest
    ).originalClassDef.type

    // The playback service that loads the queue's next and previous videos.
    val provider = notification.instructionMatches[2].fieldReference
    val getProvider = notification.instructionMatches[3].methodReference
    val serviceType = notification.instructionMatches[5].instruction.getReference<TypeReference>()!!.type

    val service: Match
    val playerFields: List<FieldReference>
    val videoId: MethodReference
    if (is_21_49_or_greater) {
        val check = PlaylistServiceSameVideoCheckFingerprint.match()
        service = playlistServiceNavigatorFingerprint(wrapperType).match()
        playerFields = listOf(service.instructionMatches[1].fieldReference) +
                check.instructionMatches.take(2).map { it.fieldReference }
        videoId = check.instructionMatches[7].methodReference
    } else {
        service = playlistServiceNavigatorLegacyFingerprint(wrapperType).match()
        playerFields = service.instructionMatches.take(3).map {
            it.fieldReference
        }
        videoId = service.instructionMatches[4].methodReference
    }
    val navigatorType = service.originalClassDef.type
    if (validate) {
        check(playerFields.first().definingClass == navigatorType &&
                playerFields.zipWithNext().all { (parent, child) -> parent.type == child.definingClass }) {
            "Native playlist queue: current player must belong to the playback service"
        }
    }

    val playbackType = installNativeQueueEngine(navigatorType, enumType)

    fun installVideoIdBridge(type: String, playerOwner: FieldReference) {
        mutableClassDefBy(type).addPatchInterface(
            SERVICE_NAVIGATOR_INTERFACE,
            "patch_getVideoId",
            """
                iget-object v0, p0, $playerOwner
                iget-object v0, v0, ${playerFields[1]}
                iget-object v0, v0, ${playerFields[2]}
                if-eqz v0, :missing
                # 21.28 declares the player field as Object.
                check-cast v0, ${videoId.definingClass}
                invoke-interface {v0}, $videoId
                move-result-object v0
                return-object v0

                :missing
                const/4 v0, 0x0
                return-object v0
            """
        )
    }

    installVideoIdBridge(navigatorType, playerFields[0])

    fun installNavigationBridges(type: String, navigate: MethodReference, canNavigate: MethodReference) {
        for ((name, target, result) in listOf(
            Triple("patch_navigateQueue", navigate, "return-void"),
            Triple("patch_canNavigateQueue", canNavigate, "move-result v0\nreturn v0")
        )) {
            mutableClassDefBy(type).addPatchInterface(
                SERVICE_NAVIGATOR_INTERFACE,
                name,
                """
                    if-eqz p1, :previous
                    sget-object v0, $nextRequest
                    goto :dispatch

                    :previous
                    sget-object v0, $previousRequest

                    :dispatch
                    invoke-virtual {p0, v0}, $target
                    $result
                """
            )
        }
    }

    val canNavigate = playlistServiceCanNavigateFingerprint(
        navigatorType, wrapperType
    ).originalMethod
    installNavigationBridges(navigatorType, service.originalMethod, canNavigate)
    installPlaylistPagingNavigation(navigatorType, wrapperType, enumType, service.originalMethod)

    // Earlier versions expose the service directly. Since 21.42 the watch navigator
    // wraps it while forwarding navigation and capability checks unchanged.
    // Discover it through its exact native request delegation.
    // 21.51 removed this navigator, and only the direct navigator below remains.
    val delegates = if (is_21_42_or_greater && !is_21_51_or_greater) {
        listOf(playlistServiceDelegateFingerprint(service.originalMethod).match())
    } else {
        emptyList()
    }
    delegates.forEach { match ->
        val delegate = match.instructionMatches.first().fieldReference
        val delegateType = match.originalClassDef.type
        for ((name, resultType) in listOf(
            "patch_getVideoId" to "Ljava/lang/String;",
            "patch_getQueuePlayback" to NATIVE_PLAYBACK_INTERFACE
        )) {
            mutableClassDefBy(delegateType).addPatchInterface(
                SERVICE_NAVIGATOR_INTERFACE,
                name,
                """
                    iget-object v0, p0, $delegate
                    invoke-interface {v0}, $SERVICE_NAVIGATOR_INTERFACE->$name()$resultType
                    move-result-object v0
                    return-object v0
                """
            )
        }
        // Navigation hooks from other patches belong to the wrapper's original
        // dispatch. Keep those effective instead of calling the service directly.
        val delegateCanNavigate = playlistServiceCanNavigateFingerprint(delegateType, wrapperType)
            .originalMethod
        installNavigationBridges(delegateType, match.originalMethod, delegateCanNavigate)
    }

    // This navigator owns the active backend directly, instead of reaching it
    // through the legacy service's sequencer. Read its current native field;
    // a global last-response cache could select an inline preview's backend.
    val directType = DirectQueueNavigatorFingerprint.originalClassDef.type
    val backend = directQueueBackendFingerprint(directType, playbackType)
        .matchAll().first().instructionMatches.last().fieldReference
    val playerOwner = directQueuePlayerOwnerFingerprint(directType, playerFields[0].type)
        .instructionMatches.single().fieldReference
    mutableClassDefBy(directType).addPatchInterface(
        SERVICE_NAVIGATOR_INTERFACE,
        "patch_getQueuePlayback",
        backend
    )
    installVideoIdBridge(directType, playerOwner)
    val directNavigate = directQueueNavigateFingerprint(directType, wrapperType).originalMethod
    val directCanNavigate = playlistServiceCanNavigateFingerprint(directType, wrapperType).originalMethod
    installNavigationBridges(
        directType,
        directNavigate,
        directCanNavigate
    )
    installPlaylistPagingNavigation(directType, wrapperType, enumType, directNavigate)
    if (is_21_42_or_greater) {
        installNativeQueueWindow(backend, enumType, directNavigate, directCanNavigate)
    }

    mutableClassDefBy(owner).addPatchInterface(
        MEDIA_CONTROLS_INTERFACE,
        "patch_getQueueNavigator",
        """
            iget-object v0, p0, $foregroundCallback
            if-eqz v0, :previous
            instance-of v0, v0, $foregroundType
            if-eqz v0, :missing

            :previous
            iget-object v0, p0, $previousForeground
            if-eqz v0, :local
            instance-of v0, v0, $previousForegroundType
            if-eqz v0, :missing

            :local
            iget-object v0, p0, $provider
            invoke-interface {v0}, $getProvider
            move-result-object v0
            check-cast v0, $serviceType
            instance-of v1, v0, $SERVICE_NAVIGATOR_INTERFACE
            if-eqz v1, :missing
            check-cast v0, $SERVICE_NAVIGATOR_INTERFACE
            return-object v0

            :missing
            const/4 v0, 0x0
            return-object v0
        """
    )

    installPlaylistNotificationControls(owner)

    for ((match, hook) in listOf(notification to "onNotificationNext", previous to "onNotificationPrevious")) {
        val method = match.method
        val index = match.instructionMatches.first().index
        val localQueueHook = if (hook == "onNotificationNext") {
            """
                invoke-static { p0 }, $LOCAL_QUEUE_EXTENSION_CLASS->onNotificationNext($MEDIA_CONTROLS_INTERFACE)Z
                move-result t0
                if-nez t0, :handled
            """
        } else {
            ""
        }
        method.addInstructionsAtControlFlowLabel(
            index,
            """
                $localQueueHook
                invoke-static { p0 }, $EXTENSION_CLASS->$hook($MEDIA_CONTROLS_INTERFACE)Z
                move-result t0
                if-eqz t0, :native_skip

                :handled
                return-void

                :native_skip
                nop
            """
        )
    }
}
