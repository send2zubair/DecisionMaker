import java.util.Properties

plugins {
    id("com.android.application")
}

// API_URL and APP_SECRET live in android/secrets.properties (not committed).
// APP_SECRET is the prototype gate shared with the Worker; it is not a provider API key.
val secrets = Properties().apply {
    val file = rootProject.file("secrets.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun quoted(key: String): String = "\"" + secrets.getProperty(key, "") + "\""

android {
    namespace = "com.decisionmaker.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.zazworks.decisionmaker"
        minSdk = 30
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.0"
        buildConfigField("String", "API_URL", quoted("API_URL"))
        buildConfigField("String", "APP_SECRET", quoted("APP_SECRET"))
    }

    // Release signing: keystore details live only in secrets.properties (never committed).
    val keystore = secrets.getProperty("RELEASE_STORE_FILE")?.let { rootProject.file(it) }
    signingConfigs {
        if (keystore != null && keystore.exists()) {
            create("release") {
                storeFile = keystore
                storePassword = secrets.getProperty("RELEASE_STORE_PASSWORD")
                keyAlias = secrets.getProperty("RELEASE_KEY_ALIAS")
                keyPassword = secrets.getProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            // Testers' builds talk to the deployed Worker over HTTPS.
            buildConfigField("String", "API_URL", quoted(if (secrets.getProperty("RELEASE_API_URL").isNullOrEmpty()) "API_URL" else "RELEASE_API_URL"))
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // The only library: WebSocket for Deepgram Flux and HTTP for the Worker.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
