import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.onesixrom.innoextract"
    compileSdk = 35
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.onesixrom.innoextract"
        minSdk = 26
        targetSdk = 35
        // Follows upstream innoextract (1.10-dev); must stay purely numeric for versionCode.
        versionName = "2.0.0"
        versionCode = versionName!!.split(".").fold(0) { code, part -> code * 100 + part.toInt() }
        base.archivesName = "$applicationId-v.$versionName"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
                cppFlags += listOf("-fexceptions", "-frtti")
            }
        }
    }

    val releaseKey = listOf("RELEASE_STORE_FILE", "RELEASE_STORE_PASSWORD", "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD")
        .associateWith { (findProperty(it) as String?) ?: System.getenv(it) }
    val hasReleaseKey = releaseKey.values.all { !it.isNullOrEmpty() }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseKey.getValue("RELEASE_STORE_FILE")!!)
                storePassword = releaseKey["RELEASE_STORE_PASSWORD"]
                keyAlias = releaseKey["RELEASE_KEY_ALIAS"]
                keyPassword = releaseKey["RELEASE_KEY_PASSWORD"]
            }
        }
    }

    buildTypes {
        debug {
            // Dev build installs side by side with the release app (DEV ribbon icon from src/debug).
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            resValue("string", "app_name", "InnoExtract Dev")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            // No pinned version: locally cmake.dir in local.properties picks the system CMake,
            // on CI the Android SDK's default CMake is installed automatically.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}
