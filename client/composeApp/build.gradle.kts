import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Закрепляем версии прямых и транзитивных зависимостей для проверяемых сборок.
dependencyLocking {
    lockAllConfigurations()
}

// В Libra Krop получает уже декодированный ImageBitmap; чтение метаданных файлов Krop не используется.
configurations.configureEach {
    if (name.startsWith("desktop")) {
        exclude(group = "com.drewnoakes", module = "metadata-extractor")
    }
}

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    // приложение для ПК (только Linux этого ПК): звук — GStreamer, окно — Compose Desktop
    jvm("desktop")

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("libra")
        // без source map: меньше памяти при сборке и меньше файлов
        compilerOptions { sourceMap.set(false) }
        browser {
            commonWebpackConfig { outputFileName = "libra.js" }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.materialIconsExtended)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(libs.krop)
            implementation(libs.ktor.core)
            implementation(libs.ktor.content)
            implementation(libs.ktor.json)
            implementation(libs.coroutines)
            implementation(libs.serialization)
            implementation(libs.datetime)
            implementation(libs.coil.compose)
            implementation(libs.coil.ktor)
            implementation(libs.kolor)
        }
        androidMain.dependencies {
            implementation(libs.ktor.okhttp)
            implementation(libs.coroutines.android)
            implementation(libs.activity.compose)
            implementation(libs.media3.exoplayer)
            implementation(libs.media3.session)
            implementation(libs.media3.ui)
            implementation(libs.work)
            implementation("androidx.profileinstaller:profileinstaller:1.4.1")
            // замеры: имена composable-функций в трассе Perfetto (сборка с -Plibra.composeTracing), в обычную не входит
            if (providers.gradleProperty("libra.composeTracing").isPresent) {
                implementation("androidx.compose.runtime:runtime-tracing:1.9.4")
                implementation("androidx.tracing:tracing-perfetto-binary:1.0.1")
            }
        }
        // общее у Android и ПК (оба на JVM): спектр из сырого звука
        val jvmSharedMain by creating { dependsOn(commonMain.get()) }
        androidMain.get().dependsOn(jvmSharedMain)
        val desktopMain by getting {
            dependsOn(jvmSharedMain)
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.ktor.okhttp)
                implementation(libs.coroutines.swing)
                implementation(libs.gst)
                implementation("net.java.dev.jna:jna:5.14.0")
            }
        }
        val desktopTest by getting {
            dependencies {
                implementation(kotlin("test-junit"))
                implementation(compose.desktop.uiTestJUnit4)
            }
        }
        wasmJsMain.dependencies {
            implementation(libs.ktor.js)
            implementation(libs.browser)
        }
    }
}

compose.desktop {
    application {
        mainClass = "ru.libra.music.MainKt"
        // имя окна (setWindowClass в main.kt) задаётся через поле XToolkit
        jvmArgs += listOf("--add-opens", "java.desktop/sun.awt.X11=ALL-UNNAMED")
        // JDK 21 из ~/.local/opt (системный 25 Gradle не понимает); runtime собирается в приложение (jlink)
        nativeDistributions {
            packageName = "libra-music"
            packageVersion = "0.1.0"
            // jdk.unsupported — для JNA и Skiko; jdk.httpserver — локальный сервер кэша треков (MediaCache)
            modules("java.desktop", "java.prefs", "jdk.unsupported", "java.net.http", "jdk.crypto.ec", "jdk.httpserver")
        }
    }
}

android {
    namespace = "ru.libra.music"
    compileSdk = 36
    defaultConfig {
        applicationId = "ru.libra.music"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    val releaseStore = providers.environmentVariable("LIBRA_ANDROID_KEYSTORE").orNull
    val releasePasswordFile = providers.environmentVariable("LIBRA_ANDROID_PASSWORD_FILE").orNull
    val releaseAlias = providers.environmentVariable("LIBRA_ANDROID_KEY_ALIAS").orElse("libra-release").get()
    require((releaseStore == null) == (releasePasswordFile == null)) {
        "LIBRA_ANDROID_KEYSTORE and LIBRA_ANDROID_PASSWORD_FILE must both be set"
    }
    val publicSigning = if (releaseStore != null && releasePasswordFile != null) {
        signingConfigs.create("publicRelease") {
            storeFile = file(releaseStore)
            storePassword = file(releasePasswordFile).readText().trimEnd()
            keyAlias = releaseAlias
            keyPassword = storePassword
        }
    } else null
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Для публичного выпуска задаётся ключ вне исходников; без него доступна локальная отладочная подпись.
            signingConfig = publicSigning ?: signingConfigs.getByName("debug")
        }
    }
    if (providers.gradleProperty("libra.includeLicenseReport").orNull == "true") {
        sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/libra-notices"))
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}
