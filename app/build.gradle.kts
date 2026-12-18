import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// ---------------------------------------------------------------------------
// Firma release: se lee de keystore.properties (local) o de variables de
// entorno (GitHub Actions). Si no hay datos, el release sale sin firmar.
// ---------------------------------------------------------------------------
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? =
    keystoreProps.getProperty(key) ?: System.getenv(env)

// Clave incluida en el repo (keystore/iptvdoom-release.jks) como respaldo: así
// todas las compilaciones de Actions salen con la MISMA firma y el botón de
// actualización puede instalar encima. Para más seguridad, usa tu propia clave
// con keystore.properties o secretos de GitHub (tienen prioridad).
val fallbackStore = "keystore/iptvdoom-release.jks"
val releaseStoreFile = signingValue("storeFile", "IPTVDOOM_KEYSTORE_FILE") ?: fallbackStore
val usingFallback = releaseStoreFile == fallbackStore

// Número de compilación: en Actions es el número de ejecución; en local, 1.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)

android {
    namespace = "com.iptvdoom.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.iptvdoom.app"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        // Repositorio donde el actualizador busca nuevas versiones
        buildConfigField("String", "UPDATE_REPO", "\"baskettv23/iptvdoom\"")
        vectorDrawables { useSupportLibrary = true }
    }

    signingConfigs {
        if (releaseStoreFile != null && rootProject.file(releaseStoreFile).exists()) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = if (usingFallback) "iptvdoom2026" else signingValue("storePassword", "IPTVDOOM_KEYSTORE_PASSWORD")
                keyAlias = if (usingFallback) "iptvdoom" else signingValue("keyAlias", "IPTVDOOM_KEY_ALIAS")
                keyPassword = if (usingFallback) "iptvdoom2026" else signingValue("keyPassword", "IPTVDOOM_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Misma firma estable que el release: la debug también se actualiza encima
            signingConfigs.findByName("release")?.let { signingConfig = it }
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        // Las APIs @UnstableApi de Media3 se usan a propósito (con @OptIn);
        // que el lint no bloquee la compilación release.
        abortOnError = false
        checkReleaseBuilds = false
    }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.window)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.animation)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.work.runtime)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.rtsp)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.media3.database)

    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    // Torrents dentro de la app (sin debrid): libtorrent para TV y móviles ARM
    implementation(libs.libtorrent4j)
    implementation(libs.libtorrent4j.arm64)
    implementation(libs.libtorrent4j.arm)
    implementation(libs.coil.gif)
    implementation(libs.kotlinx.coroutines.android)

    // QR y servidor local para pasar listas del móvil a la TV
    implementation(libs.zxing.core)
    implementation(libs.nanohttpd)

    testImplementation(libs.junit)
}
