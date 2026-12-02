import java.io.File
import java.net.URI
import java.util.Properties
import java.util.zip.ZipInputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

plugins {
    id("com.android.application")
}

val ublockVersion = "1.77.4"
val ublockDownloadUrl =
    "https://github.com/gorhill/uBlock/releases/download/$ublockVersion/uBlock0_$ublockVersion.firefox.signed.xpi"

abstract class PrepareUBlockExtensionTask : DefaultTask() {
    @get:Input
    abstract val downloadUrl: Property<String>

    @get:Input
    abstract val extensionVersion: Property<String>

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val localOverrideXpi: RegularFileProperty

    @get:OutputDirectory
    abstract val outputAssetsDir: DirectoryProperty

    @TaskAction
    fun prepare() {
        val assetsRoot = outputAssetsDir.get().asFile
        val targetDir = File(assetsRoot, "ublock_origin")
        val cacheDir = File(assetsRoot.parentFile, "ublock-cache")
        cacheDir.mkdirs()

        val xpiFile = if (localOverrideXpi.isPresent && localOverrideXpi.get().asFile.exists()) {
            logger.lifecycle("Using local uBlock Origin XPI: ${localOverrideXpi.get().asFile.absolutePath}")
            localOverrideXpi.get().asFile
        } else {
            val cachedXpi = File(cacheDir, "uBlock0_${extensionVersion.get()}.firefox.signed.xpi")
            if (!cachedXpi.exists() || cachedXpi.length() == 0L) {
                logger.lifecycle("Downloading uBlock Origin ${extensionVersion.get()} from ${downloadUrl.get()}")
                val tmpFile = File(cacheDir, "${cachedXpi.name}.part")
                URI(downloadUrl.get()).toURL().openStream().use { input ->
                    tmpFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                if (cachedXpi.exists()) cachedXpi.delete()
                check(tmpFile.renameTo(cachedXpi)) {
                    "Failed to move downloaded uBlock XPI into ${cachedXpi.absolutePath}"
                }
            } else {
                logger.lifecycle("Using cached uBlock Origin XPI: ${cachedXpi.absolutePath}")
            }
            cachedXpi
        }

        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        targetDir.mkdirs()

        ZipInputStream(xpiFile.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val entryName = entry.name
                if (!entry.isDirectory && !entryName.startsWith("META-INF/")) {
                    val outFile = File(targetDir, entryName)
                    val canonicalTarget = targetDir.canonicalPath
                    val canonicalOut = outFile.canonicalPath
                    require(canonicalOut.startsWith(canonicalTarget + File.separator)) {
                        "Blocked unsafe zip entry: $entryName"
                    }
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { out ->
                        zip.copyTo(out)
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val manifest = File(targetDir, "manifest.json")
        check(manifest.exists()) {
            "Extracted uBlock Origin extension is missing manifest.json in ${targetDir.absolutePath}"
        }
    }
}

val ublockGeneratedAssetsDir = layout.buildDirectory.dir("generated/ublockAssets")
val localXpiOverride = rootProject.layout.projectDirectory.file("extensions/ublock_origin.xpi")

val prepareUBlockExtension by tasks.registering(PrepareUBlockExtensionTask::class) {
    description = "Downloads (or reads local) uBlock Origin .xpi and unpacks it into GeckoView assets"
    group = "build setup"
    downloadUrl.set(ublockDownloadUrl)
    extensionVersion.set(ublockVersion)
    if (localXpiOverride.asFile.exists()) {
        localOverrideXpi.set(localXpiOverride)
    }
    outputAssetsDir.set(ublockGeneratedAssetsDir)
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.wtube.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.wtube.tv"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "UBLOCK_VERSION", "\"$ublockVersion\"")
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
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    androidResources {
        // Default AAPT pattern excludes <dir>_*, which strips WebExtension _locales/ directories.
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }

    packaging {
        jniLibs {
            // Compresses GeckoView native .so libraries inside the APK, reducing download size by ~55%.
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "DebugProbesKt.bin",
                "META-INF/*.version"
            )
        }
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            prepareUBlockExtension,
            PrepareUBlockExtensionTask::outputAssetsDir
        )
    }
}

dependencies {
    implementation("org.mozilla.geckoview:geckoview-omni:152.0.20260713164047")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")

    testImplementation("junit:junit:4.13.2")
}
