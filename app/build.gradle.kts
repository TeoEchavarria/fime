import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Las credenciales de firma viven fuera del repo, en keystore.properties (ignorado
// por git). Si el archivo no existe se compila igual: el debug funciona y el release
// sale sin firmar, que es preferible a versionar la contraseña del keystore.
val archivoKeystore = rootProject.file("keystore.properties")
val propiedadesKeystore = Properties().apply {
    if (archivoKeystore.exists()) archivoKeystore.inputStream().use { load(it) }
}
/*
 * Se valida campo por campo, no sólo que el archivo exista. Un valor vacío o con
 * el CAMBIAME de la plantilla llega hasta bundletool y revienta con "keystore
 * password was incorrect", que hace pensar que la contraseña está mal cuando lo
 * que pasa es que no hay contraseña.
 */
val problemasDeFirma: List<String> = when {
    !archivoKeystore.exists() -> listOf("falta el archivo keystore.properties en la raíz")

    else -> listOf("storeFile", "storePassword", "keyAlias", "keyPassword").mapNotNull { campo ->
        val valor = propiedadesKeystore.getProperty(campo)
        when {
            valor.isNullOrBlank() -> "$campo está vacío"
            valor == "CAMBIAME" -> "$campo sigue con el CAMBIAME de la plantilla"
            else -> null
        }
    } + listOfNotNull(
        // PKCS12 usa una sola contraseña para todo el almacén; si difieren,
        // bundletool falla con un mensaje que señala al store password.
        "las contraseñas de store y de clave tienen que ser iguales (el keystore es PKCS12)"
            .takeIf {
                val s = propiedadesKeystore.getProperty("storePassword")
                val k = propiedadesKeystore.getProperty("keyPassword")
                !s.isNullOrBlank() && !k.isNullOrBlank() && s != k
            },
        "storeFile apunta a un archivo que no existe"
            .takeIf {
                val ruta = propiedadesKeystore.getProperty("storeFile")
                !ruta.isNullOrBlank() && !rootProject.file(ruta).exists()
            },
    )
}

val hayFirmaDeRelease = problemasDeFirma.isEmpty()

// Sin firma, Gradle produciría igual un AAB, pero sin firmar, y Play lo rechaza al
// subirlo ("Todos los bundles subidos deben estar firmados"). El nombre del archivo
// no lo delata: a diferencia del APK, el bundle no lleva sufijo "-unsigned". Mejor
// romper aquí, diciendo qué campo falta.
if (!hayFirmaDeRelease) {
    gradle.taskGraph.whenReady {
        val empaquetadoDeRelease = allTasks.any {
            it.name.matches(Regex("^(package|sign)(Play|Full)Release(Bundle)?$"))
        }
        if (empaquetadoDeRelease) {
            error(
                """
                No se puede firmar el release:

                ${problemasDeFirma.joinToString("\n                ") { "  · $it" }}

                Crea el keystore (una sola vez):
                  keytool -genkeypair -v -keystore ~/llaves/fime-release.jks \
                    -alias fime -keyalg RSA -keysize 4096 -validity 10000 -storetype PKCS12

                Y rellena keystore.properties con esa MISMA contraseña en
                storePassword y en keyPassword. Ver PUBLICACION.md.
                """.trimIndent()
            )
        }
    }
}

android {
    namespace = "com.fime"
    compileSdk = 35

    defaultConfig {
        // El identificador con el que la app queda registrada en Play. Es distinto
        // del namespace a propósito: el namespace solo nombra el paquete del código
        // y de la clase R, y renombrarlo obligaría a mover todos los fuentes.
        applicationId = "fime.echavarrias"
        minSdk = 26
        targetSdk = 35

        // versionCode tiene que subir en CADA subida a Play, aunque versionName no
        // cambie. Play rechaza un AAB cuyo versionCode ya exista.
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hayFirmaDeRelease) {
            create("release") {
                storeFile = rootProject.file(propiedadesKeystore.getProperty("storeFile"))
                storePassword = propiedadesKeystore.getProperty("storePassword")
                keyAlias = propiedadesKeystore.getProperty("keyAlias")
                keyPassword = propiedadesKeystore.getProperty("keyPassword")
            }
        }
    }

    /*
     * Google Play sólo permite READ_SMS/RECEIVE_SMS a apps que son el gestor de SMS
     * por defecto y a un puñado de casos concretos; "leer los SMS del banco para
     * registrar gastos" no está en esa lista y se rechaza (le pasó a Bluecoins y a
     * varias más). De ahí los dos sabores:
     *
     *   play → sin permisos de SMS. Es el que se sube a la tienda.
     *   full → con lectura de SMS. Sólo para instalar por APK a mano.
     *
     * La diferencia real está en src/full/AndroidManifest.xml y en la bandera
     * SMS_HABILITADO que la UI consulta. Ver PUBLICACION.md.
     */
    flavorDimensions += "distribucion"
    productFlavors {
        create("play") {
            dimension = "distribucion"
            buildConfigField("boolean", "SMS_HABILITADO", "false")
            buildConfigField("boolean", "DEMO", "false")
        }
        create("full") {
            dimension = "distribucion"
            buildConfigField("boolean", "SMS_HABILITADO", "true")
            buildConfigField("boolean", "DEMO", "false")
        }
        /*
         * Sabor "demo": una instalación de vitrina para enseñar la app en redes
         * sin exponer el estado bancario real.
         *
         *   · applicationIdSuffix ".demo" → queda como un paquete aparte
         *     (fime.echavarrias.demo) que convive con la app real y tiene su
         *     PROPIA base de datos, así que jamás lee ni escribe los datos de
         *     verdad.
         *   · DEMO = true → en el primer arranque, SembradorDemo rellena la base
         *     con productos, movimientos y extractos inventados. Ninguna cifra
         *     corresponde a una cuenta real.
         *   · Sin SMS: la vitrina no captura nada; los datos son sembrados.
         *
         * El nombre visible ("Fime Demo") vive en src/demo/res/values/strings.xml.
         */
        create("demo") {
            dimension = "distribucion"
            applicationIdSuffix = ".demo"
            versionNameSuffix = "-demo"
            buildConfigField("boolean", "SMS_HABILITADO", "false")
            buildConfigField("boolean", "DEMO", "true")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hayFirmaDeRelease) signingConfig = signingConfigs.getByName("release")
        }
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
        // Necesario para que buildConfigField genere SMS_HABILITADO.
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// Exporta el esquema de Room a app/schemas para poder versionar migraciones.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)


    testImplementation(libs.junit)
    // org.json viene en Android pero en los tests unitarios está vacío; esta
    // implementación real permite probar el parser sin dispositivo.
    testImplementation("org.json:json:20240303")
    testImplementation(libs.kotlinx.coroutines.test)
    // Abre y evalúa el .xlsx que genera la app para comprobar que sus fórmulas
    // dan lo mismo que el motor de proyección. Test-only: no entra en el APK.
    testImplementation(libs.poi.ooxml)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)

    debugImplementation(libs.androidx.ui.tooling)
}
