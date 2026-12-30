import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun resolveRawConfig(key: String, default: String = ""): String {
    return (project.findProperty(key)?.toString()
        ?: localProps.getProperty(key)
        ?: System.getenv(key)
        ?: default)
}

fun resolveConfig(key: String, default: String = ""): String {
    return resolveRawConfig(key, default).replace("\\", "\\\\").replace("\"", "\\\"")
}

val releaseStoreFilePath = resolveRawConfig("RELEASE_STORE_FILE", "")
val releaseStorePassword = resolveRawConfig("RELEASE_STORE_PASSWORD", "")
val releaseKeyAlias = resolveRawConfig("RELEASE_KEY_ALIAS", "")
val releaseKeyPassword = resolveRawConfig("RELEASE_KEY_PASSWORD", "")
val hasReleaseSigning = releaseStoreFilePath.isNotBlank() &&
    file(releaseStoreFilePath).exists() &&
    releaseStorePassword.isNotBlank() &&
    releaseKeyAlias.isNotBlank() &&
    releaseKeyPassword.isNotBlank()

android {
    namespace = "com.muerzhi.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.muerzhi.app"
        minSdk = 26
        targetSdk = 35
        versionCode = resolveRawConfig("APP_VERSION_CODE", "5").toIntOrNull() ?: 5
        versionName = resolveRawConfig("APP_VERSION_NAME", "0.2.0")

        buildConfigField("String", "GITHUB_UPDATE_REPO", "\"${resolveConfig("GITHUB_UPDATE_REPO", "CKKLIN/netPulse")}\"")
        buildConfigField("String", "USAGE_STATS_APP_ID", "\"muerzhi\"")
        buildConfigField("String", "USAGE_STATS_BRANCH", "\"${resolveConfig("USAGE_STATS_BRANCH", "main")}\"")
        buildConfigField("String", "USAGE_STATS_GITHUB_REPO", "\"${resolveConfig("USAGE_STATS_GITHUB_REPO", "CKKLIN/Application-Usage-Statistics")}\"")
        buildConfigField("String", "USAGE_STATS_GITHUB_TOKEN", "\"${resolveConfig("USAGE_STATS_GITHUB_TOKEN", "")}\"")
        buildConfigField("String", "USAGE_STATS_GITEE_REPO", "\"${resolveConfig("USAGE_STATS_GITEE_REPO", "ckklin/application-usage-statistics")}\"")
        buildConfigField("String", "USAGE_STATS_GITEE_TOKEN", "\"${resolveConfig("USAGE_STATS_GITEE_TOKEN", "")}\"")

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFilePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    implementation(platform("androidx.compose:compose-bom:2024.08.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

val rustCoreDir = rootProject.file("../rust-core")
val jniLibsDir = file("src/main/jniLibs")

tasks.register<Exec>("buildRustCore") {
    group = "build"
    description = "Compile rust-core native libraries with cargo-ndk"
    workingDir = rustCoreDir

    inputs.files(
        fileTree(rustCoreDir.resolve("src")),
        rustCoreDir.resolve("Cargo.toml"),
        rustCoreDir.resolve("Cargo.lock")
    )
    outputs.files(
        jniLibsDir.resolve("arm64-v8a/libmuerzhi_core.so"),
        jniLibsDir.resolve("x86_64/libmuerzhi_core.so")
    )

    val isWindows = System.getProperty("os.name").lowercase().contains("win")
    val userHome = System.getProperty("user.home")
    val cargoBinDir = file("$userHome/.cargo/bin")
    val cargoExe = cargoBinDir.resolve(if (isWindows) "cargo.exe" else "cargo")
    val cargoCmd = if (cargoExe.exists()) cargoExe.absolutePath else "cargo"

    // Ensure .cargo/bin is on PATH and ANDROID_NDK_HOME is resolved even inside Android Studio IDE
    val currentPath = System.getenv("PATH") ?: ""
    val pathSep = if (isWindows) ";" else ":"
    if (cargoBinDir.exists()) {
        environment("PATH", "${cargoBinDir.absolutePath}$pathSep$currentPath")
    }

    if (System.getenv("ANDROID_NDK_HOME").isNullOrBlank()) {
        val localProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }
        val sdkPath = localProps.getProperty("sdk.dir")
            ?: System.getenv("ANDROID_HOME")
            ?: System.getenv("ANDROID_SDK_ROOT")
        if (!sdkPath.isNullOrBlank()) {
            val ndkRoot = file("$sdkPath/ndk")
            val latestNdk = ndkRoot.listFiles()
                ?.filter { it.isDirectory }
                ?.maxByOrNull { it.name }
            if (latestNdk != null) {
                environment("ANDROID_NDK_HOME", latestNdk.absolutePath)
            }
        }
    }

    commandLine(
        cargoCmd,
        "ndk",
        "-t", "arm64-v8a",
        "-t", "x86_64",
        "-o", jniLibsDir.absolutePath,
        "build",
        "--release"
    )
}

tasks.named("preBuild") {
    dependsOn("buildRustCore")
}
