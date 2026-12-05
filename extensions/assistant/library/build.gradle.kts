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
}

dependencies {
    implementation(libs.mlkit.genai.prompt) {
        exclude(group = "androidx.appcompat")
    }
    implementation(libs.concurrent.futures)
    // The native libraries are downloaded with the search model, see AssistantLocalModel.
    implementation(libs.litertlm.android) {
        // Only used for function calling tools, which the assistant does not pass.
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-reflect")
    }
    compileOnly(libs.annotation)
    compileOnly(project(":extensions:shared:library"))
    // Only for ToolbarSettingsAssistantHost, which only the YouTube and YouTube Music hosts use.
    compileOnly(project(":extensions:shared-youtube:library"))
    compileOnly(libs.morphe.extensions.library)
}
