import java.util.Properties // Add this import statement

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Version: base mayor.menor a mano; el resto sale de git (scripts/publicar-play.ps1 lo lee igual)
val versionBase = "1.4"
val commitCount = providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
    .standardOutput.asText.get().trim().toInt()

android {
    namespace = "com.github.diegood.mygaragedoor"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.github.diegood.mygaragedoor"
        minSdk = 24
        targetSdk = 36
        // Codigo = numero de commits: sube solo con cada commit (Play exige que crezca)
        versionCode = commitCount
        versionName = "$versionBase.$commitCount"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    }

    // Firma de release: datos en keystore.properties (fuera de git)
    val keystorePropsFile = rootProject.file("keystore.properties")
    signingConfigs {
        if (keystorePropsFile.exists()) {
            val ksProps = Properties().apply { load(keystorePropsFile.inputStream()) }
            create("release") {
                storeFile = file(ksProps.getProperty("storeFile"))
                storePassword = ksProps.getProperty("storePassword")
                keyAlias = ksProps.getProperty("keyAlias")
                keyPassword = ksProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }

    // Pruebas en el PC: las clases de Android no simuladas devuelven valores por defecto
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    // Enable the buildConfig feature
    buildFeatures {
        buildConfig = true
    }
}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation(libs.androidx.room.external.antlr)
    implementation("com.google.android.gms:play-services-location:21.2.0")
    // Mapa para elegir la geovalla (OpenStreetMap, sin clave de API)
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    // Android Auto (Car App Library)
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.car.app:app-projected:1.4.0")
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303") // JSONObject real en tests (el de Android va vacio)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}