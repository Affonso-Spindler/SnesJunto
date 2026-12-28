import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Endereço do servidor de convites; vazio desativa o online.
val serverUrl = providers.gradleProperty("snesjunto.serverUrl").getOrElse("")

// Chave de assinatura fora do repositório. Sem ela, o release sai sem assinatura.
val signing = Properties().apply {
    file("${System.getProperty("user.home")}/.snesjunto/keystore.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "com.affonso.snesjunto"
    compileSdk = 34
    ndkVersion = "27.1.12297006"

    defaultConfig {
        applicationId = "com.affonso.snesjunto"
        minSdk = 29
        targetSdk = 34
        versionCode = 10
        versionName = "2.0.1"
        buildConfigField("String", "SERVER_URL", "\"$serverUrl\"")
        // Os links de convite deste endereço abrem o app.
        manifestPlaceholders["inviteHost"] = serverUrl.takeIf { it.isNotEmpty() }?.let { uri(it).host } ?: "localhost"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Release sempre: o núcleo sem otimização não atinge a velocidade do console.
        externalNativeBuild { cmake { arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_shared") } }
    }
    signingConfigs {
        if (!signing.isEmpty) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("password")
            keyAlias = "snesjunto"
            keyPassword = signing.getProperty("password")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".dev"; ndk { abiFilters += listOf("arm64-v8a", "x86_64") } }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Só celulares; -PreleaseAbi=x86_64 gera a mesma versão para testar no emulador.
            ndk { abiFilters += providers.gradleProperty("releaseAbi").getOrElse("arm64-v8a") }
        }
    }
    packaging { jniLibs { useLegacyPackaging = true } } // compacta as bibliotecas nativas no APK
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    buildFeatures { compose = true; buildConfig = true; prefab = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("com.google.oboe:oboe:1.9.3")
    implementation("io.github.webrtc-sdk:android:150.7871.10")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("org.json:json:20240303") // org.json de verdade nos testes da JVM (o do android.jar é só casca)
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
