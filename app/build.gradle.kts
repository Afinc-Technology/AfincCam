import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
// Assinatura do APK. A chave fica fora do repositorio: o local.properties (que nao vai para o git) aponta para um
// arquivo com storeFile, storePassword, keyAlias e keyPassword, na linha  afinccam.signing=<caminho>.
// Sem essa linha, o APK sai com a chave de depuracao do computador, o que basta para compilar e testar.
val signing: Properties? = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}.getProperty("afinccam.signing")?.let { File(it) }?.takeIf { it.exists() }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }
}

android {
    namespace = "br.com.afinc.cam"
    compileSdk = 34
    defaultConfig {
        applicationId = "br.com.afinc.cam"
        minSdk = 29
        targetSdk = 34
        versionCode = 10601
        versionName = "1.6.1"
    }
    signing?.let { p ->
        signingConfigs {
            create("afinc") {
                storeFile = File(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
        buildTypes {
            getByName("debug") { signingConfig = signingConfigs.getByName("afinc") }
            getByName("release") { signingConfig = signingConfigs.getByName("afinc") }
        }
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
