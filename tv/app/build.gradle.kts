plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mediaserver.tv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mediaserver.tv"
        // 21 cobre praticamente toda Android TV em uso, inclusive caixas antigas.
        minSdk = 21
        targetSdk = 34
        versionCode = 3
        versionName = "1.2"
    }

    // Duas versoes do app, instaladas lado a lado:
    //   web     o app de sempre (WebView do site com ?tv=1) — com.mediaserver.tv
    //   nativo  a interface feita para a TV, em Kotlin — com.mediaserver.tv.nativo
    // As duas usam o mesmo player (PlayerActivity) e a mesma busca do servidor.
    flavorDimensions += "ui"
    productFlavors {
        create("web") { dimension = "ui" }
        create("nativo") {
            dimension = "ui"
            applicationIdSuffix = ".nativo"
            versionNameSuffix = "-nativo"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Media3/ExoPlayer: e por causa dele que a reproducao nao fica na WebView.
    // Toca MKV e manda AC3/DTS para a TV decodificar, o que o Chromium da
    // WebView nao faz de forma confiavel.
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")

    // So no app nativo: rede com a sessao guardada, capas e o QR do pareamento.
    "nativoImplementation"("com.squareup.okhttp3:okhttp:4.12.0")
    "nativoImplementation"("io.coil-kt:coil:2.6.0")
    "nativoImplementation"("com.google.zxing:core:3.4.1")
}
