plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

val appVersionName = (project.findProperty("appVersionName") ?: "0.0.1").toString()
val appVersionCode =
    appVersionName.substringBefore("-").split(".").take(3).map { it.toIntOrNull() ?: 0 }.let { parts ->
        val major = parts.getOrElse(0) { 1 }
        val minor = parts.getOrElse(1) { 0 }
        val patch = parts.getOrElse(2) { 0 }
        (major * 10000 + minor * 100 + patch).also { computed ->
            require(computed > 0) { "appVersionName must produce a positive versionCode" }
        }
    }

val releaseSigningVariables =
    listOf(
        "ANDROID_KEYSTORE_PATH",
        "ANDROID_KEYSTORE_PASSWORD",
        "ANDROID_KEY_ALIAS",
        "ANDROID_KEY_PASSWORD",
    ).associateWith { System.getenv(it)?.takeIf { value -> value.isNotBlank() } }
val hasReleaseSigning = releaseSigningVariables.values.any { it != null }
if (hasReleaseSigning) {
    val missing = releaseSigningVariables.filterValues { it == null }.keys
    require(missing.isEmpty()) { "Missing release signing environment variables: ${missing.joinToString()}" }
    require(file(releaseSigningVariables.getValue("ANDROID_KEYSTORE_PATH")!!).isFile) {
        "ANDROID_KEYSTORE_PATH must point to an existing keystore file"
    }
}

android {
    namespace = "dev.chralpha.pixelxsim"
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 2
            }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "dev.chralpha.pixelxsim"
        minSdk = 31
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
    }

    androidResources {
        generateLocaleConfig = true
    }

    if (hasReleaseSigning) {
        signingConfigs.create("release") {
            storeFile = file(releaseSigningVariables.getValue("ANDROID_KEYSTORE_PATH")!!)
            storePassword = releaseSigningVariables.getValue("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = releaseSigningVariables.getValue("ANDROID_KEY_ALIAS")
            keyPassword = releaseSigningVariables.getValue("ANDROID_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            // Daemon & broker use reflection against hidden system services; keep entry points intact.
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":daemon"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.hiddenapibypass)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
