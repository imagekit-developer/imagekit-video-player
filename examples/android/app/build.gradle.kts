plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.imagekit.videoanalyticsdemo"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.imagekit.videoanalyticsdemo"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val exoplayer = providers.gradleProperty("exoplayerVersion").getOrElse(libs.versions.exoplayer.get())

dependencies {
    implementation("io.imagekit:video-analytics-exoplayer2:1.0.0-beta.10")
    for (module in listOf("core", "hls", "dash", "ui")) {
        implementation("com.google.android.exoplayer:exoplayer-$module:$exoplayer")
    }
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.activity.compose)
}
