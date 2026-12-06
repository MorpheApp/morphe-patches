import com.android.build.api.dsl.ApplicationExtension

dependencies {
    implementation(project(":extensions:assistant:library"))
    compileOnly(project(":extensions:shared:library"))
    compileOnly(libs.morphe.extensions.library)
}

configure<ApplicationExtension> {
    namespace = "app.morphe.extension"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            // The shared rules turn off renaming, which ML Kit needs so its classes can't clash with the app's copies.
            isMinifyEnabled = true
            setProguardFiles(
                listOf(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    file("proguard-rules.pro"),
                )
            )
            optimization {
                keepRules {
                    ignoreFromAllExternalDependencies(true)
                }
            }
        }
    }
}
