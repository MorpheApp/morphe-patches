/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.shared.layout.branding.header

import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.PatchDefinition
import app.morphe.patcher.patch.folderOption
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patches.shared.misc.settings.preference.BasePreferenceScreen
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import java.io.File
import java.util.logging.Logger

const val CUSTOM_HEADER_RESOURCE_NAME = "morphe_header_custom"

/**
 * The size of the built-in header logos, which leaves room around the logo like the ones of the apps.
 */
private val targetResourceDirectoryNames = mapOf(
    "drawable-hdpi" to "194x72 px",
    "drawable-xhdpi" to "258x96 px",
    "drawable-xxhdpi" to "387x144 px",
    "drawable-xxxhdpi" to "516x192 px"
)

// Must be named in the 'app.morphe' namespace, otherwise the log is not published.
private val logger = Logger.getLogger(Patch::class.java.name)

internal fun baseChangeHeaderPatch(
    variants: Array<String>,
    logoResourceNames: Array<String>,
    appendVariantToLogo: Boolean,
    preferenceScreen: BasePreferenceScreen.Screen,
    block: PatchDefinition.() -> Unit,
    executeBlock: (customHeaderResourceFileNames: Array<String>) -> Unit = {}
): Patch = patch(
    name = "Change header",
    description = "Adds an option to change the header logo in the top left corner of the app."
) {
    val customHeaderResourceFileNames = variants.map { variant ->
        "${CUSTOM_HEADER_RESOURCE_NAME}_$variant.png"
    }.toTypedArray()

    val custom by folderOption(
        key = "custom",
        title = "Custom header logo",
        description = """
            Folder with images to use as a custom header logo.

            The folder must contain one or more of the following folders, depending on the DPI of the device:
            ${targetResourceDirectoryNames.keys.joinToString("\n") { "- $it" }}

            Each of the folders must contain the following file(s):
            ${customHeaderResourceFileNames.joinToString("\n") { "- $it" }}

            Required dimensions:
            ${targetResourceDirectoryNames.map { (dpi, dim) -> "- $dpi: $dim" }.joinToString("\n")}
        """
    ) {
        it == null || customHeaderImages(it, targetResourceDirectoryNames.keys, customHeaderResourceFileNames) != null
    }

    block()

    execute {
        val entries = if (custom == null) "morphe_header_logo" else "morphe_header_logo_custom"
        preferenceScreen.addPreferences(
            ListPreference(
                key = "morphe_header_logo",
                tag = "app.morphe.extension.shared.settings.preference.HeaderLogoListPreference",
                entriesKey = "${entries}_entries",
                entryValuesKey = "${entries}_entry_values"
            )
        )

        logoResourceNames.forEach { logo ->
            if (appendVariantToLogo) {
                variants.forEach { variant ->
                    copyResources("change-header", ResourceGroup("drawable", "${logo}_$variant.xml"))
                }
            } else {
                copyResources("change-header", ResourceGroup("drawable", "$logo.xml"))
            }
        }

        targetResourceDirectoryNames.keys.forEach { dpi ->
            copyResources("change-header", ResourceGroup(dpi, *customHeaderResourceFileNames))
        }

        // Reading the option already checked the folder, see customHeaderImages
        custom?.let { path ->
            customHeaderImages(path, targetResourceDirectoryNames.keys, customHeaderResourceFileNames)!!.forEach { image ->
                // Replaced without decoding what it replaces.
                val targetFile = resourceFile("res/${image.parentFile.name}/${image.name}", false)
                targetFile.parentFile.mkdirs()
                image.copyTo(targetFile, overwrite = true)
            }
        }

        executeBlock(customHeaderResourceFileNames)
    }
}

/**
 * The images of the custom header folder at [path], each in the folder of its density, or null
 * when the folder has none of [densities] or leaves out one of [fileNames] in a density it has.
 * The reason is logged, as a failed option validation does not say what is wrong.
 */
private fun customHeaderImages(path: String, densities: Set<String>, fileNames: Array<String>): List<File>? {
    val folder = File(path.trim())
    val densityFolders = folder.listFiles { file -> file.isDirectory && file.name in densities }
    if (densityFolders.isNullOrEmpty()) {
        logger.warning("Custom header folder must contain one of ${densities.joinToString()}: ${folder.absolutePath}")
        return null
    }

    return densityFolders.flatMap { densityFolder ->
        val images = fileNames.map(densityFolder::resolve)
        val missing = images.filterNot(File::isFile)
        if (missing.isNotEmpty()) {
            logger.warning("Custom header folder ${densityFolder.name} is missing: ${missing.joinToString { it.name }}")
            return null
        }
        images
    }
}
