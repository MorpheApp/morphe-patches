import com.android.build.api.dsl.ApplicationExtension

plugins {
    alias(libs.plugins.protobuf)
}

// Left out of the extension, as other extensions add them to the app.
// Unit tests run without the app, so they need them too.
val providedByOtherExtensions = configurations.create("providedByOtherExtensions") {
    isCanBeConsumed = false
    isCanBeResolved = false
}
configurations.compileOnly { extendsFrom(providedByOtherExtensions) }
configurations.testImplementation { extendsFrom(providedByOtherExtensions) }

dependencies {
    implementation(libs.libass.jni)
    // A program dependency, so R8 removes the annotations from the extension.
    implementation(libs.annotation)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(testFixtures(project(":extensions:shared:library")))

    providedByOtherExtensions(libs.morphe.extensions.library)
    providedByOtherExtensions(libs.protobuf.javalite)
    providedByOtherExtensions(project(":extensions:shared:library"))
    providedByOtherExtensions(project(":extensions:shared-youtube:library"))

    compileOnly(project(":extensions:assistant:library"))
    compileOnly(project(":extensions:shared-youtube:stub"))
    compileOnly(project(":extensions:youtube:stub"))

    implementation(libs.collections4)
}

configure<ApplicationExtension> {
    defaultConfig {
        minSdk = 26
    }

    // Logger calls android.util.Log, which throws in local unit tests unless stubbed.
    testOptions.unitTests.isReturnDefaultValues = true

    packaging {
        jniLibs {
            // Extension APKs only ship classes.dex; libass-jni is packaged separately by :patches:libassResources.
            excludes += "**/*.so"
        }
    }
}

protobuf {
    protoc {
        artifact = libs.protobuf.protoc.get().toString()
    }
    generateProtoTasks {
        all().forEach { task ->
            task.builtins {
                create("java") {
                    option("lite")
                }
            }
        }
    }
}
