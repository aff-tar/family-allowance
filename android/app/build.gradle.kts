import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

fun loadConfigMap(): Map<String, String> {
    val result = mutableMapOf<String, String>()

    // 1. Optional ../.env (gitignored private defaults)
    val envFile = rootProject.file("../.env")
    if (envFile.exists()) {
        envFile.readLines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isNotEmpty() && !line.startsWith("#") && line.contains("=")) {
                val idx = line.indexOf('=')
                val key = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim().removeSurrounding("\"").removeSurrounding("'")
                if (key.isNotEmpty()) result[key] = value
            }
        }
    }

    // 2. Optional local.properties overrides
    val localPropsFile = rootProject.file("local.properties")
    if (localPropsFile.exists()) {
        val props = Properties()
        localPropsFile.inputStream().use { props.load(it) }
        props.forEach { k, v ->
            result[k.toString()] = v.toString()
        }
    }

    // 3. Process environment variables (CI / GitHub Actions Secrets) take highest precedence
    val keys = listOf(
        "GOOGLE_WEB_CLIENT_ID",
        "DEFAULT_PARENTS",
        "DEFAULT_CHILDREN",
        "DEFAULT_CURRENCY_CODE",
        "DEFAULT_CURRENCY_SYMBOL",
        "DEFAULT_TIMEZONE",
        "DEFAULT_WEEKLY_DAY",
        "DEFAULT_WEEKLY_TRIGGER_HOUR",
    )
    keys.forEach { key ->
        val envVal = System.getenv(key)
        if (!envVal.isNullOrBlank()) {
            result[key] = envVal
        }
    }
    return result
}

fun escapeBuildConfigString(raw: String): String {
    val escaped = raw
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
    return "\"$escaped\""
}

val config = loadConfigMap()
val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH") ?: config["ANDROID_KEYSTORE_PATH"]

android {
    namespace = "com.familyallowance.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.familyallowance.app"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE")?.toIntOrNull()) ?: 1
        versionName = System.getenv("VERSION_NAME") ?: "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField(
            "String",
            "GOOGLE_WEB_CLIENT_ID",
            escapeBuildConfigString(config["GOOGLE_WEB_CLIENT_ID"] ?: "")
        )
        buildConfigField(
            "String",
            "DEFAULT_PARENTS",
            escapeBuildConfigString(config["DEFAULT_PARENTS"]?.ifBlank { null } ?: "Parent 1,Parent 2")
        )
        buildConfigField(
            "String",
            "DEFAULT_CHILDREN",
            escapeBuildConfigString(config["DEFAULT_CHILDREN"]?.ifBlank { null } ?: "Child 1,Child 2")
        )
        buildConfigField(
            "String",
            "DEFAULT_CURRENCY_CODE",
            escapeBuildConfigString(config["DEFAULT_CURRENCY_CODE"]?.ifBlank { null } ?: "ILS")
        )
        buildConfigField(
            "String",
            "DEFAULT_CURRENCY_SYMBOL",
            escapeBuildConfigString(config["DEFAULT_CURRENCY_SYMBOL"]?.ifBlank { null } ?: "₪")
        )
        buildConfigField(
            "String",
            "DEFAULT_TIMEZONE",
            escapeBuildConfigString(config["DEFAULT_TIMEZONE"]?.ifBlank { null } ?: "Asia/Jerusalem")
        )
        buildConfigField(
            "int",
            "DEFAULT_WEEKLY_DAY",
            (config["DEFAULT_WEEKLY_DAY"]?.toIntOrNull()?.coerceIn(1, 7) ?: 7).toString()
        )
        buildConfigField(
            "int",
            "DEFAULT_WEEKLY_TRIGGER_HOUR",
            (config["DEFAULT_WEEKLY_TRIGGER_HOUR"]?.toIntOrNull()?.coerceIn(0, 23) ?: 0).toString()
        )
    }

    signingConfigs {
        if (!keystorePath.isNullOrBlank() && file(keystorePath).exists()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: config["ANDROID_KEYSTORE_PASSWORD"] ?: ""
                keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: config["ANDROID_KEY_ALIAS"] ?: ""
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: config["ANDROID_KEY_PASSWORD"] ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            isMinifyEnabled = false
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
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    implementation("androidx.navigation:navigation-compose:2.8.5")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-kotlinx-serialization:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("com.google.android.gms:play-services-auth:21.3.0")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
}
