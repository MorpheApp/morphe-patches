/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5669
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.musiclinks

import app.morphe.patcher.patch.InstallerType
import app.morphe.patcher.patch.PatchAvailability
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.xml.ResourceXml
import app.morphe.patcher.xml.XmlElement
import app.morphe.patches.music.interaction.playlisttracktap.CommandResolverFingerprint
import app.morphe.patches.music.interaction.playlisttracktap.createQueueAddCommandSmali
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC

private const val EXTENSION_ACTIVITY =
    "app.morphe.extension.music.patches.musiclinks.OpenMusicLinksActivity"
private const val EXTENSION_QUEUE_CLASS = "Lapp/morphe/extension/music/patches/musiclinks/MusicLinksQueue;"
private const val EXTENSION_RESOLVER_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/musiclinks/MusicLinksQueue$CommandResolver;"

/**
 * Android cannot verify that the app owns the domains of the services, so the user turns the
 * links on once in the system "Open by default" settings of the app. If the app of a service is
 * installed, its own verified links take precedence, and the share sheet entry still works.
 */
@Suppress("unused")
val openMusicLinksPatch = patch(
    name = "Open other music player links",
    description = "Opens Spotify, Apple Music, Deezer and TIDAL song, album, artist and playlist links in YouTube Music. " +
        "The links must be turned on in the \"Open by default\" settings of the app. " +
        "Root installation is not supported.",
    // The share menu lists the app for all shared text, including text without a link.
    default = false,
) {
    dependsOn(
        sharedExtensionPatch,
        // Adds the strings of the extension.
        settingsPatch,
    )

    availability { installer, _ ->
        when (installer) {
            InstallerType.MOUNT -> PatchAvailability.UNAVAILABLE
            InstallerType.STANDARD, InstallerType.SHIZUKU -> PatchAvailability.DISABLED
        }
    }


    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        // region Let the extension add the songs of a playlist link after the first ones to the queue,
        // with the command of the 'Add to queue' menu item.

        val resolveMethod = CommandResolverFingerprint.method
        val commandClass = resolveMethod.parameterTypes.first()

        mutableClassDefBy(resolveMethod.definingClass).addPatchInterface(
            EXTENSION_RESOLVER_INTERFACE,
            "patch_addToQueue",
            createQueueAddCommandSmali("p1") + """
                check-cast v0, $commandClass
                invoke-static { }, Ljava/util/Collections;->emptyMap()Ljava/util/Map;
                move-result-object v1
                invoke-virtual { p0, v0, v1 }, $resolveMethod
                return-void
            """
        )

        resolveMethod.addInstructions(
            0,
            "invoke-static { p0 }, $EXTENSION_QUEUE_CLASS->setCommandResolver($EXTENSION_RESOLVER_INTERFACE)V"
        )

        // endregion

        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.appendActivityWithoutLayout(EXTENSION_ACTIVITY, "@string/morphe_music_open_music_links_share_label") {
                setAttribute("android:exported", "true")
                // Opens on top of the app with the link instead of bringing YouTube Music forward.
                setAttribute("android:taskAffinity", "")

                // Spotify song, album, artist and playlist links, such as open.spotify.com/track/<id>
                // or open.spotify.com/intl-fr/album/<id>.
                addIntentFilter(
                    "android.intent.action.VIEW",
                    browsable = true,
                    listOf("android:scheme" to "https", "android:host" to "open.spotify.com") +
                        listOf("track", "album", "artist", "playlist").flatMap { type ->
                            listOf(
                                "android:pathPrefix" to "/$type/",
                                "android:pathPattern" to "/intl-.*/$type/.*"
                            )
                        }
                )

                // Apple Music links, such as music.apple.com/fr/song/<name>/<id>.
                addIntentFilter(
                    "android.intent.action.VIEW",
                    browsable = true,
                    listOf("android:scheme" to "https", "android:host" to "music.apple.com") +
                        listOf("song", "album", "artist", "playlist").map { type ->
                            "android:pathPattern" to "/.*/$type/.*"
                        }
                )

                // Deezer links, such as deezer.com/track/<id> or www.deezer.com/fr/album/<id>.
                addIntentFilter(
                    "android.intent.action.VIEW",
                    browsable = true,
                    listOf(
                        "android:scheme" to "https",
                        "android:host" to "deezer.com",
                        "android:host" to "www.deezer.com"
                    ) + listOf("track", "album", "artist", "playlist").flatMap { type ->
                        listOf(
                            "android:pathPrefix" to "/$type/",
                            "android:pathPattern" to "/.*/$type/.*"
                        )
                    }
                )

                // TIDAL links, such as tidal.com/track/<id> or listen.tidal.com/browse/album/<id>.
                addIntentFilter(
                    "android.intent.action.VIEW",
                    browsable = true,
                    listOf(
                        "android:scheme" to "https",
                        "android:host" to "tidal.com",
                        "android:host" to "www.tidal.com",
                        "android:host" to "listen.tidal.com"
                    ) + listOf("track", "album", "artist", "playlist").flatMap { type ->
                        listOf(
                            "android:pathPrefix" to "/$type/",
                            "android:pathPrefix" to "/browse/$type/"
                        )
                    }
                )

                // Short links. They can also lead to another page, such as a podcast,
                // which the extension then hands back to the app of the service or the browser.
                addIntentFilter(
                    "android.intent.action.VIEW",
                    browsable = true,
                    listOf(
                        "android:scheme" to "https",
                        "android:host" to "spotify.link",
                        "android:host" to "spotify.app.link"
                    )
                )

                // Deezer share links, such as link.deezer.com/s/<id>. Other links of the host, such as
                // the log in buttons of the Deezer site, stay with the browser.
                addIntentFilter(
                    "android.intent.action.VIEW",
                    browsable = true,
                    listOf(
                        "android:scheme" to "https",
                        "android:host" to "link.deezer.com",
                        "android:pathPrefix" to "/s/"
                    )
                )

                // Links shared as text, for apps that open links in their own browser.
                addIntentFilter(
                    "android.intent.action.SEND",
                    browsable = false,
                    listOf("android:mimeType" to "text/plain")
                )
            }
        }
    }
}

/**
 * Adds an activity of the extension that has no layout, and only opens a toast or a dialog.
 */
internal fun ResourceXml.appendActivityWithoutLayout(name: String, label: String, block: XmlElement.() -> Unit) {
    elements("application").first().appendChild("activity") {
        setAttribute("android:name", name)
        setAttribute("android:label", label)
        setAttribute("android:theme", "@android:style/Theme.Translucent.NoTitleBar")
        setAttribute("android:excludeFromRecents", "true")
        setAttribute("android:noHistory", "true")
        block()
    }
}

/**
 * Adds an intent filter with the default category, and a data element for each attribute in [data].
 */
private fun XmlElement.addIntentFilter(
    action: String,
    browsable: Boolean,
    data: List<Pair<String, String>>
) {
    appendChild("intent-filter") {
        appendChild("action") {
            setAttribute("android:name", action)
        }
        appendChild("category") {
            setAttribute("android:name", "android.intent.category.DEFAULT")
        }
        if (browsable) {
            appendChild("category") {
                setAttribute("android:name", "android.intent.category.BROWSABLE")
            }
        }
        data.forEach { (name, value) ->
            appendChild("data") {
                setAttribute(name, value)
            }
        }
    }
}
