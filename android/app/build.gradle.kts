import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release key lives outside the project: %USERPROFILE%\.android-keys\autobridge-release.properties,
// or in CI from GitHub Secrets (ADR 0091): AUTOBRIDGE_KEYSTORE (path to the decoded .jks) + AUTOBRIDGE_KEYSTORE_PASSWORD,
// alias "autobridge", key password = store password. Without either the release APK is built unsigned.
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
    namespace = "com.autobridge.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.autobridge.app"
        minSdk = 33 // AutoBridge: desktop mode only, it requires Android 13+
        targetSdk = 37
        versionCode = 143
        versionName = "6.4.12"
        // "Wireless": enabled in all builds since 2.0.0; to turn it off for testing: gradlew assembleRelease -Pwlbeta=false
        // UI in English and Arabic only: other translations do not go into the APK
        androidResources { localeFilters += listOf("en", "ar") }
        buildConfigField("boolean", "WIRELESS_BETA", (project.findProperty("wlbeta") != "false").toString())
    }

    buildFeatures {
        buildConfig = true
        aidl = true
        compose = true
    }

    signingConfigs {
        // A permanent debug key in the repository: CI builds are signed the same way, a new version installs over the old one
        // and updates from GitHub Releases. It protects nothing, it only keeps the signature stable between builds.
        getByName("debug") {
            storeFile = file("autobridge-debug.keystore")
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
        debug {
            buildConfigField("boolean", "WIRELESS_BETA", "true")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
        // smoke test before a release: a debug build with a different applicationId, installed on the phone next to the release (release settings are untouched)
        create("smoke") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".smoke"
            versionNameSuffix = "-smoke"
            matchingFallbacks += listOf("debug")
        }
    }

    sourceSets {
        // Compile the pure JVM receiver protocol as test-only sources for sender/receiver interoperability.
        getByName("test") {
            kotlin.srcDir("../emulator/src/main/java/com/autobridge/emulator/proto")
            kotlin.srcDir("../emulator/src/main/java/com/autobridge/emulator/net")
        }
        // debug transport for the HU emulator (DebugTransport); its own manifest: exported BridgeService as in debug and without the TEMPLATE_RENDERER <permission>
        getByName("smoke") {
            kotlin.srcDir("src/debug/java")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // Bouncy Castle from Kadb puts identical notices into several modules; keep them instead of failing on duplicates.
        resources.merges += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    // Lint in CI (ADR 0119): old findings are in the baseline, a new error fails the build
    lint {
        baseline = file("lint-baseline.xml")
        abortOnError = true
        checkDependencies = false
    }
}

// Connection diagnostics rules are shared with tools/logdiag.py: they live in tools/ and are copied into the APK as assets/logdiag_rules.json
abstract class CopyLogdiagRules : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val rules: RegularFileProperty

    @get:OutputDirectory
    abstract val outDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val dir = outDir.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        rules.get().asFile.copyTo(File(dir, "logdiag_rules.json"), overwrite = true)
    }
}

val copyLogdiagRules = tasks.register<CopyLogdiagRules>("copyLogdiagRules") {
    rules.set(rootProject.layout.projectDirectory.file("../tools/logdiag_rules.json"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyLogdiagRules, CopyLogdiagRules::outDir)
    }
}

dependencies {
    implementation("androidx.annotation:annotation:1.8.1")
    // Headswap Desktop activation from the phone itself: pairing and connecting to its own adbd via wireless debugging
    implementation("com.flyfishxu:kadb:2.1.5")
    // Kadb.pair is suspend; called from a worker thread via runBlocking
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    // Headswap Desktop launcher: no material3 or icons, our own design on foundation
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.activity:activity-compose:1.11.0")
    // our own Car App Library host for desktop navigators (AIDL ICarApp/ICarHost, Trip/Template models), see carapp/
    implementation("androidx.car.app:app:1.7.0")
    testImplementation("junit:junit:4.13.2")
    // In unit tests android.jar is stubs (isReturnDefaultValues), LogDiag needs the real org.json
    testImplementation("org.json:json:20240303")
}


// Unit tests are never taken from the build cache: CI must really run them (the end-to-end test also writes
// build/reports/e2e outside the task outputs, and a cached result would leave that report missing).
tasks.withType<Test>().configureEach {
    outputs.cacheIf { false }
}
