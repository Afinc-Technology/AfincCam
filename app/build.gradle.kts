plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "br.com.afinc.cam"
    compileSdk = 34
    defaultConfig {
        applicationId = "br.com.afinc.cam"
        minSdk = 29
        targetSdk = 34
        versionCode = 10600
        versionName = "1.6.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    // testes da logica pura (traducao, regras de pedidos, cifra do canal), que rodam no computador, sem telefone
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
