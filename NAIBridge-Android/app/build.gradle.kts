import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/**
 * The gallery UI and the NovelAI import script are shared with the Windows build:
 * they are copied from NAIBridge-Windows-DotNet at build time so both apps stay in sync.
 */
abstract class CopyWindowsAssets : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        File(out, "ui").mkdirs()
        for (file in sources.files) {
            val target = if (file.name == "direct-import.js") File(out, file.name) else File(out, "ui/" + file.name)
            file.copyTo(target, overwrite = true)
        }
    }
}

val windowsDir = rootProject.layout.projectDirectory.dir("../NAIBridge-Windows-DotNet")
val copyWindowsAssets = tasks.register<CopyWindowsAssets>("copyWindowsAssets") {
    sources.from(
        windowsDir.file("ui/index.html"),
        windowsDir.file("ui/app.js"),
        windowsDir.file("ui/style.css"),
        windowsDir.file("direct-import.js"),
    )
    outputDir.set(layout.buildDirectory.dir("generated/windowsAssets"))
}

val naiVersionCode = (findProperty("naiVersionCode") as String?)?.toIntOrNull() ?: 1000
val naiVersionName = (findProperty("naiVersionName") as String?) ?: "android-dev"
val llamaSourceDir = (findProperty("llamaSourceDir") as String?) ?: ""

android {
    namespace = "fr.naibridge.app"
    compileSdk = 36
    ndkVersion = "29.0.13113456"

    defaultConfig {
        applicationId = "fr.naibridge.app"
        minSdk = 26
        targetSdk = 35
        versionCode = naiVersionCode
        versionName = naiVersionName
        ndk { abiFilters += listOf("arm64-v8a") }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DBUILD_SHARED_LIBS=ON",
                    "-DLLAMA_BUILD_APP=OFF",
                    "-DLLAMA_BUILD_COMMON=ON",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_TOOLS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DLLAMA_OPENSSL=OFF",
                    "-DLLAMA_CURL=OFF",
                    "-DGGML_NATIVE=OFF",
                    "-DGGML_BACKEND_DL=OFF",
                    "-DGGML_CPU_ALL_VARIANTS=OFF",
                    "-DGGML_CPU_ARM_ARCH=armv8-a",
                    "-DGGML_CPU_KLEIDIAI=OFF",
                    "-DGGML_OPENMP=OFF",
                    "-DGGML_LLAMAFILE=OFF",
                    "-DANDROID_STL=c++_shared",
                )
                if (llamaSourceDir.isNotBlank()) arguments += "-DNAI_LLAMA_SOURCE_DIR=$llamaSourceDir"
            }
        }
        buildConfigField("String", "GITHUB_REPO", "\"Jfdedit3/Nai-bridge\"")
    }

    signingConfigs {
        create("stable") {
            val store = System.getenv("NAI_KEYSTORE_FILE")
            if (!store.isNullOrBlank() && file(store).exists()) {
                storeFile = file(store)
                storePassword = System.getenv("NAI_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("NAI_KEY_ALIAS")
                keyPassword = System.getenv("NAI_KEY_PASSWORD") ?: System.getenv("NAI_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val stable = signingConfigs.getByName("stable")
            signingConfig = if (stable.storeFile != null) stable else signingConfigs.getByName("debug")
        }
    }

    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // ggml loads its CPU variants with dlopen from nativeLibraryDir: keep the libraries extracted.
        jniLibs { useLegacyPackaging = true }
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }

    testOptions { unitTests.isReturnDefaultValues = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

kotlin { jvmToolchain(17) }

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyWindowsAssets, CopyWindowsAssets::outputDir)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-ktx:1.12.2")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

// Shared clothing cases (tests/clothing-cases.json, also run by NAIBridge-Linux.Tests).
tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("../tests/clothing-cases.json"))
}
