/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6970
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.livecalendar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.commandrouter.CommandRouterExecuteCommandFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/livecalendar/LiveStreamCalendarPatch;"

private val calendarPermissions = listOf(
    "android.permission.READ_CALENDAR",
    "android.permission.WRITE_CALENDAR"
)

@Suppress("unused")
val liveStreamCalendarPatch = patch(
    name = "Live stream calendar",
    description = "Adds an option to add an upcoming live stream to the calendar of the device " +
            "when 'Notify me' is tapped, and to remove it when the reminder is turned off."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.GENERAL.addPreferences(
            SwitchPreference("morphe_live_stream_calendar", summary = true)
        )

        // Root installs keep the original manifest. There the extension opens the calendar app instead.
        resourceXml("AndroidManifest.xml").use { manifest ->
            val declared = manifest.elements("uses-permission").mapNotNull { it.attribute("android:name") }.toSet()
            calendarPermissions.filter { it !in declared }.forEach { permission ->
                manifest.root.appendChild("uses-permission") {
                    setAttribute("android:name", permission)
                }
            }
        }

        CommandRouterExecuteCommandFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onCommand(Lcom/google/protobuf/MessageLite;)V"
        )
    }
}
