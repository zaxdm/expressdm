import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Avisos al momento (Firebase). Solo se activan si estÃ¡ el archivo que se
// descarga de la consola de Firebase; sin Ã©l la app compila igual y revisa las
// alertas por su cuenta cada rato.
if (file("google-services.json").exists()) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
}

/**
 * La clave de Gemini se lee de local.properties, que no se versiona.
 * Si falta, la app compila igual y el asistente queda desactivado con un
 * mensaje claro en pantalla, en vez de fallar en tiempo de ejecuciÃ³n.
 */
private val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

val geminiApiKey: String = localProperties.getProperty("GEMINI_API_KEY", "")

/**
 * DirecciÃ³n del servidor propio. Si estÃ¡ vacÃ­a, la app guarda todo en el
 * telÃ©fono, como antes de que el servidor existiera.
 */
val backendUrl: String = localProperties.getProperty("BACKEND_URL", "")
val googleWebClientId: String = localProperties.getProperty("GOOGLE_WEB_CLIENT_ID", "").trim()

/** Correo de soporte. Si estÃ¡ vacÃ­o, la pantalla de Soporte no ofrece contacto. */
val supportEmail: String = localProperties.getProperty("SUPPORT_EMAIL", "").trim()

/** Clave de Google solo para saber si un punto tiene fotos de la calle. Vacía: no se pregunta. */
val streetViewKey: String = localProperties.getProperty("STREET_VIEW_KEY", "").trim()

/**
 * La web de Subo. Los enlaces que se comparten apuntan a ella y, con la app
 * instalada, se abren en la app. No es un secreto; se puede cambiar con WEB_URL
 * en local.properties el dÃ­a que haya dominio propio.
 */
val webUrl: String = localProperties.getProperty("WEB_URL", "https://subo.esteban-dioses.workers.dev")
    .trim().trimEnd('/')

android {
    namespace = "com.peru.expresdm"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.peru.expresdm"
        minSdk = 24
        targetSdk = 35
        versionCode = 23
        versionName = "2.12"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiApiKey\"")
        buildConfigField("String", "GEMINI_MODEL", "\"gemini-3.5-flash-lite\"")
        buildConfigField("String", "BACKEND_URL", "\"$backendUrl\"")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
        buildConfigField("String", "SUPPORT_EMAIL", "\"$supportEmail\"")
        buildConfigField("String", "WEB_URL", "\"$webUrl\"")
        buildConfigField("String", "STREET_VIEW_KEY", "\"$streetViewKey\"")
        manifestPlaceholders["webHost"] = webUrl.substringAfter("://").substringBefore('/')
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            // Robolectric necesita los recursos compilados para inflar layouts.
            isIncludeAndroidResources = true

            all {
                // Las capturas necesitan la librerÃ­a nativa de Robolectric, que
                // Windows bloquea en equipos con Smart App Control o WDAC
                // activos. Se ejecutan solo cuando se piden:
                //     ./gradlew testDebugUnitTest -Pscreenshots
                if (!project.hasProperty("screenshots")) {
                    it.filter.excludeTestsMatching("*ScreenshotTest")
                }
            }
        }
    }

    signingConfigs {
        // Solo se define si local.properties trae los datos del keystore, para
        // que quien clone el repo sin Ã©l pueda seguir compilando en debug.
        val storeFileName = localProperties.getProperty("RELEASE_STORE_FILE", "")
        if (storeFileName.isNotBlank() && rootProject.file(storeFileName).exists()) {
            create("release") {
                storeFile = rootProject.file(storeFileName)
                storePassword = localProperties.getProperty("RELEASE_STORE_PASSWORD")
                keyAlias = localProperties.getProperty("RELEASE_KEY_ALIAS")
                keyPassword = localProperties.getProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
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
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
}

dependencies {
    // Credential Manager para Google; compatibles con compileSdk 35.
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    // AndroidX esenciales
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.fragment.ktx)

    // Material Design 3
    implementation(libs.material)

    // Navegacion entre pantallas (una sola Activity + fragments)
    implementation(libs.androidx.navigation.fragment.ktx)
    implementation(libs.androidx.navigation.ui.ktx)

    // Ciclo de vida / ViewModel
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    // Mapas OpenStreetMap: libre, sin API key ni cuenta de facturacion
    implementation(libs.osmdroid.android)

    // RevisiÃ³n periÃ³dica de alertas cercanas, aunque la app estÃ© cerrada
    implementation(libs.androidx.work.runtime.ktx)

    // Avisos al momento de alertas nuevas (Firebase Cloud Messaging)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    // Dependencias de prueba
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
