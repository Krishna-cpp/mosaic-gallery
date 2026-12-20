plugins {
    id("com.android.application")
}

android {
    namespace = "com.mosaic.gallery"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mosaic.gallery"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    // A fixed key, so each new build installs over the last one.
    // (It only proves updates come from this project; it isn't a secret.)
    signingConfigs {
        getByName("debug") {
            storeFile = file("mosaic.keystore")
            storePassword = "mosaic123"
            keyAlias = "mosaic"
            keyPassword = "mosaic123"
        }
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
