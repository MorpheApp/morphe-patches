import com.android.build.api.dsl.LibraryExtension

plugins {
    alias(libs.plugins.android.library)
}

configure<LibraryExtension> {
    namespace = "app.morphe.extension.assistant"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Logger calls android.util.Log, which throws in local unit tests unless stubbed.
    testOptions.unitTests.isReturnDefaultValues = true
}

dependencies {
    implementation(libs.mlkit.genai.prompt) {
        exclude(group = "androidx.appcompat")
    }
    implementation(libs.mlkit.genai.speech) {
        exclude(group = "androidx.appcompat")
    }
    implementation(libs.mlkit.text.recognition) {
        exclude(group = "androidx.appcompat")
    }
    implementation(libs.concurrent.futures)
    // The native library is downloaded with the search model, see AssistantLocalModel.
    implementation(libs.litertlm.android) {
        // Only used for function calling tools, which the assistant does not pass.
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-reflect")
    }
    compileOnly(libs.annotation)
    compileOnly(project(":extensions:shared:library"))
    compileOnly(libs.morphe.extensions.library)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.morphe.extensions.library)
    testImplementation(project(":extensions:shared:library"))
    testImplementation(testFixtures(project(":extensions:shared:library")))
}
