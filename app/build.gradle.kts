plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.mojtv.app"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.mojtv.app"
        minSdk = 21
        targetSdk = 34
        val runNo = (System.getenv("GITHUB_RUN_NUMBER") ?: "20").toIntOrNull() ?: 20
        versionCode = runNo
        versionName = "build $runNo"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    signingConfigs {
        create("mojtv") {
            storeFile = file("mojtv.keystore")
            storePassword = "IsvpFSGPI3KcVgw0r72ZHD"
            keyAlias = "mojtv"
            keyPassword = "IsvpFSGPI3KcVgw0r72ZHD"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("mojtv") }
        getByName("release") {
            signingConfig = signingConfigs.getByName("mojtv")
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
        }
    }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
dependencies {
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("io.coil-kt:coil:2.6.0")
    implementation("androidx.core:core:1.12.0")
}
