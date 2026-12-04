import org.jetbrains.kotlin.gradle.dsl.JvmTarget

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

// libass-jni native libraries and license notices for the YouTube captions patch.
// Their source is published with the libass-jni release.
val libassJni: Configuration by configurations.creating { isTransitive = false }
dependencies { libassJni(libs.libass.jni) { artifact { type = "aar" } } }

val libassResources = tasks.register<Sync>("libassResources") {
    val bundle = "nekocap-ass"
    val output = layout.buildDirectory.dir("generated/libass-jni")
    val archives = libassJni
    from({ archives.map { zipTree(it) } })
    include("jni/*/*.so", "licenses/**", "LICENSE", "LICENSES_THIRD_PARTY.md", "DISTRIBUTION.md")
    eachFile {
        path = when {
            path.startsWith("jni/") -> "$bundle/lib/${path.removePrefix("jni/")}"
            path.startsWith("licenses/") -> "$bundle/$path"
            else -> "$bundle/licenses/$path"
        }
    }
    includeEmptyDirs = false
    into(output)
    doLast {
        val root = output.get().dir(bundle).asFile
        val notices = root.resolve("licenses").walkTopDown().filter { it.isFile }
            .map { it.relativeTo(root).invariantSeparatorsPath }.sorted().toList()
        root.resolve("licenses/manifest.txt").writeText(notices.joinToString("\n", postfix = "\n"))
    }
}
sourceSets.main { resources.srcDir(libassResources) }
