plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.knox.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    // Per-build version derived from the CI run number, so every build installs
    // over the previous one. BASE is larger than any versionCode ever committed.
    val versionBase = 1000
    val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0

    // Permanent signing key, provided by CI through environment variables. When
    // the keystore path is absent (local builds, PRs without secrets) Gradle
    // falls back to the default debug signing key.
    val knoxKeystorePath = System.getenv("KNOX_KEYSTORE_PATH")
    val hasKnoxSigning = !knoxKeystorePath.isNullOrBlank()

    signingConfigs {
        if (hasKnoxSigning) {
            create("knox") {
                storeFile = file(knoxKeystorePath!!)
                storePassword = System.getenv("KNOX_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KNOX_KEY_ALIAS")
                keyPassword = System.getenv("KNOX_KEY_PASSWORD")
            }
        }
    }

    defaultConfig {
        applicationId = "com.knox.app"
        minSdk = 26
        targetSdk = 37
        versionCode = versionBase + runNumber
        versionName = "1.0.$runNumber"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildTypes {
        debug {
            if (hasKnoxSigning) signingConfig = signingConfigs.getByName("knox")
        }
        release {
            // R8 stays off on purpose: it cannot be tested without a device.
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // With the keystore the release is signed with the permanent key,
            // otherwise it falls back to the debug key so it stays installable.
            signingConfig = if (hasKnoxSigning) {
                signingConfigs.getByName("knox")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += listOf(
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "*.SF",
                "*.DSA",
                "*.RSA",
                "META-INF/INDEX.LIST",
            )
        }
        jniLibs {
            useLegacyPackaging = true
            // The bundled proot, loader and llama-server are executables, not
            // libraries: keep their symbols so packaging never touches them.
            keepDebugSymbols += "**/*.so"
        }
    }

    lint {
        // A release build runs lint, and a lint error fails the build.
        abortOnError = true
        checkReleaseBuilds = true
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material.icons.extended)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.commons.compress)
    implementation(libs.jsoup)

    implementation(platform(libs.sora.editor.bom))
    implementation(libs.sora.editor)
    implementation(libs.sora.editor.language.textmate)

    implementation(libs.jgit)
    implementation(libs.slf4j.nop)
}
