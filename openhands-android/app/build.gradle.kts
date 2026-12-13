plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Which CPU the APK is built for. scripts/fetch-deps.sh must be run for the same ABI.
val ohaAbi = (findProperty("oha.abi") as String?) ?: "arm64-v8a"
val ohaVersionCode = (findProperty("oha.versionCode") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "dev.blitz.openhandsmobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.blitz.openhandsmobile"
        minSdk = 26
        // 28 on purpose: like Termux, the app runs programs it unpacks into its own
        // storage (the Ubuntu environment), which Android blocks for targetSdk >= 29.
        targetSdk = 28
        versionCode = ohaVersionCode
        versionName = "0.1.$ohaVersionCode"
        ndk { abiFilters += ohaAbi }
    }

    signingConfigs {
        // A fixed key so each new build installs over the previous one.
        // It's a throwaway debug key, not a secret.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    packaging {
        // Extract proot + its loader to the native library folder, where they can run.
        jniLibs { useLegacyPackaging = true }
    }

    androidResources {
        // .tgz, not .tar.gz: AGP would silently gunzip a .gz asset.
        noCompress += listOf("tgz")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
        disable += listOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }
}

dependencies {
    implementation("com.github.termux.termux-app:terminal-view:v0.118.0")
    implementation("org.apache.commons:commons-compress:1.27.1")
}
