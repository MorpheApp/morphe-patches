plugins {
    alias(libs.plugins.android.library) apply false
}

// Version and checksums are pinned in the staging script; no native source is vendored.
tasks.register<Exec>("prepareLibass") {
    val output = layout.buildDirectory.dir("libass-jni/0.1.0")
    val cache = providers.gradleProperty("libassReleaseCache")
        .getOrElse(layout.buildDirectory.dir("libass-downloads/0.1.0").get().asFile.path)
    inputs.file("tools/prepare-libass.py")
    outputs.dir(output)
    commandLine("python3", "tools/prepare-libass.py", "--cache", cache,
        "--out", output.get().asFile.path)
}
