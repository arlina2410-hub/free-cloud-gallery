plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.fcg.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fcg.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-phase1"

        // Telegram application credentials are supplied only by the private build environment.
        // Empty values keep the app fail-closed (UnconfiguredTelegramGateway); invalid non-empty
        // values fail the build without echoing the value. The API hash is embedded in the APK and
        // is therefore extractable; the user session and TDLib database key remain the secrets FCG
        // protects with the Android Keystore.
        val telegramApiId = providers.environmentVariable("FCG_TELEGRAM_API_ID").orNull?.trim().orEmpty()
        val telegramApiHash = providers.environmentVariable("FCG_TELEGRAM_API_HASH").orNull?.trim().orEmpty()
        if (telegramApiId.isNotEmpty() != telegramApiHash.isNotEmpty()) {
            error("FCG_TELEGRAM_API_ID and FCG_TELEGRAM_API_HASH must be provided together")
        }
        if (telegramApiId.isNotEmpty() && telegramApiId.toIntOrNull()?.let { it > 0 } != true) {
            error("FCG_TELEGRAM_API_ID must be a positive integer when set")
        }
        if (telegramApiHash.isNotEmpty() && !Regex("^[0-9a-fA-F]{32}$").matches(telegramApiHash)) {
            error("FCG_TELEGRAM_API_HASH must be 32 hexadecimal characters when set")
        }
        buildConfigField("String", "TELEGRAM_API_ID", "\"$telegramApiId\"")
        buildConfigField("String", "TELEGRAM_API_HASH", "\"$telegramApiHash\"")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:security"))
    implementation(project(":core:telegram-api"))
    implementation(project(":core:telegram-tdlib"))
    implementation(project(":core:database"))
    implementation(project(":core:data"))
    implementation(project(":core:media"))
    implementation(project(":core:work"))
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
}
