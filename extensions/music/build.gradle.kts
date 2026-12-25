import com.android.build.api.dsl.ApplicationExtension

// Left out of the extension, as other extensions add them to the app.
// Unit tests run without the app, so they need them too.
val providedByOtherExtensions = configurations.create("providedByOtherExtensions") {
    isCanBeConsumed = false
    isCanBeResolved = false
}
configurations.compileOnly { extendsFrom(providedByOtherExtensions) }
configurations.testImplementation { extendsFrom(providedByOtherExtensions) }

dependencies {
    implementation(libs.fastfilter)
    // A program dependency, so R8 removes the annotations from the extension.
    implementation(libs.annotation)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.kxml2)
    testImplementation(testFixtures(project(":extensions:shared:library")))

    providedByOtherExtensions(libs.morphe.extensions.library)
    providedByOtherExtensions(libs.protobuf.javalite)
    providedByOtherExtensions(project(":extensions:shared:library"))
    providedByOtherExtensions(project(":extensions:shared-youtube:library"))
    providedByOtherExtensions(project(":extensions:assistant:library"))

    compileOnly(project(":extensions:shared-youtube:stub"))
    compileOnly(project(":extensions:youtube:stub"))
}

configure<ApplicationExtension> {
    defaultConfig {
        minSdk = 26
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}
