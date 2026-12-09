plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.adorexue.strata.launcher.core"
    compileSdk = 35
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = 26

        // The Strata runtime ships arm64-v8a only; the bridge follows it.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // Thin JNI bridge (libstrata_jni.so) that forwards to libstrata.so through dlsym.
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Failure detail belongs in the CI log: without it a red run only says "there were failing tests".
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

dependencies {
    api(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)

    // Pure-Java XZ decoder: .tar.xz is what the JRE release assets ship as and Android has no
    // system decompressor. Small (about 120 KB) and JVM-testable, which a hand-written decoder would not be.
    implementation(libs.xz)

    testImplementation(libs.junit)
}
