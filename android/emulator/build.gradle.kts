import java.util.Properties

plugins {
    id("com.android.application")
}

// CarLife head-unit emulator for a tablet (ADR 0093). Release key as the app's (ADR 0091): CI secrets or the local file.
val releaseProps = Properties().apply {
    val f = file("${System.getProperty("user.home")}/.android-keys/autobridge-release.properties")
    if (f.exists()) f.inputStream().use { load(it) }
    val ks = System.getenv("AUTOBRIDGE_KEYSTORE")
    val pw = System.getenv("AUTOBRIDGE_KEYSTORE_PASSWORD")
    if (!ks.isNullOrBlank() && !pw.isNullOrBlank()) {
        setProperty("storeFile", ks)
        setProperty("storePassword", pw)
        setProperty("keyAlias", System.getenv("AUTOBRIDGE_KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: "autobridge")
        setProperty("keyPassword", pw)
    }
}

android {
    namespace = "com.autobridge.emulator"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.autobridge.emulator"
        // tablets and old car-style Android head units
        minSdk = 26
        targetSdk = 37
        versionCode = 17
        versionName = "2.4.1"
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("../app/autobridge-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// Unit tests are never taken from the build cache: CI must really run them (the end-to-end test also writes
// build/reports/e2e outside the task outputs, and a cached result would leave that report missing).
tasks.withType<Test>().configureEach {
    outputs.cacheIf { false }
}
