pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Kadb takes SPAKE2 for pairing from JitPack
        maven("https://jitpack.io") {
            content { includeGroup("com.github.Flyfish233") }
        }
    }
}

rootProject.name = "autobridge"
include(":app")
// Dongle: an Android stick in the HU's USB, pushes the AOA stream over Wi-Fi to the phone with Headswap
include(":dongle")
// CarLife HU emulator for a tablet: a phone with AutoBridge over USB (AOA), ADR 0093
include(":emulator")
