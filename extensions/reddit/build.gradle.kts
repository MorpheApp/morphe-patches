import com.android.build.api.dsl.ApplicationExtension

dependencies {
    compileOnly(project(":extensions:assistant:library"))
    compileOnly(project(":extensions:shared:library"))
    compileOnly(project(":extensions:reddit:stub"))
    compileOnly(libs.morphe.extensions.library)

    // Used by MorpheSettingsIconVectorDrawable.
    implementation(libs.androidx.core)

    // Used by SpoofSignaturePatch.
    implementation(libs.hiddenapi)

    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.morphe.extensions.library)
    testImplementation(project(":extensions:reddit:stub"))
    testImplementation(project(":extensions:shared:library"))
    testImplementation(testFixtures(project(":extensions:shared:library")))
}

configure<ApplicationExtension> {
    compileSdk = 37

    defaultConfig {
        minSdk = 28
    }

    // Logger calls android.util.Log, which throws in local unit tests unless stubbed.
    testOptions.unitTests.isReturnDefaultValues = true
}
