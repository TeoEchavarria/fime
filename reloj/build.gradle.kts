plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/*
 * La app del reloj (Wear OS).
 *
 * El applicationId es EL MISMO que el del teléfono, y no es un descuido: la capa
 * de datos de Wear OS solo conecta las dos apps si comparten paquete y firma.
 * Con otro identificador el teléfono y el reloj no se verían.
 *
 * No declara INTERNET, igual que el teléfono: todo viaja por Bluetooth.
 */
android {
    namespace = "com.fime.reloj"
    compileSdk = 35

    defaultConfig {
        applicationId = "fime.echavarrias"
        // Wear OS 3 (Galaxy Watch4 en adelante).
        minSdk = 30
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    // Mismo formato de mensajes que el teléfono: se compila desde la misma carpeta.
    sourceSets["main"].java.srcDir("../protocolo/src/main/kotlin")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.wear.compose.material)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)

    // El tile: el widget del reloj con uno o dos bolsillos.
    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.concurrent.futures)

    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.play.services)

    debugImplementation(libs.androidx.ui.tooling)
}
