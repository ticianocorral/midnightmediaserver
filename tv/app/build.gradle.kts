plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mediaserver.tv"
    compileSdk = 34

    defaultConfig {
        // Com ".nativo" desde quando convivia com o app antigo (WebView, removido):
        // trocar o id faria a TV tratar como outro app, sem atualizar o instalado.
        applicationId = "com.mediaserver.tv.nativo"
        // 21 cobre praticamente toda Android TV em uso, inclusive caixas antigas.
        minSdk = 21
        targetSdk = 34
        versionCode = 3
        versionName = "1.2"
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
    // Media3/ExoPlayer: toca MKV e manda AC3/DTS para a TV decodificar.
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")

    // Rede com a sessao guardada, capas e o QR do pareamento.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil:2.6.0")
    implementation("com.google.zxing:core:3.4.1")
}
