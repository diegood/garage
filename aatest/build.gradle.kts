// Modulo de diagnostico: apps minimas para ver que acepta Android Auto en un coche real.
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.github.diegood.aatest"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.github.diegood.aatest"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    flavorDimensions += "variante"
    productFlavors {
        create("a") { dimension = "variante"; applicationIdSuffix = ".a"
            resValue("string", "app_name", "AA Test A IOT"); manifestPlaceholders["carCategory"] = "androidx.car.app.category.IOT" }
        create("b") { dimension = "variante"; applicationIdSuffix = ".b"
            resValue("string", "app_name", "AA Test B POI"); manifestPlaceholders["carCategory"] = "androidx.car.app.category.POI" }
        create("c") { dimension = "variante"; applicationIdSuffix = ".c"
            resValue("string", "app_name", "AA Test C permisos"); manifestPlaceholders["carCategory"] = "androidx.car.app.category.IOT" }
        create("d") { dimension = "variante"; applicationIdSuffix = ".d"
            resValue("string", "app_name", "AA Test D release"); manifestPlaceholders["carCategory"] = "androidx.car.app.category.IOT" }
        // Variante E: app multimedia minima (sin servicio de plantilla)
        create("e") { dimension = "variante"; applicationIdSuffix = ".e"
            resValue("string", "app_name", "AA Test E multimedia"); manifestPlaceholders["carCategory"] = "androidx.car.app.category.IOT" }
    }

    val keystorePropsFile = rootProject.file("keystore.properties")
    signingConfigs {
        if (keystorePropsFile.exists()) {
            val p = Properties().apply { load(keystorePropsFile.inputStream()) }
            create("release") {
                storeFile = file(p.getProperty("storeFile")); storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias"); keyPassword = p.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
    kotlinOptions { jvmTarget = "11" }
}

dependencies {
    implementation("androidx.car.app:app:1.4.0")
    "eImplementation"("androidx.media:media:1.7.0")
}
