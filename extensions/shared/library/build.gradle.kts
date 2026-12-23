import com.android.build.api.dsl.LibraryExtension

plugins {
    alias(libs.plugins.android.library)
}

configure<LibraryExtension> {
    namespace = "app.morphe.extension.shared"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The fake context for unit tests of all extensions.
    testFixtures.enable = true

    // Logger calls android.util.Log, which throws in local unit tests unless stubbed.
    testOptions.unitTests.isReturnDefaultValues = true
}

dependencies {
    implementation(libs.morphe.extensions.library)
    compileOnly(libs.annotation)
    testFixturesImplementation(libs.morphe.extensions.library)
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
