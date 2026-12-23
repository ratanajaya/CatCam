plugins {
    id("com.android.application")
}

android {
    namespace = "com.catcam.controller"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "com.catcam.controller"
        minSdk = 29
        targetSdk = 37
        versionCode = 5
        versionName = "0.5"
    }
    buildTypes {
        debug {
            // Run the isolated display check alongside a signed installation.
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
}
