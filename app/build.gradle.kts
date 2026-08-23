plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.danielmarques.pardal"
    compileSdk = 34

    defaultConfig {
        applicationId = "org.danielmarques.pardal"
        minSdk = 29
        // targetSdk 29 de propósito: a central é Android 10 e o APK não passa
        // pela Play Store. Subir para 34 traria as exigências de
        // foregroundServiceType sem nenhum ganho aqui.
        targetSdk = 29
        versionCode = 10
        versionName = "0.1.9"
    }

    signingConfigs {
        create("release") {
            // Preenchido pelo CI a partir dos secrets; ausente em build local.
            val loja = System.getenv("KEYSTORE_FILE")
            if (loja != null) {
                storeFile = file(loja)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (System.getenv("KEYSTORE_FILE") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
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
        viewBinding = true
        buildConfig = true
    }

    lint {
        // Regra da Play Store: exige targetSdk >= 33. Este APK é distribuído
        // por GitHub Releases e roda numa central Android 10 — subir o target
        // só traria as exigências de foregroundServiceType da API 34, sem
        // nenhum ganho. Ver o comentário no defaultConfig.
        disable += "ExpiredTargetSdkVersion"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    testImplementation("junit:junit:4.13.2")
}
