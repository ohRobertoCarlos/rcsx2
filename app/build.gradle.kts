import java.util.Properties
import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Assinatura do release: keystore.properties na raiz (fora do git). Sem ele, usa a chave de debug.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}

// Identidade do app (gradle.properties): nome visível, id de instalação e versão.
val appName = providers.gradleProperty("app.name").get()
val appId = providers.gradleProperty("app.id").get()

android {
    namespace = "app.embersx"
    compileSdk = 36
    ndkVersion = "27.1.12297006"

    defaultConfig {
        applicationId = appId
        minSdk = 29
        targetSdk = 36
        versionCode = providers.gradleProperty("app.versionCode").get().toInt()
        versionName = providers.gradleProperty("app.versionName").get()
        resValue("string", "app_name", appName)
        buildConfigField("String", "APP_NAME", "\"$appName\"")
        buildConfigField("boolean", "TELEMETRY_ENABLED", providers.gradleProperty("app.telemetry").getOrElse("false").toBoolean().toString())
        buildConfigField("String", "TELEMETRY_URL", "\"${providers.gradleProperty("app.telemetryUrl").getOrElse("")}\"")
        buildConfigField("String", "TELEMETRY_KEY", "\"${providers.gradleProperty("app.telemetryKey").getOrElse("")}\"")
        buildConfigField("String", "PRIVACY_CONTACT", "\"${providers.gradleProperty("app.privacyContact").getOrElse("")}\"")
        buildConfigField("String", "SOURCE_URL", "\"${providers.gradleProperty("app.sourceUrl").getOrElse("")}\"")

        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
            }
        }
    }

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // Debug como app separado: não conflita com o release (assinaturas diferentes).
        debug {
            applicationIdSuffix = ".debug"
            resValue("string", "app_name", "$appName (debug)")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug").also {
                logger.warn("keystore.properties ausente: o release sai assinado com a chave de debug")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Só nos testes de unidade da JVM (./gradlew testDebugUnitTest); não vai para o APK.
    testImplementation("junit:junit:4.13.2")
}

// Recursos do PCSX2 (shaders do Vulkan, fontes do ImGui, GameDB...) vão como assets em
// "pcsx2-resources/" e são extraídos no primeiro uso (Pcsx2Resources.kt).
abstract class SyncPcsx2Resources @Inject constructor(private val fs: FileSystemOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val resources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun sync() {
        fs.sync {
            from(resources)
            into(outputDir.dir("pcsx2-resources"))
        }
    }
}

val syncPcsx2Resources = tasks.register<SyncPcsx2Resources>("syncPcsx2Resources") {
    resources.from(rootProject.file("core/bin/resources"))
    // patches.zip do PCSX2 (widescreen e correções por jogo): scripts/android/fetch-patches.sh.
    val patches = rootProject.file("build-android/patches")
    resources.from(patches)
    doFirst {
        if (!patches.resolve("patches.zip").isFile)
            logger.warn("patches.zip ausente: rode scripts/android/fetch-patches.sh (sem ele, nada de patches widescreen/por jogo)")
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(syncPcsx2Resources, SyncPcsx2Resources::outputDir)
    }
}
