plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.hyundaiautolock"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.hyundaiautolock"
        minSdk = 26
        targetSdk = 34
        // Set by the GitHub Actions build from GitVersion (-PversionName=1.2.3 -PversionCode=10203).
        // versionCode = major*10000 + minor*100 + patch, so it always grows with the version.
        // Local builds fall back to a placeholder.
        versionName = providers.gradleProperty("versionName").getOrElse("0.0.0-local")
        versionCode = providers.gradleProperty("versionCode").getOrElse("1").toInt()
    }

    // Release signing. The keystore and passwords live OUTSIDE the repo, in ~/.gradle/gradle.properties:
    //   AUTOLOCK_KEYSTORE, AUTOLOCK_KEYSTORE_PASSWORD, AUTOLOCK_KEY_ALIAS, AUTOLOCK_KEY_PASSWORD
    // Without them the release build is simply unsigned.
    val keystorePath = providers.gradleProperty("AUTOLOCK_KEYSTORE").orNull
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.gradleProperty("AUTOLOCK_KEYSTORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("AUTOLOCK_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("AUTOLOCK_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystorePath != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    // Same Compose stack as the "tid" app (C:\Repo\tid).
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.0")
}
