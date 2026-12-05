import com.googlecode.pngtastic.core.processing.zopfli.Options as ZopfliOptions
import com.googlecode.pngtastic.core.processing.zopfli.Zopfli
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.util.zip.CRC32
import java.util.zip.Inflater
import java.util.zip.ZipFile

buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        // Zopfli compression of release patches files, see recompressWithZopfli.
        classpath(libs.pngtastic)
    }
}

plugins {
    // Fails the build if patch code uses JDK APIs that do not exist on Android.
    alias(libs.plugins.animalsniffer)
}

group = "app.morphe"

patches {
    about {
        // Pull request builds pass -PpatchesName to tell test builds apart from releases.
        name = providers.gradleProperty("patchesName").getOrElse("Morphe Patches")
        description = "Patches for Morphe"
        source = "git@github.com:MorpheApp/morphe-patches.git"
        author = "MorpheApp"
        contact = "na"
        website = "https://morphe.software"
        license = "GNU General Public License v3.0, with additional GPL section 7 requirements"
    }
}

// Separate configuration so gson is available at runtime for the
// generatePatchesList task but never bundled into the APK.
val patchListGeneratorClasspath = configurations.create("patchListGeneratorClasspath")
val jamApk = providers.gradleProperty("jamApk")
val jamOutput = providers.gradleProperty("jamOutput")
val crossfadeApks = providers.gradleProperty("crossfadeApks")

// Resolve local composite build projects (smali, patcher) to jars for compilation,
// same as the runtime classpath. Otherwise, both the classes directory and the jar
// are passed to D8 by buildAndroid, and it fails with "Classpath type already present".
configurations.compileClasspath {
    attributes {
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Required due to smali, or build fails. Can be removed once smali is bumped.
    implementation(libs.guava)

    implementation(libs.morphe.patches.library)

    patchListGeneratorClasspath(libs.gson)

    // Android API stubs defined here.
    compileOnly(project(":patches:stub"))

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.protobuf.javalite)
    testRuntimeOnly(libs.junit.jupiter.engine)

    // Android API level 26 is the minimum API the patches are compiled for (see buildAndroid).
    signature(libs.android.api.signature) { artifact { type = "signature" } }
}

animalsniffer {
    // Only the main source set ships in the patches file.
    sourceSets = listOf(project.sourceSets["main"])
}

// The translated strings of addresources, converted to JSON at build time by the converter of
// addResourcesPatch, so patching only copies them. Each locale and app gets a file of its own.
val addResourcesJson = tasks.register<JavaExec>("addResourcesJson") {
    description = "Converts the translated addresources strings to JSON"

    val source = layout.projectDirectory.dir("src/main/resources/addresources")
    val output = layout.buildDirectory.dir("generated/addresources-json")
    inputs.dir(source)
    outputs.dir(output)

    // The compiled patches alone, as the main runtime classpath would need processResources.
    classpath = files(sourceSets["main"].output.classesDirs, configurations.runtimeClasspath)
    mainClass.set("app.morphe.patches.all.misc.resources.TranslationsJson")
    args(source.asFile.path, output.get().asFile.path)
}

sourceSets.main {
    resources.srcDir(addResourcesJson)
}

tasks {
    processResources {
        // Patching takes the translated strings from the JSON files.
        exclude("addresources/values-*/*/strings.xml")
    }

    test {
        useJUnitPlatform()
        dependsOn(":extensions:youtube:generateReleaseProto", ":extensions:youtube:compileReleaseJavaWithJavac")
        jamApk.orNull?.let { systemProperty("jamApk", it) }
        providers.gradleProperty("captionsApk").orNull?.let {
            val apk = rootProject.file(it)
            systemProperty("captionsApk", apk.absolutePath)
            maxHeapSize = "4g"
            maxParallelForks = 1
            forkEvery = 1
            inputs.file(apk).withPathSensitivity(PathSensitivity.NONE)
        }
        crossfadeApks.orNull?.let {
            systemProperty("crossfadeApks", it)
            // Patching a full YouTube Music APK does not fit in the default test heap.
            maxHeapSize = "4g"
        }
        // The Android-boundary tests load release bytecode in isolated class loaders.
        // Declare those actual classes as inputs so runtime changes invalidate cached results.
        inputs.dir(rootProject.file(
            "extensions/youtube/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes"
        )).withPropertyName("queueRuntimeClasses").withNormalizer(ClasspathNormalizer::class)
        inputs.file(rootProject.file(
            "extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/OpenVideosFullscreenHookPatch.java"
        )).withPropertyName("queueFullscreenBoundarySource")
        inputs.files(
            rootProject.file("extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/queue/QueueSaveActions.java"),
            rootProject.file("extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/queue/QueueSaveFeedback.java"),
            rootProject.file("extensions/youtube/src/main/proto/app/morphe/extension/youtube/innertube/playlist_queue.proto"),
            rootProject.file("extensions/youtube/src/main/proto/app/morphe/extension/youtube/innertube/icon.proto")
        ).withPropertyName("queueSaveBoundarySources")
    }

    register<JavaExec>("checkStringResources") {
        description = "Checks resource strings for invalid formatting"

        // Only the compiled patches and the raw string resources are needed. Using the full
        // main runtime classpath would run processResources, which builds and minifies all extensions.
        classpath = files(
            sourceSets["main"].output.classesDirs,
            configurations.runtimeClasspath,
            layout.projectDirectory.dir("src/main/resources"),
        )
        mainClass.set("app.morphe.patches.util.resource.CheckStringResourcesKt")
    }

    register<JavaExec>("generatePatchesList") {
        description = "Build patch with patch list"

        dependsOn(build)

        classpath = sourceSets["main"].runtimeClasspath + patchListGeneratorClasspath
        mainClass.set("app.morphe.util.PatchListGeneratorKt")
    }

    register<JavaExec>("validateJam") {
        description = "Patches a supplied YouTube Music APK for Jam validation and optional device testing"
        group = "verification"

        dependsOn("testClasses")
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("app.morphe.patches.music.interaction.jam.JamDeviceBuildKt")

        doFirst {
            val apk = jamApk.orNull
                ?: throw GradleException("validateJam requires -PjamApk=/absolute/path/to/ytm.apk")
            setArgs(listOfNotNull(apk, jamOutput.orNull))
        }
    }

    register<JavaExec>("validateAndroidAutoThirdPartyApps") {
        description = "Patches a supplied YouTube Music APK for Android Auto third-party apps validation"
        group = "verification"

        dependsOn("testClasses")
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("app.morphe.patches.music.misc.androidauto.AndroidAutoThirdPartyAppsDeviceBuildKt")

        doFirst {
            val apk = providers.gradleProperty("androidAutoThirdPartyAppsApk").orNull
                ?: throw GradleException("validateAndroidAutoThirdPartyApps requires -PandroidAutoThirdPartyAppsApk=/absolute/path/to/ytm.apk")
            val output = providers.gradleProperty("androidAutoThirdPartyAppsOutput").orNull
            setArgs(listOfNotNull(apk, output))
        }
    }

    register<JavaExec>("validatePlaylistQueue") {
        description = "Applies Native playlist queue to a stock APK and verifies it with Android SDK tools"
        group = "verification"
        dependsOn("testClasses")
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("app.morphe.patches.youtube.interaction.nativeplaylistqueue.PlaylistQueueApkBuildKt")
        doFirst {
            val apk = providers.gradleProperty("playlistQueueApk").orNull
                ?: throw GradleException("validatePlaylistQueue requires -PplaylistQueueApk=/absolute/path/youtube.apk")
            val mode = providers.gradleProperty("playlistQueueMode").getOrElse("standalone")
            val output = providers.gradleProperty("playlistQueueOutput").orNull
            setArgs(listOfNotNull(apk, mode, output))
        }
    }

    // The check task already runs it, but buildAndroid does not depend on check.
    named("buildAndroid") {
        dependsOn("animalsnifferMain")
    }

    // Used by gradle-semantic-release-plugin.
    publish {
        dependsOn("generatePatchesList")
    }
}

// libass-jni native libraries for the YouTube captions patch. Their license texts are in
// LicensesDialog and their source is published with the libass-jni release.
val libassJni: Configuration by configurations.creating { isTransitive = false }
dependencies { libassJni(libs.libass.jni) { artifact { type = "aar" } } }

val libassResources = tasks.register<Sync>("libassResources") {
    val archives = libassJni
    from({ archives.map { zipTree(it) } })
    include("jni/*/*.so")
    exclude("jni/x86/**")
    eachFile { path = "nekocap-ass/lib/${path.removePrefix("jni/")}" }
    includeEmptyDirs = false
    into(layout.buildDirectory.dir("generated/libass-jni"))
}
sourceSets.main { resources.srcDir(libassResources) }

// LiteRT-LM native libraries for the Settings assistant's downloadable search model. Their license
// texts are in LicensesDialog. LiteRT-LM has no 32-bit builds, and x86_64 is left out to keep the
// patches file small, so only arm64-v8a is bundled. The model runs on the CPU, so the GPU
// accelerator of LiteRT is not bundled either.
val litertNative: Configuration by configurations.creating { isTransitive = false }
dependencies {
    litertNative(libs.litertlm.android) { artifact { type = "aar" } }
    litertNative(libs.litert) { artifact { type = "aar" } }
}

val litertResources = tasks.register<Sync>("litertResources") {
    val archives = litertNative
    from({ archives.map { zipTree(it) } })
    include("jni/arm64-v8a/*.so")
    eachFile { path = "settings-assistant/lib/${path.removePrefix("jni/")}" }
    includeEmptyDirs = false
    into(layout.buildDirectory.dir("generated/litert"))
}
sourceSets.main { resources.srcDir(litertResources) }

// Release builds recompress the patches file with Zopfli. Its deflate data is about 4% smaller
// than the default compression level and any zip reader opens it, but it takes minutes, so only
// the release workflow sets this property. buildAndroid adds classes.dex and signs the patches
// file after the jar task, so the signature covers the recompressed file.
val zopfliIterations = providers.gradleProperty("zopfliIterations").map(String::toInt)

tasks.jar {
    inputs.property("zopfliIterations", zopfliIterations).optional(true)

    doLast {
        val iterations = zopfliIterations.orNull ?: return@doLast
        val archive = archiveFile.get().asFile
        val sizeBefore = archive.length()
        val start = System.nanoTime()
        recompressWithZopfli(archive, iterations)
        logger.lifecycle(
            "Zopfli with $iterations iterations: ${archive.name} $sizeBefore -> ${archive.length()} bytes " +
                "in ${(System.nanoTime() - start) / 1_000_000_000}s"
        )
    }
}

/**
 * Rewrites [archive] with every file deflated by Zopfli, keeping the order, names, times and
 * directory entries. A file that Zopfli does not make smaller is stored.
 */
fun recompressWithZopfli(archive: File, iterations: Int) {
    class Entry(val name: String, val time: LocalDateTime, val data: ByteArray, val crc: Int)

    val entries = ZipFile(archive).use { zip ->
        zip.entries().toList().map { entry ->
            val data = zip.getInputStream(entry).use { it.readBytes() }
            Entry(entry.name, entry.timeLocal, data, CRC32().apply { update(data) }.value.toInt())
        }
    }
    check(entries.size < 0xFFFF) { "Too many entries for a zip without Zip64: ${entries.size}" }

    // Zopfli instances are not thread safe. 1,000,000 bytes is the block size of the C Zopfli.
    val zopfli = ThreadLocal.withInitial { Zopfli(1_000_000) }
    val options = ZopfliOptions(ZopfliOptions.OutputFormat.DEFLATE, ZopfliOptions.BlockSplitting.FIRST, iterations)

    // Largest files first, so the longest ones do not start last and keep the other threads idle.
    val deflatedByName = entries.sortedByDescending { it.data.size }.parallelStream().map { entry ->
        if (entry.data.isEmpty()) return@map entry.name to null

        val deflated = ByteArrayOutputStream().also { zopfli.get().compress(options, entry.data, it) }.toByteArray()
        val inflater = Inflater(true)
        val inflated = ByteArray(entry.data.size + 1)
        inflater.setInput(deflated)
        val inflatedSize = inflater.inflate(inflated)
        check(inflater.finished() && inflatedSize == entry.data.size && entry.data.contentEquals(inflated.copyOf(inflatedSize))) {
            "Zopfli output of ${entry.name} does not inflate to the original"
        }
        inflater.end()

        entry.name to deflated.takeIf { it.size < entry.data.size }
    }.toList().toMap()

    fun ByteArrayOutputStream.int(value: Int, bytes: Int) = repeat(bytes) { write((value ushr (8 * it)) and 0xFF) }

    val output = ByteArrayOutputStream()
    val centralDirectory = ByteArrayOutputStream()
    entries.forEach { entry ->
        val name = entry.name.toByteArray()
        val deflated = deflatedByName[entry.name]
        val data = deflated ?: entry.data
        val method = if (deflated == null) 0 else 8
        val time = entry.time.let { (it.hour shl 11) or (it.minute shl 5) or (it.second / 2) }
        val date = entry.time.let { ((maxOf(it.year, 1980) - 1980) shl 9) or (it.monthValue shl 5) or it.dayOfMonth }
        val offset = output.size()

        // Version 2.0, UTF-8 names, method, time, date, CRC-32, compressed and uncompressed sizes.
        fun ByteArrayOutputStream.commonFields() {
            int(20, 2); int(0x800, 2); int(method, 2); int(time, 2); int(date, 2)
            int(entry.crc, 4); int(data.size, 4); int(entry.data.size, 4); int(name.size, 2)
        }

        output.int(0x04034B50, 4)
        output.commonFields()
        output.int(0, 2) // Extra field length.
        output.write(name)
        output.write(data)

        centralDirectory.int(0x02014B50, 4)
        centralDirectory.int(20, 2) // Version made by.
        centralDirectory.commonFields()
        centralDirectory.int(0, 2) // Extra field length.
        centralDirectory.int(0, 2) // Comment length.
        centralDirectory.int(0, 2) // Disk number.
        centralDirectory.int(0, 2) // Internal attributes.
        centralDirectory.int(if (entry.name.endsWith("/")) 0x10 else 0, 4) // MS-DOS directory attribute.
        centralDirectory.int(offset, 4)
        centralDirectory.write(name)
    }

    val centralDirectoryOffset = output.size()
    centralDirectory.writeTo(output)
    output.int(0x06054B50, 4)
    output.int(0, 2); output.int(0, 2) // Disk numbers.
    output.int(entries.size, 2); output.int(entries.size, 2)
    output.int(centralDirectory.size(), 4)
    output.int(centralDirectoryOffset, 4)
    output.int(0, 2) // No comment, buildAndroid adds the signature there.

    archive.writeBytes(output.toByteArray())
}
