/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.series

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.util.addPatchInterface
import app.morphe.util.findFieldFromToString
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.util.MethodUtil

private const val PRIVACY = "${SERIES_TRACKER_EXTENSION_PREFIX}RecordingPrivacy;"
private const val SOURCE = $$"$${SERIES_TRACKER_EXTENSION_PREFIX}RecordingPrivacy$Source;"
private const val IDENTITY = $$"$${SERIES_TRACKER_EXTENSION_PREFIX}RecordingPrivacy$Identity;"

/** Resolve the current-account providers, never an arbitrary identity getter or request header. */
internal data class NativeAccountContract(val type: String, val id: String, val incognito: String)

/** Also used by the native playlist queue. Resolving it does not install the Series tracker. */
internal fun resolveNativeAccountContract(): NativeAccountContract {
    val identity = AccountIdentityFingerprint.originalClassDef
    val diagnostic = AccountIdentityFingerprint.originalMethod

    // Framework interfaces, such as Parcelable, are not in the app.
    fun declares(interfaceType: String, method: MethodReference) =
        classDefByOrNull(interfaceType)?.methods?.any { MethodUtil.methodSignaturesMatch(it, method) } == true

    fun getters(field: FieldReference): List<Method> =
        IdentityFieldGetterFingerprint(field)
            .matchAll(identity)
            .map { it.originalMethod }
            .filter { method -> identity.interfaces.any { type -> declares(type, method) } }
    val idGetter = getters(diagnostic.findFieldFromToString("AccountIdentity{getId="))
        .single()
    // Two accessors read the same field on a signed-in identity. On a pseudonymous identity,
    // one means unauthenticated (true) and the actual incognito accessor is false.
    val signedOutFalseGetters = SignedOutIncognitoFingerprint
        .matchAll(SignedOutIdentityFingerprint.originalClassDef)
        .map { it.originalMethod.name }
    val incognitoGetter = getters(diagnostic.findFieldFromToString(", isIncognito="))
        .single { candidate -> candidate.name in signedOutFalseGetters }
    val contract = identity.interfaces.single { type -> declares(type, idGetter) }
    return NativeAccountContract(contract, idGetter.signature(), incognitoGetter.signature())
}

internal fun wirePrivacy(): NativeAccountContract = resolveNativeAccountContract().also { account ->
    hookCurrentAccountProvider(account, SOURCE, "patch_seriesTrackerIdentity", IDENTITY, "$PRIVACY->attach")
}

internal fun hookCurrentAccountProvider(
    account: NativeAccountContract,
    source: String,
    getter: String,
    identity: String,
    attach: String,
) {
    val contract = account.type
    // There are two current-account providers. Either one can be the active provider.
    val providers = CurrentAccountProviderFingerprint.matchAll()
        .map { it.originalClassDef }
        .distinctBy { it.type }
    providers.forEach { provider ->
        val currentMatch = CurrentAccountGetterFingerprint(contract).match(provider)
        val current = currentMatch.originalMethod
        val mutable = currentMatch.classDef
        mutable.addPatchInterface(
            source,
            getter,
            """
                invoke-virtual {p0}, $current
                move-result-object v0
                if-eqz v0, :unknown
                invoke-interface {v0}, $contract->${account.id}
                move-result-object v1
                invoke-interface {v0}, $contract->${account.incognito}
                move-result v2
                new-instance v3, $identity
                invoke-direct {v3, v1, v2}, $identity-><init>(Ljava/lang/String;Z)V
                return-object v3
                :unknown
                const/4 v0, 0x0
                return-object v0
            """
        )
        // Capture only when YouTube actually uses the current-account getter. Constructor order
        // does not establish which provider is active. attach() never calls back into the provider.
        currentMatch.method.addInstructions(
            0,
            "invoke-static/range {p0 .. p0}, $attach($source)V",
        )
    }
}
