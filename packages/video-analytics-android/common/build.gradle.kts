plugins {
    id("imagekit.android-library")
    id("imagekit.publish")
}

android {
    namespace = "io.imagekit.videoanalytics.common"
    buildFeatures {
        buildConfig = true
    }
    defaultConfig {
        // Reported as `imagekit_plugin_version`.
        buildConfigField("String", "SDK_VERSION", "\"${property("VERSION_NAME")}\"")
    }
}

dependencies {
    implementation(project(":core"))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
