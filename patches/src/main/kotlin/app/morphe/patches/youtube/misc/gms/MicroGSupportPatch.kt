/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2977
 * https://github.com/MorpheApp/morphe-patches/pull/5743
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.gms

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.shared.PrimeMethodFingerprint
import app.morphe.patches.shared.misc.gms.EXTENSION_CLASS
import app.morphe.patches.shared.misc.gms.microGSupportPatch
import app.morphe.patches.shared.misc.gms.microGSupportResourcePatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.gms.Constants.MORPHE_YOUTUBE_PACKAGE_NAME
import app.morphe.patches.youtube.misc.gms.Constants.YOUTUBE_PACKAGE_NAME
import app.morphe.patches.youtube.misc.gms.Constants.YOUTUBE_PACKAGE_SIGNATURE
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_34_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_39_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_45_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.misc.spoof.spoofVideoStreamsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

/**
 * Hosts of links YouTube declares that are not YouTube links. The user cannot turn these on in the
 * "Open by default" settings of the patched app.
 */
private val GOOGLE_ACCOUNT_LINK_HOSTS = setOf(
    // Added after YouTube 21.30.
    "myaccount.google.com",
    "oauth-redirect.googleusercontent.com",
)

@Suppress("unused")
val microGSupportPatch = microGSupportPatch(
    fromPackageName = YOUTUBE_PACKAGE_NAME,
    toPackageNameDefault = MORPHE_YOUTUBE_PACKAGE_NAME,
    spoofedPackageSignature = YOUTUBE_PACKAGE_SIGNATURE,
    primeMethodFingerprint = PrimeMethodFingerprint,
    mainActivityOnCreateFingerprint = YouTubeActivityOnCreateFingerprint,
    extensionPatch = sharedExtensionPatch,
    microGSupportResourcePatchFactory = ::microGSupportResourcePatch,
    useLegacyGnpFingerprint = { !is_21_45_or_greater },
    // 21.34 - 21.38 have no GNP API key code.
    patchGnpApiKeyHeaders = { !is_21_34_or_greater || is_21_39_or_greater },
    executeBlock = {
        if (is_21_30_or_greater) {
            val initializer = InitializeCastSdkClientFingerprint.match()
            initializer.method.apply {
                val context = getInstruction<OneRegisterInstruction>(initializer.instructionMatches[0].index).registerA
                val insertIndex = initializer.instructionMatches[1].index
                addInstructions(
                    insertIndex,
                    """
                        invoke-static { v$context }, $EXTENSION_CLASS->hasCastControllerService(Landroid/content/Context;)Z
                        move-result t0
                        if-nez t0, :initialize_cast
                        return-void
                        :initialize_cast
                        nop
                    """
                )
            }
        }

        // GmsCore allows the capabilities it can not look up, which makes every account a supervised account.
        AccountHasCapabilitiesFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p2 }, $EXTENSION_CLASS->denySupervisedAccountCapability([Ljava/lang/String;)Z
                move-result v0
                if-eqz v0, :ask_gms_core
                # Same result as Google Play services for accounts without the capability.
                const/4 v0, 0x2
                invoke-static { v0 }, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
                move-result-object v0
                return-object v0
                :ask_gms_core
                nop
            """
        )
    }
) {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch,
        spoofVideoStreamsPatch,
        deviceComplianceCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)
}

private fun microGSupportResourcePatch() = microGSupportResourcePatch(
    fromPackageName = YOUTUBE_PACKAGE_NAME,
    toPackageNameDefault = MORPHE_YOUTUBE_PACKAGE_NAME,
    spoofedPackageSignature = YOUTUBE_PACKAGE_SIGNATURE,
    screen = PreferenceScreen.MISC,
    linkHandlingScreen = PreferenceScreen.PRIVACY,
    executeBlock = {
        // Remove the links that are always off, because users think something is wrong with the app.
        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.elements("intent-filter").filter { filter ->
                val hosts = filter.children("data").mapNotNull { it.attribute("android:host") }
                // Keep a filter that also has other hosts, otherwise YouTube links could stop working.
                hosts.isNotEmpty() && GOOGLE_ACCOUNT_LINK_HOSTS.containsAll(hosts)
            }.toList().forEach { it.remove() }
        }
    },
    block = {
        dependsOn(
            settingsPatch,
            accountCredentialsInvalidTextPatch
        )
    }
)
