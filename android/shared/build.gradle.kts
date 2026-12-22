plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.catcam.shared"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        minSdk = 29
        consumerProguardFiles("consumer-rules.pro")
        val endpoint = providers.gradleProperty("catcamEndpoint").orNull.orEmpty()
        val apiKey = providers.gradleProperty("catcamFirebaseKey").orNull.orEmpty()
        require(endpoint.isEmpty() || endpoint.matches(Regex("https://[a-zA-Z0-9.-]+")))
        require(apiKey.matches(Regex("[a-zA-Z0-9_-]*")))
        buildConfigField("String", "ENDPOINT", "\"$endpoint\"")
        buildConfigField("String", "FIREBASE_KEY", "\"$apiKey\"")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

val sessionFixtures = layout.projectDirectory.dir("../../contracts/fixtures")
tasks.withType<Test>().configureEach {
    inputs.dir(sessionFixtures)
    systemProperty("sessionFixtures", sessionFixtures.asFile.absolutePath)
}

dependencies {
    api(libs.webrtc)
    implementation(platform(libs.compose.bom))
    implementation(libs.material3)
    implementation(libs.serialization.json)
    api(libs.activity.compose)
    testImplementation(libs.junit)
}
