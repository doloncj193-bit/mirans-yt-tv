plugins {
    id("com.android.application")
}

android {
    namespace = "com.noredirect.yttv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.noredirect.yttv"
        minSdk = 17
        targetSdk = 35
        versionCode = 44
        versionName = "3.2.8-beta"
        multiDexEnabled = true
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            // Conscrypt native TLS is only needed/loaded on Android 4.4 (32-bit).
            // Excluding its 64-bit .so keeps old 4KB-aligned native code out of
            // modern 64-bit installs (16KB page-size devices, Android 15+).
            excludes += setOf(
                "lib/arm64-v8a/libconscrypt*.so",
                "lib/x86_64/libconscrypt*.so"
            )
        }
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt"
            )
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.0.4")

    implementation("androidx.multidex:multidex:2.0.1")
    implementation("androidx.annotation:annotation:1.7.1")
    implementation("androidx.core:core:1.12.0")
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")
    // Pull-to-refresh (minSdk 14+, safe on Android 4.4 and modern Android)
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    // YouTube stream extraction (supports 1080p adaptive + progressive streams)
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")

    // OkHttp 3.12.x supports Android 4.4 (API 19) natively + Conscrypt TLS 1.2/1.3
    implementation("com.squareup.okhttp3:okhttp:3.12.13")
    implementation("org.conscrypt:conscrypt-android:2.5.2")

    // ExoPlayer 2.18.x supports minSdk 16 (API 19 compatible) + MergingMediaSource for 1080p + HLS for Live streams
    implementation("com.google.android.exoplayer:exoplayer-core:2.18.7")
    implementation("com.google.android.exoplayer:exoplayer-hls:2.18.7")
    implementation("com.google.android.exoplayer:exoplayer-ui:2.18.7")
}
