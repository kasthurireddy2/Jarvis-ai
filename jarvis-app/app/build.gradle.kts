import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/** Which test build this is, from -PcombinedTest=true, -PsttTest=true or -PassistantTest=true: id suffix and app name. */
val testBuild: Pair<String, String>? = listOf(
    "combinedTest" to ("combinedtest" to "Jarvis Combined Test"),
    "sttTest" to ("stttest" to "Jarvis STT Test"),
    "assistantTest" to ("assisttest" to "Jarvis Assistant Test"),
).firstOrNull { project.findProperty(it.first) == "true" }?.second

android {
    namespace = "com.kasthuri.jarvis"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kasthuri.jarvis"
        minSdk = 30
        targetSdk = 35
        versionCode = 304
        versionName = "3.0.4"
        manifestPlaceholders["appLabel"] = "@string/app_name"
        // Tools for testing (screen dump, speech test) show only in test and debug builds.
        buildConfigField("boolean", "DEV_TOOLS", (testBuild != null).toString())
        // The speech engine is native code; phones from the last several years are 64-bit ARM.
        ndk {
            abiFilters += "arm64-v8a"
            // Only for the emulator check in CI, which runs an x86_64 phone image.
            if (project.findProperty("emulatorAbi") == "true") abiFilters += "x86_64"
        }

        // A test build installs beside the real app, under its own id and name.
        testBuild?.let { (suffix, name) ->
            applicationIdSuffix = ".$suffix"
            versionNameSuffix = "-$suffix"
            manifestPlaceholders["appLabel"] = name
        }
    }

    val keystorePath = System.getenv("SIGNING_KEYSTORE_PATH")
    signingConfigs {
        if (keystorePath != null) {
            create("ci") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "DEV_TOOLS", "true")
        }
        release {
            // Shrunk (unused code and resources removed) to keep the APK small. Test builds were
            // shrunk the same way, so the release is built the way it was tested.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystorePath != null) signingConfigs.getByName("ci") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Store the speech engine's native library compressed: a smaller download (it is unpacked
    // once on install).
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    buildFeatures {
        buildConfig = true
    }

    // The screenshot test draws Settings with the app's own layouts and theme.
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // Tests only, not in the app: draws screens off the phone for the screenshot test.
    testImplementation("org.robolectric:robolectric:4.14.1")
}
