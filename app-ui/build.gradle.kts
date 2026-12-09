plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

/**
 * Version rule (docs/versioning.md). CI computes the name and the code and hands them over in the
 * environment; a build without them is a local one and must not pretend to be a numbered CI build,
 * so it says "<VERSION>-alpha.local" with code 1. Never hard-code the numbers again: the APK has to
 * keep installing over the previous one.
 */
val ciVersionName: String? = providers.environmentVariable("STRATA_VERSION_NAME").orNull
val ciVersionCode: Int? = providers.environmentVariable("STRATA_VERSION_CODE").orNull?.toIntOrNull()

/** Release line, e.g. 0.1.0. Read here so a local build still shows which line it came from. */
val releaseLine: String = rootProject.file("VERSION")
    .takeIf { it.isFile }
    ?.readText()
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: "0.0.0"

val launcherVersionName: String = ciVersionName ?: "$releaseLine-alpha.local"
val launcherVersionCode: Int = ciVersionCode ?: 1

android {
    namespace = "com.strata.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.strata.launcher"
        minSdk = 26
        targetSdk = 35
        versionCode = launcherVersionCode
        versionName = launcherVersionName
    }

    buildFeatures {
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    /**
     * LWJGL loads its native libraries by absolute path through java.library.path, which only works
     * when the .so files exist on disk. That is exactly what legacy packaging guarantees: without it
     * (extractNativeLibs=false) nativeLibraryDir stays empty and every load fails.
     */
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

dependencies {
    implementation(project(":core-host"))
    implementation(project(":overlay"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.material)
}