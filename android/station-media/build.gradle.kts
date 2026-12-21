plugins {
    id("com.android.library")
}

android {
    namespace = "com.catcam.media"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig { minSdk = 29 }
}

dependencies {
    api(libs.webrtc)
    testImplementation(libs.junit)
}
