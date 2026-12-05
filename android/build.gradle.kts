buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // Kadb 2.1.5 (activation pairing from the phone) is built with Kotlin 2.4: the Kotlin 2.2.10 bundled in AGP 9.4.1 cannot read its metadata.
        // AGP takes KGP from the script classpath, so the pin is right here; the compose plugin below uses the same version.
        // https://developer.android.com/build/releases/agp-9-0-0-release-notes
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    }
}

plugins {
    id("com.android.application") version "9.4.1" apply false
    // version = KGP from the buildscript above; the Headswap Desktop launcher is on Compose
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}
