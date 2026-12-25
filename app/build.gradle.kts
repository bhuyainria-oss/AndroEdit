import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The permanent key is a GitHub secret holding "password:key file in base64". Without it, builds get this machine's temporary key,
// and Android won't install one over another.
val permanentKey: String? = System.getenv("SIGNING_KEY")?.trim()?.takeIf { ":" in it }

android {
    namespace = "com.androedit"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.androedit"
        minSdk = 29
        targetSdk = 36
        versionCode = 6
        versionName = "3.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        externalNativeBuild {
            cmake {
                // Optimised even in debug builds: the region fill is unusably slow otherwise.
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
            }
        }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    signingConfigs {
        if (permanentKey != null) create("permanent") {
            val file = File.createTempFile("androedit", ".p12").apply { deleteOnExit() }
            file.writeBytes(Base64.getMimeDecoder().decode(permanentKey.substringAfter(":")))
            storeFile = file
            storeType = "pkcs12"
            storePassword = permanentKey.substringBefore(":")
            keyAlias = "androedit"
            keyPassword = permanentKey.substringBefore(":")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("permanent") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    lint {
        // Media3's editing APIs are all marked unstable; the version is pinned instead.
        disable += "UnsafeOptInUsageError"
        abortOnError = false
    }
    // Read straight from the app, without unpacking.
    androidResources { noCompress += listOf("bin", "param") }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // The speech library picks the version for this phone's processor from a folder, so libraries must be real files.
        jniLibs.useLegacyPackaging = true
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.media3.common)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization)
    implementation(libs.mlkit.faces)
    implementation(libs.mlkit.people)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
    debugImplementation(libs.compose.test.manifest)
}
