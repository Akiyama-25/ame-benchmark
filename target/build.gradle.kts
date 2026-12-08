plugins {
    id("com.android.application")
}

android {
    namespace = "Akari.NCM.player"
    compileSdk = 36

    defaultConfig {
        applicationId = "Akari.NCM.player"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        create("benchmark") {
            initWith(buildTypes.getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
}
