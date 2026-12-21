plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.catcam.shared"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig { minSdk = 29 }
    buildFeatures { compose = true }
}

dependencies {
    debugApi(libs.webrtc)
    implementation(platform(libs.compose.bom))
    implementation(libs.material3)
    api(libs.activity.compose)
    testImplementation(libs.junit)
}
