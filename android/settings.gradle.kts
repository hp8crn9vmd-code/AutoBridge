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
        // Kadb берёт для сопряжения SPAKE2 с JitPack
        maven("https://jitpack.io") {
            content { includeGroup("com.github.Flyfish233") }
        }
    }
}

rootProject.name = "autobridge"
include(":app")
// Свисток: Android-стик в USB ГУ, гонит AOA-поток по Wi-Fi на телефон с Headswap
include(":dongle")
// Эмулятор ГУ CarLife для планшета: телефон с AutoBridge по USB (AOA), ADR 0093
include(":emulator")
