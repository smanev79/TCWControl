import org.cyclonedx.gradle.CyclonedxDirectTask
import org.cyclonedx.model.Component
import org.cyclonedx.model.OrganizationalEntity

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
    id("org.cyclonedx.bom")
}

android {
    namespace = "com.tcwcontrol.app"
    compileSdk = 36

    defaultConfig {
        // Same package as the TCW Control app on Google Play (3.0.6 = versionCode 306), so that this
        // app installs as its update and finds its saved devices.
        applicationId = "cc.teracom.app.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 410
        versionName = "4.1.0"
    }

    // The upload key of the Play app. CI writes it from GitHub secrets; without them the release
    // build is left unsigned.
    val keystoreFile = System.getenv("TCW_KEYSTORE_FILE")?.let(::file)?.takeIf { it.isFile }
    signingConfigs {
        if (keystoreFile != null) {
            create("upload") {
                storeFile = keystoreFile
                storePassword = System.getenv("TCW_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("TCW_KEY_ALIAS")
                keyPassword = System.getenv("TCW_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("upload")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

// The debug build is a separate test app ("TCW Control test") that installs next to the store app
// and keeps the package of the earlier test builds, so their devices stay.
androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.applicationId.set("com.tcwcontrol.app")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    // Reads the passwords the previous TCW Control app kept in MAUI SecureStorage
    // (androidx EncryptedSharedPreferences, which is built on Tink).
    implementation("com.google.crypto.tink:tink-android:1.24.0")
    implementation("sh.calvin.reorderable:reorderable:2.4.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    // QR codes for sharing the device list: generating (zxing core) and camera scanning.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}

// Software bill of materials (CycloneDX) of what ships in the store build: the release runtime
// classpath, which includes the :core module and every library it pulls in.
tasks.named<CyclonedxDirectTask>("cyclonedxDirectBom") {
    includeConfigs = listOf("releaseRuntimeClasspath")
    projectType = Component.Type.APPLICATION
    componentGroup = "cc.teracom.app.android"
    componentName = "TCW Control"
    componentVersion = android.defaultConfig.versionName.orEmpty()
    componentDescription = "Android app for monitoring and controlling Teracom TCW devices"
    organizationalEntity = OrganizationalEntity().apply {
        name = "Teracom"
        urls = listOf("https://www.teracomsystems.com")
    }
}
