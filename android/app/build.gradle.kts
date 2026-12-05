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
        minSdk = 33 // AutoBridge: только режим рабочего стола, он требует Android 13+
        targetSdk = 37
        versionCode = 124
        versionName = "1.0.12"
        // «По воздуху» (беспровод): с 2.0.0 включён во всех сборках; выключить для проверки: gradlew assembleRelease -Pwlbeta=false
        // интерфейс только на английском и арабском: остальные переводы в APK не попадают
        androidResources { localeFilters += listOf("en", "ar") }
        buildConfigField("boolean", "WIRELESS_BETA", (project.findProperty("wlbeta") != "false").toString())
    }

    buildFeatures {
        buildConfig = true
        aidl = true
        compose = true
    }

    signingConfigs {
        // Постоянный debug-ключ в репозитории: сборки CI подписаны одинаково, новая версия ставится поверх старой
        // и обновляется из GitHub Releases. Ничего не защищает, только сохраняет подпись между сборками.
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
        // smoke-тест перед релизом: debug-сборка с другим applicationId, ставится на телефон рядом с release (настройки release не трогаем)
        create("smoke") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".smoke"
            versionNameSuffix = "-smoke"
            matchingFallbacks += listOf("debug")
        }
    }

    sourceSets {
        // debug-транспорт для эмулятора ГУ (DebugTransport); манифест свой: exported BridgeService как в debug и без <permission> TEMPLATE_RENDERER
        getByName("smoke") {
            kotlin.srcDir("src/debug/java")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // Bouncy Castle из Kadb кладёт одинаковые уведомления в несколько модулей; сохраняем их, а не падаем на дубликатах.
        resources.merges += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    // Lint в CI (ADR 0119): старые замечания - в базовой линии, новая ошибка валит сборку
    lint {
        baseline = file("lint-baseline.xml")
        abortOnError = true
        checkDependencies = false
    }
}

// Правила диагностики подключения общие с tools/logdiag.py: лежат в tools/, в APK копируются как assets/logdiag_rules.json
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
    // активация Headswap Desktop с самого телефона: пейринг и подключение к своему adbd по беспроводной отладке
    implementation("com.flyfishxu:kadb:2.1.5")
    // Kadb.pair - suspend; зовём из рабочего потока через runBlocking
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    // лаунчер Headswap Desktop: без material3 и иконок, свой дизайн на foundation
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.activity:activity-compose:1.11.0")
    // свой хост Car App Library для навигаторов рабочего стола (AIDL ICarApp/ICarHost, модели Trip/Template), см. carapp/
    implementation("androidx.car.app:app:1.7.0")
    testImplementation("junit:junit:4.13.2")
    // В unit-тестах android.jar — заглушки (isReturnDefaultValues), настоящий org.json нужен LogDiag
    testImplementation("org.json:json:20240303")
}

