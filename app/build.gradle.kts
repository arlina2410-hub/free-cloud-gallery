plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.fcg.app"
    // The owner-approved Compose/AndroidX dependency versions require API 37.1 at compile time.
    // minSdk 29 and targetSdk 36 (owner OD-12) are unchanged; this is a build-time API surface only.
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.fcg.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 4
        versionName = "0.3.1-p3.1-ui-test"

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
        compose = true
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

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.telephoto.zoomable.image.coil3)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui.compose)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.espresso.core)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
}
