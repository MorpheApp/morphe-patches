/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.series

import app.morphe.patcher.patch.classDefBy
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

internal data class NativeHistoryContract(
    val service: ClassDef,
    val request: ClassDef,
    val factory: Method,
    val capture: Method,
    val dispatch: Method,
    val genericDispatches: List<Method>,
    val routeSetter: Method,
    val continuationSetter: Method,
    val identity: Method,
    val route: FieldReference,
    val continuation: FieldReference,
    val clickTracking: FieldReference,
    val payload: FieldReference,
)

/** Resolve the native browse service, its History request and response members. */
internal fun resolveNativeHistory(accountType: String): NativeHistoryContract {
    val capture = NativeStreamingBrowseRequestFingerprint.instructionMatches.last().getMethodCalled()
    val request = classDefBy(capture.returnType)

    val route = NativeRequestDescriptionFingerprint.instructionMatches[1].fieldReference
    val continuation = NativeRequestDescriptionFingerprint.instructionMatches[3].fieldReference

    val clickTracking = NativeBaseRequestDescriptionFingerprint.instructionMatches[1]
        .fieldReference

    // Before 21.30 there is also a three parameter dispatch. Hook all of them.
    val service = NativeBrowseServiceFingerprint.originalClassDef
    val requestBaseType = request.superclass!!
    val genericDispatches = buildList {
        if (!is_21_30_or_greater) add(NativeGenericDispatchFingerprint(requestBaseType))
        add(NativeGenericDispatchWithExtraParameterFingerprint(requestBaseType))
    }.map { it.match(service).originalMethod }

    return NativeHistoryContract(
        service = service,
        request = request,
        factory = NativeRequestFactoryFingerprint.originalMethod,
        capture = capture,
        dispatch = NativeBrowseDispatchFingerprint.originalMethod,
        genericDispatches = genericDispatches,
        routeSetter = NativeRequestStringSetterFingerprint(request.type, route.name).originalMethod,
        continuationSetter = NativeRequestStringSetterFingerprint(
            NativeBaseRequestDescriptionFingerprint.originalClassDef.type,
            continuation.name
        ).originalMethod,
        identity = NativeRequestIdentityFingerprint(accountType).originalMethod,
        route = route,
        continuation = continuation,
        clickTracking = clickTracking,
        payload = NativeBrowseResponsePayloadFingerprint.instructionMatches.first()
            .fieldReference
    )
}
