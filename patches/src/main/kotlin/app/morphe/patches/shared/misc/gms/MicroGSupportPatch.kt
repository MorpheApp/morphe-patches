/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/523
 * https://github.com/MorpheApp/morphe-patches/pull/4455
 * https://github.com/MorpheApp/morphe-patches/pull/5145
 * https://github.com/MorpheApp/morphe-patches/pull/3481
 * https://github.com/MorpheApp/morphe-patches/pull/6189
 * https://github.com/MorpheApp/morphe-patches/pull/7036
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.shared.misc.gms

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.InstallerType
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.PatchAvailability
import app.morphe.patcher.patch.PatchDefinition
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.replaceStrings
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.string
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.all.misc.clone.cloneAppPatch
import app.morphe.patches.all.misc.clone.setOrGetFallbackPackageName
import app.morphe.patches.all.misc.clone.setPackageName
import app.morphe.patches.all.misc.gms.gmsCorePackageQueriesPatch
import app.morphe.patches.shared.misc.gms.Constants.ACTIONS
import app.morphe.patches.shared.misc.gms.Constants.AUTHORITIES
import app.morphe.patches.shared.misc.gms.Constants.PERMISSIONS
import app.morphe.patches.shared.misc.settings.preference.BasePreferenceScreen
import app.morphe.patches.shared.misc.settings.preference.IntentPreference
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.spoof.microGStreamSpoofingPreferences
import app.morphe.util.indexOfFirstStringInstructionOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21c
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import java.util.logging.Logger

private val logger = Logger.getLogger(Patch::class.java.name)

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/shared/patches/MicroGSupportPatch;"

private const val OLD_MICROG_ACTIVITY_CLASS_NAME =
    "app.morphe.extension.shared.patches.OldMicroGActivity"

/**
 * Package name prefix of Morphe MicroG 8.0 and later. Older versions use "app.revanced".
 */
internal const val GMS_CORE_VENDOR_GROUP_ID = "app.morphe"

/**
 * Package name prefix Morphe MicroG requires, unless an app has its original package name
 * or one of [ROM_PACKAGE_NAMES].
 */
private const val MORPHE_PACKAGE_NAME_PREFIX = "$GMS_CORE_VENDOR_GROUP_ID."

/**
 * Package names of other apps that some ROMs turn on features for. Morphe MicroG allows them as well,
 * and must have the same list.
 */
private val ROM_PACKAGE_NAMES = setOf(
    "app.podcast.cosmos",
    "bubei.tingshu",
    "cmccwm.mobilemusic",
    "cn.kuwo.player",
    "cn.missevan",
    "cn.wenyu.bodian",
    "com.amazon.avod.thirdpartyclient",
    "com.android.bbkmusic",
    "com.apple.android.music",
    "com.audio.tingting",
    "com.baidu.netdisk",
    "com.crunchyroll.crunchyroid",
    "com.dragon.read",
    "com.google.android.apps.youtube.kids",
    "com.google.android.videos",
    "com.hiby.music",
    "com.hulu.plus",
    "com.imdb.mobile",
    "com.kmxs.reader",
    "com.kugou.android",
    "com.kugou.android.elder",
    "com.kugou.android.lite",
    "com.kugou.viper",
    "com.luna.music",
    "com.mxtech.videoplayer.ad",
    "com.mxtech.videoplayer.pro",
    "com.netease.cloudmusic",
    "com.netflix.mediaclient",
    "com.salt.music",
    "com.shinyv.cnr",
    "com.shuqi.controller",
    "com.spotify.music",
    "com.tencent.blackkey",
    "com.tencent.qqmusic",
    "com.tencent.qqmusiclite",
    "com.tencent.qqmusicpad",
    "com.ting.mp3.android",
    "com.vimeo.android.videoapp",
    "com.ximalaya.ting.android",
    "com.ximalaya.ting.lite",
    "com.xs.fm",
    "com.xs.fm.lite",
    "com.yibasan.lizhifm",
    "com.zhiliaoapp.musically",
    "fm.qingting.qtradio",
    "org.videolan.vlc",
    "tv.twitch.android.app",
)

/**
 * Adds [MORPHE_PACKAGE_NAME_PREFIX] if [packageName] does not have it, and is not [originalPackageName]
 * or one of [ROM_PACKAGE_NAMES].
 *
 * @param packageName A valid package name.
 * @param originalPackageName The package name of the app before patching.
 */
internal fun fixMicroGPackageName(packageName: String, originalPackageName: String) =
    if (packageName == originalPackageName
        || packageName in ROM_PACKAGE_NAMES
        || packageName.startsWith(MORPHE_PACKAGE_NAME_PREFIX)
    ) {
        packageName
    } else {
        MORPHE_PACKAGE_NAME_PREFIX + packageName
    }

/**
 * @return The package name of "Clone app", or [toPackageNameDefault] if none is specified. If MicroG does
 *         not support the package name, it is fixed for all patches and a message is logged.
 */
private fun getMicroGPackageName(fromPackageName: String, toPackageNameDefault: String): String {
    val packageName = setOrGetFallbackPackageName(toPackageNameDefault)
    val fixedPackageName = fixMicroGPackageName(packageName, fromPackageName)

    if (fixedPackageName != packageName) {
        logger.info(
            "Package name \"$packageName\" does not start with \"$MORPHE_PACKAGE_NAME_PREFIX\", " +
                    "which MicroG requires. Using \"$fixedPackageName\" instead."
        )
        setPackageName(fixedPackageName)
    }

    return fixedPackageName
}

/**
 * A patch that allows patched Google apps to run without root and under a different package name
 * by using GmsCore instead of Google Play Services.
 *
 * @param fromPackageName The package name of the original app.
 * @param toPackageNameDefault The package name to fall back to if no custom package name is specified in patch options.
 * @param spoofedPackageSignature The SHA-1 of the original app signature, as hex.
 * @param primeMethodFingerprint The fingerprint of the "prime" method that needs to be patched.
 * @param earlyReturnFingerprints The fingerprints of methods that need to be returned early.
 * @param mainActivityOnCreateFingerprint The fingerprint of the main activity onCreate method.
 * @param extensionPatch The patch responsible for the extension.
 * @param useLegacyGnpFingerprint If the app builds the GNP registration target in the legacy method.
 * Resolved when the patch runs so that it can depend on the app version.
 * @param patchGnpApiKeyHeaders If the app sends the API key headers of GNP requests.
 * Some app versions have no API key code and only authenticate with an account or Zwieback.
 * Resolved when the patch runs so that it can depend on the app version.
 * @param executeBlock The additional execution block of the patch.
 * @param block The additional block to build the patch.
 */
fun microGSupportPatch(
    fromPackageName: String,
    toPackageNameDefault: String,
    spoofedPackageSignature: String,
    primeMethodFingerprint: Fingerprint? = null,
    earlyReturnFingerprints: Set<Fingerprint> = setOf(),
    mainActivityOnCreateFingerprint: Fingerprint,
    extensionPatch: Patch,
    microGSupportResourcePatchFactory: () -> Patch,
    useLegacyGnpFingerprint: () -> Boolean,
    patchGnpApiKeyHeaders: () -> Boolean,
    executeBlock: () -> Unit = {},
    block: PatchDefinition.() -> Unit = {},
) = patch(
    name = "MicroG support",
    description = "Allows the app to work without root by using a different package name when patched " +
            "using a GmsCore instead of Google Play Services.",
) {

    availability { installer, _ ->
        when (installer) {
            InstallerType.MOUNT -> PatchAvailability.UNAVAILABLE
            InstallerType.STANDARD, InstallerType.SHIZUKU -> PatchAvailability.REQUIRED
        }
    }

    dependsOn(
        cloneAppPatch,
        microGSupportResourcePatchFactory(),
        extensionPatch,
    )

    execute {
        GooglePlayUtilityFingerprint.method.returnEarly(0)

        val toPackageName = getMicroGPackageName(fromPackageName, toPackageNameDefault)

        // Exact string replacements.

        val exactReplacements = listOf(
            "com.google" to GMS_CORE_VENDOR_GROUP_ID,
            "com.google.android.gms" to "$GMS_CORE_VENDOR_GROUP_ID.android.gms",

            // Package names.
            "$fromPackageName.SuggestionProvider" to "$toPackageName.SuggestionProvider",
            "$fromPackageName.fileprovider" to "$toPackageName.fileprovider"
        ) + (PERMISSIONS + ACTIONS + AUTHORITIES).map { fromString ->
            fromString to fromString.replace("com.google", GMS_CORE_VENDOR_GROUP_ID)
        }

        replaceStrings(exactReplacements.map { (fromString, toString) -> string(fromString) to toString })

        val authoritiesPrefix = AUTHORITIES.map { it to "content://$it" }
        fun contentUrisTransform(str: String): String? {
            // only when content:// URI
            // check if matches any authority
            for ((authority, uriPrefix) in authoritiesPrefix) {
                if (str.startsWith(uriPrefix)) {
                    return str.replace(
                        uriPrefix,
                        "content://${authority.replace("com.google", GMS_CORE_VENDOR_GROUP_ID)}",
                    )
                }
            }

            return null
        }

        // endregion

        replaceStrings(string("content://", StringComparisonType.STARTS_WITH)) { _, _, string ->
            contentUrisTransform(string)
        }

        // Specific method that needs to be patched.
        primeMethodFingerprint?.method?.apply {
            val index = indexOfFirstStringInstructionOrThrow(fromPackageName)
            val register = getInstruction<OneRegisterInstruction>(index).registerA

            replaceInstruction(index, "const-string v$register, \"$toPackageName\"")
        }

        // Return these methods early to prevent the app from crashing.
        earlyReturnFingerprints.forEach {
            it.method.apply {
                if (returnType == "Z") {
                    returnEarly(false)
                } else {
                    returnEarly()
                }
            }
        }
        ServiceCheckFingerprint.method.returnEarly()

        // Set original and patched package names for extension to use.
        OriginalPackageNameExtensionFingerprint.method.returnEarly(fromPackageName)
        RomPackageNamesExtensionFingerprint.method.returnEarly(ROM_PACKAGE_NAMES.joinToString(","))

        // Verify GmsCore is installed and whitelisted for power optimizations and background usage.
        mainActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->" +
                    "checkGmsCore(Landroid/app/Activity;)V"
        )

        // Change the vendor of GmsCore in the extension.
        MicroGSupportFingerprint.method.returnEarly(
            GMS_CORE_VENDOR_GROUP_ID
        )

        // GNP expects the original Google package even when the installed app is renamed.
        val gnpFingerprint = if (useLegacyGnpFingerprint()) {
            GnpRegistrationTargetFingerprint
        } else {
            GnpRegistrationTargetSuspendFingerprint
        }
        gnpFingerprint.let { match ->
            val result = match.instructionMatches[1]
            match.method.replaceInstruction(
                result.index,
                BuilderInstruction21c(
                    Opcode.CONST_STRING,
                    (result.instruction as OneRegisterInstruction).registerA,
                    ImmutableStringReference(fromPackageName),
                ),
            )
        }

        // GNP requests made with an API key send the package name and the signature of the app.
        // The API key only accepts the original app, so registering for push notifications fails.
        // GNP formats the signature as upper case hex.
        if (patchGnpApiKeyHeaders()) {
            val originalSignature = spoofedPackageSignature.uppercase()
            arrayOf(GnpRegistrationHeadersFingerprint, GnpRequestHeadersFingerprint).forEach { fingerprint ->
                fingerprint.method.apply {
                    // The registers of the header calls are the builder, the header name, then the value.
                    val certHeaderMatch = fingerprint.instructionMatches[3]
                    val certRegister = certHeaderMatch.instruction.registersUsed[2]
                    addInstruction(
                        certHeaderMatch.index,
                        "const-string v$certRegister, \"$originalSignature\""
                    )

                    val packageNameMatch = fingerprint.instructionMatches[1]
                    val packageNameRegister = packageNameMatch.instruction.registersUsed.first()
                    addInstruction(
                        packageNameMatch.index + 1,
                        "const-string v$packageNameRegister, \"$fromPackageName\""
                    )
                }
            }
        }

        // Both clients must use the same version, otherwise each one discards the token of the other.
        arrayOf("FirebaseMessaging", "FirebaseInstanceId").forEach { client ->
            FirebaseSaveTokenFingerprint(client).let {
                val putVersion = it.instructionMatches[1]
                val versionRegister = putVersion.instruction.registersUsed[2]
                it.method.addInstructions(
                    putVersion.index,
                    """
                        invoke-static { v$versionRegister }, $EXTENSION_CLASS->getPushTokenVersion(Ljava/lang/String;)Ljava/lang/String;
                        move-result-object v$versionRegister
                    """
                )
            }

            val tokenClass = FirebaseLoadTokenFingerprint(client).method.returnType
            FirebaseTokenVersionCheckFingerprint(tokenClass).matchAll().forEach {
                val compareVersion = it.instructionMatches.last()
                val (appVersionRegister, cachedVersionRegister) = compareVersion.instruction.registersUsed
                it.method.replaceInstruction(
                    compareVersion.index,
                    "invoke-static { v$appVersionRegister, v$cachedVersionRegister }, " +
                            "$EXTENSION_CLASS->isPushTokenVersionCurrent(Ljava/lang/String;Ljava/lang/String;)Z"
                )
            }
        }

        // On a device that also has the real Play services, its media route provider offers
        // every Cast device a second time, and picking one of its routes makes Play services
        // connect to the device too. Skip it like a provider without a service. This must run
        // after the string replacements, so the package name is not changed to GmsCore.
        MediaRouteProviderScanFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val skipProvider = getInstruction<BuilderInstruction21t>(index)
                addInstructions(
                    index + 1,
                    """
                        iget-object t0, v${skipProvider.registerA}, Landroid/content/pm/ServiceInfo;->packageName:Ljava/lang/String;
                        const-string t1, "com.google.android.gms"
                        invoke-virtual { t1, t0 }, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
                        move-result t0
                        if-nez t0, :next_provider
                    """,
                    ExternalLabel("next_provider", skipProvider.target.location.instruction!!)
                )
            }
        }

        executeBlock()
    }

    block()
}

/**
 * A collection of permissions, intents and content provider authorities
 * that are present in GmsCore which need to be transformed.
 */
private object Constants {
    /**
     * All permissions.
     */
    val PERMISSIONS = setOf(
        "com.google.android.c2dm.permission.RECEIVE",
        "com.google.android.c2dm.permission.SEND",
        "com.google.android.gms.auth.api.phone.permission.SEND",
        "com.google.android.gms.permission.AD_ID",
        "com.google.android.gms.permission.AD_ID_NOTIFICATION",
        "com.google.android.gms.permission.CAR_FUEL",
        "com.google.android.gms.permission.CAR_INFORMATION",
        "com.google.android.gms.permission.CAR_MILEAGE",
        "com.google.android.gms.permission.CAR_SPEED",
        "com.google.android.gms.permission.CAR_VENDOR_EXTENSION",
        "com.google.android.googleapps.permission.GOOGLE_AUTH",
        "com.google.android.googleapps.permission.GOOGLE_AUTH.cp",
        "com.google.android.googleapps.permission.GOOGLE_AUTH.local",
        "com.google.android.googleapps.permission.GOOGLE_AUTH.mail",
        "com.google.android.googleapps.permission.GOOGLE_AUTH.writely",
        "com.google.android.gtalkservice.permission.GTALK_SERVICE",
        "com.google.android.providers.gsf.permission.READ_GSERVICES",
    )

    /**
     * All intent actions.
     */
    val ACTIONS = setOf(
        "com.google.android.c2dm.intent.RECEIVE",
        "com.google.android.c2dm.intent.REGISTER",
        "com.google.android.c2dm.intent.UNREGISTER",
        "com.google.android.contextmanager.service.ContextManagerService.START",
        "com.google.android.gcm.intent.SEND",
        "com.google.android.gms.accounts.ACCOUNT_SERVICE",
        "com.google.android.gms.accountsettings.ACCOUNT_PREFERENCES_SETTINGS",
        "com.google.android.gms.accountsettings.action.BROWSE_SETTINGS",
        "com.google.android.gms.accountsettings.action.VIEW_SETTINGS",
        "com.google.android.gms.accountsettings.MY_ACCOUNT",
        "com.google.android.gms.accountsettings.PRIVACY_SETTINGS",
        "com.google.android.gms.accountsettings.SECURITY_SETTINGS",
        "com.google.android.gms.ads.gservice.START",
        "com.google.android.gms.ads.identifier.service.EVENT_ATTESTATION",
        "com.google.android.gms.ads.service.CACHE",
        "com.google.android.gms.ads.service.CONSENT_LOOKUP",
        "com.google.android.gms.ads.service.HTTP",
        "com.google.android.gms.analytics.service.START",
        "com.google.android.gms.appstate.service.START",
        "com.google.android.gms.appusage.service.START",
        "com.google.android.gms.asterism.service.START",
        "com.google.android.gms.audiomodem.service.AudioModemService.START",
        "com.google.android.gms.audit.service.START",
        "com.google.android.gms.auth.account.authapi.START",
        "com.google.android.gms.auth.account.authenticator.auto.service.START",
        "com.google.android.gms.auth.account.authenticator.chromeos.START",
        "com.google.android.gms.auth.account.authenticator.tv.service.START",
        "com.google.android.gms.auth.account.data.service.START",
        "com.google.android.gms.auth.api.credentials.PICKER",
        "com.google.android.gms.auth.api.credentials.service.START",
        "com.google.android.gms.auth.api.identity.service.authorization.START",
        "com.google.android.gms.auth.api.identity.service.credentialsaving.START",
        "com.google.android.gms.auth.api.identity.service.signin.START",
        "com.google.android.gms.auth.api.phone.service.InternalService.START",
        "com.google.android.gms.auth.api.signin.service.START",
        "com.google.android.gms.auth.be.appcert.AppCertService",
        "com.google.android.gms.auth.blockstore.service.START",
        "com.google.android.gms.auth.config.service.START",
        "com.google.android.gms.auth.cryptauth.cryptauthservice.START",
        "com.google.android.gms.auth.GOOGLE_SIGN_IN",
        "com.google.android.gms.auth.login.LOGIN",
        "com.google.android.gms.auth.proximity.devicesyncservice.START",
        "com.google.android.gms.auth.proximity.securechannelservice.START",
        "com.google.android.gms.auth.proximity.START",
        "com.google.android.gms.auth.service.START",
        "com.google.android.gms.backup.ACTION_BACKUP_SETTINGS",
        "com.google.android.gms.backup.G1_BACKUP",
        "com.google.android.gms.backup.G1_RESTORE",
        "com.google.android.gms.backup.GMS_MODULE_RESTORE",
        "com.google.android.gms.beacon.internal.IBleService.START",
        "com.google.android.gms.car.service.START",
        "com.google.android.gms.carrierauth.service.START",
        "com.google.android.gms.cast.firstparty.START",
        "com.google.android.gms.cast.remote_display.service.START",
        "com.google.android.gms.cast.service.BIND_CAST_DEVICE_CONTROLLER_SERVICE",
        "com.google.android.gms.cast_mirroring.service.START",
        "com.google.android.gms.checkin.BIND_TO_SERVICE",
        "com.google.android.gms.chromesync.service.START",
        "com.google.android.gms.clearcut.service.START",
        "com.google.android.gms.common.account.CHOOSE_ACCOUNT",
        "com.google.android.gms.common.download.START",
        "com.google.android.gms.common.service.START",
        "com.google.android.gms.common.telemetry.service.START",
        "com.google.android.gms.config.START",
        "com.google.android.gms.constellation.service.START",
        "com.google.android.gms.credential.manager.service.firstparty.START",
        "com.google.android.gms.deviceconnection.service.START",
        "com.google.android.gms.drive.ApiService.RESET_AFTER_BOOT",
        "com.google.android.gms.drive.ApiService.START",
        "com.google.android.gms.drive.ApiService.STOP",
        "com.google.android.gms.droidguard.service.INIT",
        "com.google.android.gms.droidguard.service.PING",
        "com.google.android.gms.droidguard.service.START",
        "com.google.android.gms.enterprise.loader.service.START",
        "com.google.android.gms.facs.cache.service.START",
        "com.google.android.gms.facs.internal.service.START",
        "com.google.android.gms.feedback.internal.IFeedbackService",
        "com.google.android.gms.fido.credentialstore.internal_service.START",
        "com.google.android.gms.fido.fido2.privileged.START",
        "com.google.android.gms.fido.fido2.regular.START",
        "com.google.android.gms.fido.fido2.zeroparty.START",
        "com.google.android.gms.fido.sourcedevice.service.START",
        "com.google.android.gms.fido.targetdevice.internal_service.START",
        "com.google.android.gms.fido.u2f.privileged.START",
        "com.google.android.gms.fido.u2f.thirdparty.START",
        "com.google.android.gms.fido.u2f.zeroparty.START",
        "com.google.android.gms.fitness.BleApi",
        "com.google.android.gms.fitness.ConfigApi",
        "com.google.android.gms.fitness.GoalsApi",
        "com.google.android.gms.fitness.GoogleFitnessService.START",
        "com.google.android.gms.fitness.HistoryApi",
        "com.google.android.gms.fitness.InternalApi",
        "com.google.android.gms.fitness.RecordingApi",
        "com.google.android.gms.fitness.SensorsApi",
        "com.google.android.gms.fitness.SessionsApi",
        "com.google.android.gms.fonts.service.START",
        "com.google.android.gms.freighter.service.START",
        "com.google.android.gms.games.internal.connect.service.START",
        "com.google.android.gms.games.PLAY_GAMES_UPGRADE",
        "com.google.android.gms.games.service.START",
        "com.google.android.gms.gass.START",
        "com.google.android.gms.gmscompliance.service.START",
        "com.google.android.gms.googlehelp.HELP",
        "com.google.android.gms.googlehelp.service.GoogleHelpService.START",
        "com.google.android.gms.growth.service.START",
        "com.google.android.gms.herrevad.services.LightweightNetworkQualityAndroidService.START",
        "com.google.android.gms.icing.INDEX_SERVICE",
        "com.google.android.gms.icing.LIGHTWEIGHT_INDEX_SERVICE",
        "com.google.android.gms.identity.service.BIND",
        "com.google.android.gms.inappreach.service.START",
        "com.google.android.gms.instantapps.START",
        "com.google.android.gms.kids.service.START",
        "com.google.android.gms.languageprofile.service.START",
        "com.google.android.gms.learning.internal.dynamitesupport.START",
        "com.google.android.gms.learning.intservice.START",
        "com.google.android.gms.learning.predictor.START",
        "com.google.android.gms.learning.trainer.START",
        "com.google.android.gms.learning.training.background.START",
        "com.google.android.gms.location.places.GeoDataApi",
        "com.google.android.gms.location.places.PlaceDetectionApi",
        "com.google.android.gms.location.places.PlacesApi",
        "com.google.android.gms.location.reporting.service.START",
        "com.google.android.gms.location.settings.LOCATION_HISTORY",
        "com.google.android.gms.location.settings.LOCATION_REPORTING_SETTINGS",
        "com.google.android.location.internal.GoogleLocationManagerService",
        "com.google.android.gms.locationsharing.api.START",
        "com.google.android.gms.locationsharingreporter.service.START",
        "com.google.android.gms.lockbox.service.START",
        "com.google.android.gms.matchstick.lighter.service.START",
        "com.google.android.gms.mdm.services.DeviceManagerApiService.START",
        "com.google.android.gms.mdm.services.START",
        "com.google.android.gms.mdns.service.START",
        "com.google.android.gms.measurement.START",
        "com.google.android.gms.nearby.bootstrap.service.NearbyBootstrapService.START",
        "com.google.android.gms.nearby.connection.service.START",
        "com.google.android.gms.nearby.fastpair.START",
        "com.google.android.gms.nearby.messages.service.NearbyMessagesService.START",
        "com.google.android.gms.nearby.sharing.service.NearbySharingService.START",
        "com.google.android.gms.nearby.sharing.START_SERVICE",
        "com.google.android.gms.notifications.service.START",
        "com.google.android.gms.ocr.service.internal.START",
        "com.google.android.gms.ocr.service.START",
        "com.google.android.gms.oss.licenses.service.START",
        "com.google.android.gms.payse.service.BIND",
        "com.google.android.gms.people.contactssync.service.START",
        "com.google.android.gms.people.service.START",
        "com.google.android.gms.phenotype.service.START",
        "com.google.android.gms.photos.autobackup.service.START",
        "com.google.android.gms.playlog.service.START",
        "com.google.android.gms.plus.service.default.INTENT",
        "com.google.android.gms.plus.service.image.INTENT",
        "com.google.android.gms.plus.service.internal.START",
        "com.google.android.gms.plus.service.START",
        "com.google.android.gms.potokens.service.START",
        "com.google.android.gms.pseudonymous.service.START",
        "com.google.android.gms.rcs.START",
        "com.google.android.gms.reminders.service.START",
        "com.google.android.gms.romanesco.MODULE_BACKUP_AGENT",
        "com.google.android.gms.romanesco.service.START",
        "com.google.android.gms.safetynet.service.START",
        "com.google.android.gms.scheduler.ACTION_PROXY_SCHEDULE",
        "com.google.android.gms.search.service.SEARCH_AUTH_START",
        "com.google.android.gms.semanticlocation.service.START_ODLH",
        "com.google.android.gms.sesame.service.BIND",
        "com.google.android.gms.settings.EXPOSURE_NOTIFICATION_SETTINGS",
        "com.google.android.gms.setup.auth.SecondDeviceAuth.START",
        "com.google.android.gms.signin.service.START",
        "com.google.android.gms.smartdevice.d2d.SourceDeviceService.START",
        "com.google.android.gms.smartdevice.d2d.TargetDeviceService.START",
        "com.google.android.gms.smartdevice.directtransfer.SourceDirectTransferService.START",
        "com.google.android.gms.smartdevice.directtransfer.TargetDirectTransferService.START",
        "com.google.android.gms.smartdevice.postsetup.PostSetupService.START",
        "com.google.android.gms.smartdevice.setup.accounts.AccountsService.START",
        "com.google.android.gms.smartdevice.wifi.START_WIFI_HELPER_SERVICE",
        "com.google.android.gms.social.location.activity.service.START",
        "com.google.android.gms.speech.service.START",
        "com.google.android.gms.statementservice.EXECUTE",
        "com.google.android.gms.stats.ACTION_UPLOAD_DROPBOX_ENTRIES",
        "com.google.android.gms.tapandpay.service.BIND",
        "com.google.android.gms.telephonyspam.service.START",
        "com.google.android.gms.testsupport.service.START",
        "com.google.android.gms.thunderbird.service.START",
        "com.google.android.gms.trustagent.BridgeApi.START",
        "com.google.android.gms.trustagent.StateApi.START",
        "com.google.android.gms.trustagent.trustlet.trustletmanagerservice.BIND",
        "com.google.android.gms.trustlet.bluetooth.service.BIND",
        "com.google.android.gms.trustlet.connectionlessble.service.BIND",
        "com.google.android.gms.trustlet.face.service.BIND",
        "com.google.android.gms.trustlet.nfc.service.BIND",
        "com.google.android.gms.trustlet.onbody.service.BIND",
        "com.google.android.gms.trustlet.place.service.BIND",
        "com.google.android.gms.trustlet.voiceunlock.service.BIND",
        "com.google.android.gms.udc.service.START",
        "com.google.android.gms.update.START_API_SERVICE",
        "com.google.android.gms.update.START_SERVICE",
        "com.google.android.gms.update.START_SINGLE_USER_API_SERVICE",
        "com.google.android.gms.update.START_TV_API_SERVICE",
        "com.google.android.gms.usagereporting.service.START",
        "com.google.android.gms.userlocation.service.START",
        "com.google.android.gms.vehicle.cabin.service.START",
        "com.google.android.gms.vehicle.climate.service.START",
        "com.google.android.gms.vehicle.info.service.START",
        "com.google.android.gms.wallet.firstparty.ACTION_PURCHASE_MANAGER",
        "com.google.android.gms.wallet.service.BIND",
        "com.google.android.gms.walletp2p.service.firstparty.BIND",
        "com.google.android.gms.walletp2p.service.zeroparty.BIND",
        "com.google.android.gms.wearable.BIND",
        "com.google.android.gms.wearable.BIND_LISTENER",
        "com.google.android.gms.wearable.DATA_CHANGED",
        "com.google.android.gms.wearable.MESSAGE_RECEIVED",
        "com.google.android.gms.wearable.NODE_CHANGED",
        "com.google.android.gsf.action.GET_GLS",
        "com.google.android.location.settings.LOCATION_REPORTING_SETTINGS",
        "com.google.android.mdd.service.START",
        "com.google.android.mdh.service.listener.START",
        "com.google.android.mdh.service.START",
        "com.google.android.mobstore.service.START",
        "com.google.iid.TOKEN_REQUEST",
        "com.google.android.gms.location.places.ui.PICK_PLACE",
    )

    /**
     * All content provider authorities.
     */
    val AUTHORITIES = setOf(
        "com.google.android.gms.auth.accounts",
        "com.google.android.gms.chimera",
        "com.google.android.gms.fonts",
        "com.google.android.gms.phenotype",
        "com.google.android.gsf.gservices",
        "com.google.android.gsf.subscribedfeeds",
        "com.google.settings",
    )
}

/**
 * Abstract resource patch that allows Google apps to run without root and under a different package name
 * by using GmsCore instead of Google Play Services.
 *
 * @param fromPackageName The package name of the original app.
 * @param toPackageNameDefault The package name to fall back to if no custom package name
 *                             is specified in "Clone app".
 * @param spoofedPackageSignature The signature of the package to spoof to.
 * @param screen The preference screen to add the GmsCore preferences to.
 * @param linkHandlingScreen The preference screen to add the app link handling preference to.
 * @param executeBlock The additional execution block of the patch.
 * @param block The additional block to build the patch.
 */
fun microGSupportResourcePatch(
    fromPackageName: String,
    toPackageNameDefault: String,
    spoofedPackageSignature: String,
    screen: BasePreferenceScreen.Screen,
    linkHandlingScreen: BasePreferenceScreen.Screen = screen,
    executeBlock: () -> Unit = {},
    block: PatchDefinition.() -> Unit = {},
) = patch {
    dependsOn(
        cloneAppPatch,
        gmsCorePackageQueriesPatch,
        linkHandlingPatch(fromPackageName, linkHandlingScreen)
    )

    execute {
        val toPackageName = getMicroGPackageName(fromPackageName, toPackageNameDefault)

        /**
         * Add metadata to manifest to support spoofing the package name and signature of GmsCore.
         */
        fun addSpoofingMetadata() {
            resourceXml("AndroidManifest.xml").use { manifest ->
                val application = manifest.elements("application").first()

                // Spoof package name and signature.
                application.appendChild("meta-data") {
                    setAttribute("android:name", "$GMS_CORE_VENDOR_GROUP_ID.android.gms.SPOOFED_PACKAGE_NAME")
                    setAttribute("android:value", fromPackageName)
                }

                application.appendChild("meta-data") {
                    setAttribute("android:name", "$GMS_CORE_VENDOR_GROUP_ID.android.gms.SPOOFED_PACKAGE_SIGNATURE")
                    setAttribute("android:value", spoofedPackageSignature)
                }
            }
        }

        /**
         * Patch the manifest to support GmsCore.
         */
        fun patchManifest() {
            // Replaced wherever an attribute value has them.
            val transformations = mapOf(
                "$fromPackageName.permission.C2D_MESSAGE" to "$toPackageName.permission.C2D_MESSAGE",
                "$fromPackageName.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" to "$toPackageName.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
                "com.google.android.c2dm" to "$GMS_CORE_VENDOR_GROUP_ID.android.c2dm",
                "com.google.android.libraries.photos.api.mars" to "$GMS_CORE_VENDOR_GROUP_ID.android.apps.photos.api.mars",
            )

            resourceXml("AndroidManifest.xml").use { manifest ->
                manifest.elements().forEach { element ->
                    element.attributeNames.forEach attributes@{ name ->
                        val value = element.attribute(name) ?: return@attributes
                        // The package name and the authorities are replaced where they start with it.
                        var replaced = if ((name == "package" || name == "android:authorities") &&
                            value.startsWith(fromPackageName)
                        ) {
                            toPackageName + value.removePrefix(fromPackageName)
                        } else {
                            value
                        }
                        transformations.forEach { (from, to) -> replaced = replaced.replace(from, to) }
                        if (replaced != value) element.setAttribute(name, replaced)
                    }
                }

                // Allow the app to request uninstall of conflicting MicroG / GMS variants on Android 14+.
                // The variants are made visible to the package manager by gmsCorePackageQueriesPatch.
                manifest.elements("queries").firstOrNull()?.let { queries ->
                    // Without this the app cannot find MicroG on Android 11+.
                    queries.appendChild("package") {
                        setAttribute("android:name", "$GMS_CORE_VENDOR_GROUP_ID.android.gms")
                    }
                    queries.parent!!.insertChild(queries.index + 1, "uses-permission") {
                        setAttribute("android:name", "android.permission.REQUEST_DELETE_PACKAGES")
                    }
                }
            }
        }

        /**
         * Add the activity that is shown instead of the app if only MicroG 7 or older is installed.
         */
        fun addOldMicroGActivity() {
            resourceXml("AndroidManifest.xml").use { manifest ->
                manifest.elements("application").first().appendChild("activity") {
                    setAttribute("android:name", OLD_MICROG_ACTIVITY_CLASS_NAME)
                    setAttribute("android:exported", "false")
                    // Closed when the user leaves it, so opening the app always checks MicroG again.
                    setAttribute("android:excludeFromRecents", "true")
                    setAttribute("android:noHistory", "true")
                    setAttribute("android:theme", "@android:style/Theme.Translucent.NoTitleBar")
                }
            }
        }

        patchManifest()
        addSpoofingMetadata()
        addOldMicroGActivity()

        // Not added by its own patch, because that is also included in a root installation.
        microGStreamSpoofingPreferences.add(
            ListPreference(
                key = "morphe_microg_stream_spoofing",
                tag = "app.morphe.extension.shared.settings.preference.MicroGStreamSpoofingPreference"
            )
        )

        screen.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_microg_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    IntentPreference(
                        "microg_settings",
                        intent = IntentPreference.Intent("", "org.microg.gms.ui.SettingsActivity") {
                            "$GMS_CORE_VENDOR_GROUP_ID.android.gms"
                        }
                    ),
                    SwitchPreference("morphe_microg_battery_optimization_dialog"),
                    SwitchPreference(
                        key = "morphe_microg_remote_auth",
                        tag = "app.morphe.extension.shared.settings.preference.GmsCoreRemoteAuthSwitchPreference",
                        summary = true
                    )
                )
            )
        )

        executeBlock()
    }

    block()
}
