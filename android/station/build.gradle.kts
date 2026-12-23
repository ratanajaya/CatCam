plugins {
    id("com.android.application")
}

android {
    namespace = "com.catcam.station"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "com.catcam.station"
        minSdk = 29
        targetSdk = 37
        versionCode = providers.gradleProperty("stationVersion").orElse("12").get().toInt().also {
            require(it in 2..2_100_000_000)
        }
        versionName = "0.2.$versionCode"
    }
    buildTypes {
        debug {
            // Use separate storage and instrumentation when a signed Station is paired.
            if (providers.gradleProperty("displayProbe").orNull == "true") {
                applicationIdSuffix = ".displayprobe"
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":station-media"))
}
