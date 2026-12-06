import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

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

    packaging {
        jniLibs {
            // Extension APKs only ship classes.dex; liblitertlm_jni.so is downloaded at runtime.
            excludes += "**/*.so"
        }
    }

    buildTypes {
        release {
            // The shared rules turn off renaming, which ML Kit needs so its classes can't clash with the app's copies.
            isMinifyEnabled = true
            isShrinkResources = true
            setProguardFiles(
                listOf(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    file("proguard-rules.pro"),
                )
            )
            optimization {
                keepRules {
                    ignoreFromAllExternalDependencies = true
                }
            }
        }
    }
}

/**
 * Strips merged application components and appComponentFactory from the extension manifest
 * so AAPT does not generate keep rules for unused library components.
 */
abstract class StripManifestComponentsTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val updatedManifest: RegularFileProperty

    @TaskAction
    fun run() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(mergedManifest.get().asFile)
        val apps = doc.getElementsByTagName("application")
        if (apps.length > 0) {
            val app = apps.item(0) as Element
            app.removeAttributeNS("http://schemas.android.com/apk/res/android", "appComponentFactory")
            val toRemove = setOf("activity", "service", "provider", "receiver")
            val children = app.childNodes
            for (i in children.length - 1 downTo 0) {
                val child = children.item(i)
                if (child.nodeType == Node.ELEMENT_NODE && child.nodeName in toRemove) {
                    app.removeChild(child)
                }
            }
        }
        TransformerFactory.newInstance().newTransformer()
            .transform(DOMSource(doc), StreamResult(updatedManifest.get().asFile))
    }
}

extensions.configure<ApplicationAndroidComponentsExtension> {
    onVariants { variant ->
        val stripTask = tasks.register<StripManifestComponentsTask>(
            "strip${variant.name.replaceFirstChar(Char::uppercase)}ManifestComponents"
        ) {
            description = "Strips merged application components from the ${variant.name} extension manifest"
        }
        variant.artifacts.use(stripTask)
            .wiredWithFiles(
                StripManifestComponentsTask::mergedManifest,
                StripManifestComponentsTask::updatedManifest,
            )
            .toTransform(SingleArtifact.MERGED_MANIFEST)
    }
}
