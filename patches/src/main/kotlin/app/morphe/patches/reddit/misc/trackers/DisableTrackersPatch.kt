/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5576
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.trackers

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.fix.signature.spoofSignaturePatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/**
 * Manifest flags that turn off Firebase data collection. Existing entries are changed.
 */
private val firebaseManifestFlags = mapOf(
    // The app turns Analytics collection on at runtime, which overrides
    // firebase_analytics_collection_enabled but not this flag.
    "firebase_analytics_collection_deactivated" to "true",
    "firebase_analytics_collection_enabled" to "false",
    "google_analytics_adid_collection_enabled" to "false",
    "firebase_crashlytics_collection_enabled" to "false",
    "firebase_sessions_enabled" to "false",
)

@Suppress("unused")
val disableTrackersPatch = patch(
    name = "Disable trackers",
    description = "Disables the AppsFlyer attribution SDK and Firebase Analytics, Crashlytics and Sessions data collection."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(spoofSignaturePatch, versionCheckPatch)

    execute {
        // Reddit 2026.10.0 does not include AppsFlyer.
        if (is_2026_24_0_or_greater) {
            // Stop the AppsFlyer SDK instead of initializing it, as the app does for users that
            // opt out of tracking. A stopped SDK sends nothing, even when the app starts it later
            // (older versions also pass the developer key to start()).
            AppsFlyerInitFingerprint.let {
                val stopMethod = ImmutableMethod(
                    it.classDef.type,
                    "patch_stopAppsFlyer",
                    listOf(ImmutableMethodParameter("Landroid/content/Context;", null, null)),
                    "V",
                    AccessFlags.PRIVATE.value or AccessFlags.STATIC.value,
                    null,
                    null,
                    MutableMethodImplementation(3)
                ).toMutable().apply {
                    addInstructions(
                        0,
                        """
                            invoke-static {}, $APPS_FLYER_CLASS->getInstance()$APPS_FLYER_CLASS
                            move-result-object v0
                            const/4 v1, 0x1
                            invoke-virtual { v0, v1, p0 }, $APPS_FLYER_CLASS->stop(ZLandroid/content/Context;)V
                            return-void
                        """
                    )
                }
                it.classDef.methods.add(stopMethod)

                // The result of init() is not used. Its parameters are the developer key,
                // the conversion listener and the context.
                val index = it.instructionMatches.first().index
                val contextRegister = it.method.getInstruction(index).registersUsed[3]
                it.method.replaceInstruction(
                    index,
                    "invoke-static/range { v$contextRegister .. v$contextRegister }, $stopMethod"
                )
            }
        }

        resourceXml("AndroidManifest.xml").use { manifest ->
            val application = manifest.elements("application").first()

            firebaseManifestFlags.forEach { (name, value) ->
                val metaData = application.children("meta-data").firstOrNull {
                    it.attribute("android:name") == name
                } ?: application.appendChild("meta-data") {
                    setAttribute("android:name", name)
                }
                metaData.setAttribute("android:value", value)
            }
        }
    }
}
