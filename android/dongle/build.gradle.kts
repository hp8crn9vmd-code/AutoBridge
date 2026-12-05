import java.util.Properties

plugins {
    id("com.android.application")
}

// The same key as Headswap (see app/build.gradle.kts), if it is present on the machine
val releaseProps = Properties().apply {
    val f = file("${System.getProperty("user.home")}/.android-keys/autobridge-release.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.autobridge.app.dongle"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.autobridge.app.dongle"
        // RK3066 sticks (UG007, MK808) run Android 4.1
        minSdk = 16
        targetSdk = 22
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        if (releaseProps.isNotEmpty()) {
            create("release") {
                storeFile = file(releaseProps.getProperty("storeFile"))
                storePassword = releaseProps.getProperty("storePassword")
                keyAlias = releaseProps.getProperty("keyAlias")
                keyPassword = releaseProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // targetSdk 22 on purpose: on 4.1 and without runtime permissions
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
        abortOnError = false
    }
}
