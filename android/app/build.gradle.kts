import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val hasGoogleServices = file("google-services.json").exists()
if (hasGoogleServices) apply(plugin = "com.google.gms.google-services")

val supportedAbis = listOf("arm64-v8a", "x86_64", "armeabi-v7a")
val prebuiltAbis = supportedAbis.filter { file("src/main/jniLibs/$it/libmaildock_uniffi.so").isFile }
val packagedAbis = prebuiltAbis.ifEmpty { listOf("arm64-v8a") }

// A clean checkout can assemble directly. JVM-only builds use the committed Kotlin bindings.
if (prebuiltAbis.isEmpty()) {
    val buildRust by tasks.registering(Exec::class) {
        workingDir(rootProject.projectDir.parentFile)
        if (System.getProperty("os.name").startsWith("Windows")) {
            commandLine("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                "scripts/build-android-rust.ps1", "-SkipBindgen")
        } else {
            commandLine("bash", "scripts/build-android-rust.sh", "--skip-bindgen")
        }
    }
    tasks.matching { it.name == "mergeDebugJniLibFolders" || it.name == "mergeReleaseJniLibFolders" }
        .configureEach { dependsOn(buildRust) }
}

android {
    namespace = "com.maildock.android"
    compileSdk = 34
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.maildock.android"
        minSdk = 26
        targetSdk = 34
        versionCode = 102
        versionName = "1.0.0"
        buildConfigField("boolean", "FCM_ENABLED", hasGoogleServices.toString())
        ndk { abiFilters += supportedAbis }
    }

    if (hasGoogleServices) {
        sourceSets["main"].java.srcDir("src/fcm/java")
        buildTypes.all { sourceSets[name].manifest.srcFile("src/fcm/AndroidManifest.xml") }
    } else {
        sourceSets["main"].java.srcDir("src/nofcm/java")
    }

    val releaseSigningProps = Properties()
    val signingPropsFile = listOfNotNull(
        rootProject.file("keystore.properties"),
        System.getenv("MAILDOCK_KEYSTORE_PROPS")?.takeIf { it.isNotBlank() }?.let(::File),
        File(System.getProperty("user.home"), ".maildock-keys/keystore.properties"),
    ).firstOrNull { it.isFile }
    if (signingPropsFile != null) {
        signingPropsFile.inputStream().use(releaseSigningProps::load)
    }

    val rawStoreFile = releaseSigningProps.getProperty("storeFile")
        ?.takeIf { it.isNotBlank() }
        ?: System.getenv("MAILDOCK_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
    val resolvedStoreFile = rawStoreFile?.let { path ->
        val candidate = File(path)
        if (candidate.isAbsolute) candidate
        else signingPropsFile?.parentFile?.let { File(it, path) } ?: rootProject.file(path)
    }
    val releaseStorePassword = releaseSigningProps.getProperty("storePassword")
        ?.takeIf { it.isNotBlank() }
        ?: System.getenv("MAILDOCK_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
    val releaseKeyAlias = releaseSigningProps.getProperty("keyAlias")
        ?.takeIf { it.isNotBlank() }
        ?: System.getenv("MAILDOCK_KEY_ALIAS")?.takeIf { it.isNotBlank() }
    val releaseKeyPassword = releaseSigningProps.getProperty("keyPassword")
        ?.takeIf { it.isNotBlank() }
        ?: System.getenv("MAILDOCK_KEY_PASSWORD")?.takeIf { it.isNotBlank() }

    val hasReleaseSigning = resolvedStoreFile != null &&
        resolvedStoreFile.isFile &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = resolvedStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        jniLibs {
            useLegacyPackaging = false
            // JNA and CameraX must not make an unsupported ABI appear installable.
            excludes += (supportedAbis - packagedAbis.toSet()).map { "lib/$it/*.so" }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.navigation:navigation-compose:2.8.3")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.browser:browser:1.8.0")
    implementation("net.java.dev.jna:jna:5.17.0@aar")
    implementation("androidx.graphics:graphics-path:1.0.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    if (hasGoogleServices) {
        implementation(platform("com.google.firebase:firebase-bom:33.6.0"))
        implementation("com.google.firebase:firebase-messaging-ktx")
    }

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
}
