import java.util.Properties

plugins {
    id("com.android.application")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.wtube.lite"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.wtube.lite"
        minSdk = 26
        targetSdk = 36
        // -P overrides exist to build a "newer" APK when testing the updater.
        versionCode = (project.findProperty("wtubeVersionCode") as String?)?.toInt() ?: 4
        versionName = (project.findProperty("wtubeVersionName") as String?) ?: "2.1.0"
        buildConfigField(
            "String",
            "UPDATE_FEED_URL",
            "\"https://api.github.com/repos/TheWiche/W-Tube/releases/latest\""
        )

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Installs next to the released app, so testing never touches the real one.
            applicationIdSuffix = ".debug"
            (project.findProperty("updateFeedUrl") as String?)?.let { url ->
                buildConfigField("String", "UPDATE_FEED_URL", "\"$url\"")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (keystorePropsFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor (debug only) uses Java APIs that Android gained in API 33.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "DebugProbesKt.bin",
                "META-INF/*.version"
            )
        }
    }
}

// NewPipeExtractor brings a newer kotlin-stdlib than AGP's built-in compiler reads by default.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    if (name.contains("Debug")) compilerOptions.freeCompilerArgs.add("-Xskip-metadata-version-check")
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    // Native player prototype, debug builds only. NewPipeExtractor is GPL-3.0: shipping it in a
    // release means releasing the app under that license.
    debugImplementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.2")
    debugImplementation("androidx.media3:media3-exoplayer:1.11.2")
    debugImplementation("androidx.media3:media3-exoplayer-hls:1.11.2")
    debugImplementation("androidx.media3:media3-ui:1.11.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
